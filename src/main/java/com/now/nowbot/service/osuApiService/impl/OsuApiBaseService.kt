package com.now.nowbot.service.osuApiService.impl

import com.fasterxml.jackson.annotation.JsonProperty
import com.now.nowbot.config.IocAllReadyRunner
import com.now.nowbot.config.OsuConfig
import com.now.nowbot.config.YumuConfig
import com.now.nowbot.dao.BindDao
import com.now.nowbot.dao.RecoverableDao
import com.now.nowbot.entity.Recoverable
import com.now.nowbot.model.BindUser
import com.now.nowbot.service.RecoverableResumeResult
import com.now.nowbot.service.RecoverableService
import com.now.nowbot.throwable.botRuntimeException.NetworkException
import com.now.nowbot.util.DataUtil.findCauseOfType
import com.now.nowbot.util.JacksonUtil
import com.now.nowbot.util.exchangeToBody
import org.slf4j.Logger
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.boot.context.event.ApplicationReadyEvent
import org.springframework.context.event.EventListener
import org.springframework.http.HttpHeaders
import org.springframework.http.MediaType
import org.springframework.stereotype.Service
import org.springframework.util.LinkedMultiValueMap
import org.springframework.util.MultiValueMap
import org.springframework.web.client.HttpClientErrorException
import org.springframework.web.client.HttpServerErrorException
import org.springframework.web.client.HttpStatusCodeException
import org.springframework.web.client.RestClient
import org.springframework.web.client.RestClientResponseException
import java.io.IOException
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.concurrent.*
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import java.util.concurrent.locks.ReentrantLock
import kotlin.math.max
import kotlin.math.min

@Service
class OsuApiBaseService(
    @param:Qualifier("osuApiRestClient") val osuApiRestClient: RestClient,
    @param:Qualifier("noRetryRestClient") val noRetryRestClient: RestClient,
    private val bindDao: BindDao,
    private val recoverableDao: RecoverableDao,
    osuConfig: OsuConfig,
    yumuConfig: YumuConfig
) : RecoverableService {
    companion object {
        private val log: Logger = LoggerFactory.getLogger(OsuApiBaseService::class.java)

        // API 限制常量
        private const val GLOBAL_QUOTA_PER_MINUTE = 800
        private const val FOREGROUND_QUOTA_PER_SECOND = 8
        private const val FOREGROUND_BURST_PER_SECOND = 10
        private const val BACKGROUND_QUOTA_PER_SECOND = 1
        private const val BACKGROUND_BURST_PER_SECOND = 1
        private const val MAX_IN_FLIGHT_REQUESTS = 50
        private const val REQUEST_TIMEOUT_SECONDS = 30L
        private const val MAX_RETRIES = 3

        /** 机器人全局令牌的停机快照最多保留 7 天。 */
        private const val BOT_TOKEN_RECOVERABLE_TTL_SECONDS = 7L * 24 * 60 * 60
    }

    // Token 管理（简化版）
    @Volatile
    private var botAccessToken: String? = null
    @Volatile
    private var tokenExpiresAt: Long = 0
    @Volatile
    private var botTokenObtainedAt: Long = 0
    @Volatile
    private var botTokenFromRecovery: Boolean = false

    final val redirectUrl: String
    final val oauthID: Int
    private val oauthToken: String

    init {
        val callbackUrl: String = osuConfig.callbackUrl.ifEmpty {
            yumuConfig.publicUrl + osuConfig.callbackPath
        }

        redirectUrl = callbackUrl
        oauthID = osuConfig.id
        oauthToken = osuConfig.token
    }

    // 核心调度器
    private val requestScheduler = RequestScheduler()

    // 供外部使用的 API
    @Deprecated("这个错误包装会把所有网络问题换成超时", level = DeprecationLevel.WARNING)
    fun <T: Any> submitRequest(
        request: (RestClient) -> T,
        isBackground: Boolean = false,
        priority: Int = if (isBackground) 10 else 1
    ): CompletableFuture<T> {
        return requestScheduler.submit(
            request = request,
            isBackground = isBackground,
            priority = priority,
            timeout = REQUEST_TIMEOUT_SECONDS
        )
    }

    /*
    * 兼容 StructuredTaskScope 的请求方法
    * * @param isBackground 是否为后台任务（影响限流配额和熔断器）
    * @param priority 优先级，数值越小优先级越高
    * @param timeoutSeconds 请求超时时间
    * @param request 请求逻辑回调
    */
    @Throws(Throwable::class) // 提醒调用者处理异常
    fun <T : Any> request(
        isBackground: Boolean = false,
        request: (RestClient) -> T
    ): T {
        val priority: Int = if (isBackground) {
            20
        } else {
            10
        }

        val timeoutSeconds: Long = 30


        // 1. 提交任务到调度器，获取 CompletableFuture
        val future = requestScheduler.submit(
            request = request,
            isBackground = isBackground,
            priority = priority,
            timeout = timeoutSeconds
        )

        return try {
            future.join()
        } catch (e: CompletionException) {
            throw e.cause ?: e
        } catch (e: Exception) {
            throw e
        }
    }

    private val tokenLock = ReentrantLock()

    // Token 管理方法
    fun getBotToken(): String {
        val now = System.currentTimeMillis()
        if (now >= tokenExpiresAt || botAccessToken == null) {
            // 使用 ReentrantLock 替代 synchronized
            tokenLock.lock()
            try {
                // 双重检查
                if (System.currentTimeMillis() >= tokenExpiresAt || botAccessToken == null) {
                    refreshBotToken()
                }
            } finally {
                tokenLock.unlock()
            }
        }
        return botAccessToken!!
    }

    /**
     * 实时检查当前机器是否有可用的机器人全局令牌。
     * 令牌缺失或已过期时会尝试重新获取，获取失败返回 false，不抛出异常。
     */
    fun isBotTokenAvailable(): Boolean {
        return try {
            getBotToken()
            true
        } catch (e: Exception) {
            log.warn("获取机器人全局令牌失败，当前没有可用的全局令牌：{}", e.message)
            false
        }
    }

    private data class TokenResponse(
        @field:JsonProperty("access_token")
        val accessToken: String,

        @field:JsonProperty("expires_in")
        val expiresInSecond: Long,
    )

    /**
     * 停机时保存的机器人令牌快照。
     *
     * [obtainedAt] 是令牌的获取时间，也是快照是否超过 7 天的判断依据；
     * [expiresAt] 是令牌自身的过期时间，恢复时两者都要检查。
     */
    data class BotTokenSnapshot(
        val accessToken: String,
        val expiresAt: Long,
        val obtainedAt: Long,
    )

    private fun refreshBotToken() {
        log.info("机器人全局令牌不可用或已过期，正在向 osu! 重新获取")

        val body: MultiValueMap<String, String> = LinkedMultiValueMap()
        body.add("client_id", oauthID.toString())
        body.add("client_secret", oauthToken)
        body.add("grant_type", "client_credentials")
        body.add("scope", "public")

        val result = this.osuApiRestClient
            .post()
            .uri("https://osu.ppy.sh/oauth/token")
            .accept(MediaType.APPLICATION_JSON)
            .contentType(MediaType.APPLICATION_FORM_URLENCODED)
            .body(body)
            .exchangeToBody<TokenResponse>()

        val now = System.currentTimeMillis()
        botAccessToken = result.accessToken
        tokenExpiresAt = now + result.expiresInSecond * 1000L
        botTokenObtainedAt = now
        botTokenFromRecovery = false
    }

    /**
     * 停机时把仍有效的机器人全局令牌写入可恢复记录。
     *
     * 令牌自己的过期时间或 7 天的快照保留时间已到时返回 null，
     * 管理器会把之前的旧快照标记完成，不再使用其中的令牌。
     */
    override fun pause(current: RecoverableService): Recoverable? {
        val token = botAccessToken ?: return null
        val expiresAt = tokenExpiresAt
        val obtainedAt = botTokenObtainedAt
        val now = System.currentTimeMillis()

        if (obtainedAt <= 0L || expiresAt <= now) return null
        if (now - obtainedAt > BOT_TOKEN_RECOVERABLE_TTL_SECONDS * 1000L) return null

        // 不打印令牌内容，只提示它即将落库；数据库访问权限必须严格控制。
        log.warn(
            "停机：机器人全局令牌已写入可恢复数据库，请注意隐私保护与数据库访问权限，避免令牌泄露"
        )

        return Recoverable(
            time = LocalDateTime.ofInstant(Instant.ofEpochMilli(obtainedAt), ZoneId.systemDefault()),
            expire = BOT_TOKEN_RECOVERABLE_TTL_SECONDS,
            param = JacksonUtil.toJson(
                BotTokenSnapshot(
                    accessToken = token,
                    expiresAt = expiresAt,
                    obtainedAt = obtainedAt,
                )
            ),
        )
    }

    /**
     * 机器人令牌不需要机器人在线，应用启动后立即恢复。
     */
    override fun restoreImmediately(recoverable: Recoverable): Boolean = true

    /**
     * 恢复停机前保存的机器人全局令牌。
     *
     * 快照超过 7 天、令牌已经过期或者无法解析时直接丢弃；无论是否采用，
     * 都返回 [RecoverableResumeResult.FINISHED]，由管理端清空记录里的令牌。
     */
    override fun resume(recoverable: Recoverable): RecoverableResumeResult {
        val state = recoverable.param?.let {
            runCatching { JacksonUtil.parseObject<BotTokenSnapshot>(it) }.getOrNull()
        }

        if (state == null || state.accessToken.isBlank() || state.obtainedAt <= 0L) {
            log.warn("恢复：机器人令牌快照无效，不使用该历史令牌")
            removeSnapshot(recoverable)
            return RecoverableResumeResult.FINISHED
        }

        val now = System.currentTimeMillis()
        val snapshotAge = now - state.obtainedAt

        // 超过 7 天的快照直接删除，不再使用；令牌自身过期也不能继续用。
        if (snapshotAge > BOT_TOKEN_RECOVERABLE_TTL_SECONDS * 1000L || now >= state.expiresAt) {
            log.warn("恢复：机器人令牌快照已过期（{} 小时前获取），不使用该历史令牌", snapshotAge / 3_600_000L)
            removeSnapshot(recoverable)
            return RecoverableResumeResult.FINISHED
        }

        var usedHistoricalToken = false

        tokenLock.lock()
        try {
            // 如果启动后已经拿到了更新的令牌，就不要用旧快照覆盖它。
            if (botAccessToken == null || tokenExpiresAt <= now || state.expiresAt > tokenExpiresAt) {
                botAccessToken = state.accessToken
                tokenExpiresAt = state.expiresAt
                botTokenObtainedAt = state.obtainedAt
                botTokenFromRecovery = true
                usedHistoricalToken = true
            }
        } finally {
            tokenLock.unlock()
        }

        if (usedHistoricalToken) {
            val remainingMinutes = (state.expiresAt - now).coerceAtLeast(0L) / 60_000L
            log.info(
                "恢复：已使用历史机器人全局令牌（{} 小时前获取，剩余约 {} 分钟有效）",
                snapshotAge / 3_600_000L,
                remainingMinutes,
            )
        } else {
            log.info("恢复：已有更新的机器人全局令牌，不使用历史令牌")
        }

        removeSnapshot(recoverable)
        return RecoverableResumeResult.FINISHED
    }

    /**
     * 删除机器人令牌的停机快照，确保恢复或过期后数据库里不再保留令牌。
     */
    private fun removeSnapshot(recoverable: Recoverable): Boolean {
        val taskID = recoverable.id ?: return false
        return try {
            val deleted = recoverableDao.delete(taskID)
            if (deleted) {
                log.info("恢复：已从数据库移除机器人令牌可恢复条目 id={}", taskID)
            }
            deleted
        } catch (e: Exception) {
            // 删除失败时仍返回 FINISHED，由恢复流程把记录标记完成并清空 param。
            log.error("恢复：删除机器人令牌可恢复条目 {} 失败：{}", taskID, e.message ?: e::class.java.simpleName)
            false
        }
    }

    fun insertHeader(headers: HttpHeaders, token: String? = null) {
        val actualToken = token ?: getBotToken()
        headers.setAll(
            mapOf(
                "Authorization" to "Bearer $actualToken",
                "x-api-version" to "20260408",
                "User-Agent" to "osu!"
            )
        )
    }

    fun insertHeader(headers: HttpHeaders, user: BindUser) {
        val actualToken = user.accessToken ?: getBotToken()
        headers.setAll(
            mapOf(
                "Authorization" to "Bearer $actualToken",
                "x-api-version" to "20260408",
                "User-Agent" to "osu!"
            )
        )
    }

    // 内部核心调度器实现
    private inner class RequestScheduler {
        // 任务队列：按优先级排序
        private val taskQueue = PriorityBlockingQueue<ApiRequestTask<*>>(1000) { a, b ->
            val priorityCompare = a.priority.compareTo(b.priority)
            if (priorityCompare != 0) priorityCompare else a.createdAt.compareTo(b.createdAt)
        }

        // 限流器 - 分开前台和后台
        private val foregroundLimiter = AdaptiveRateLimiter(
            baseQuotaPerSecond = FOREGROUND_QUOTA_PER_SECOND,
            burstCapacity = FOREGROUND_BURST_PER_SECOND,
            maxQuotaPerMinute = FOREGROUND_QUOTA_PER_SECOND * 60
        )

        private val backgroundLimiter = AdaptiveRateLimiter(
            baseQuotaPerSecond = BACKGROUND_QUOTA_PER_SECOND,
            burstCapacity = BACKGROUND_BURST_PER_SECOND,
            maxQuotaPerMinute = BACKGROUND_QUOTA_PER_SECOND * 60
        )

        // 并发控制
        private val inFlightCounter = AtomicLong(0)
        private val semaphore = Semaphore(MAX_IN_FLIGHT_REQUESTS)

        // 全局配额跟踪（分钟级别）- 前台后台分开统计
        private val foregroundMinuteQuotaTracker = SlidingWindowQuotaTracker(
            windowSizeMillis = 60_000L,
            maxRequests = (GLOBAL_QUOTA_PER_MINUTE * 0.8).toInt() // 前台分配80%
        )

        private val backgroundMinuteQuotaTracker = SlidingWindowQuotaTracker(
            windowSizeMillis = 60_000L,
            maxRequests = (GLOBAL_QUOTA_PER_MINUTE * 0.2).toInt() // 后台分配20%
        )

        // 分开的熔断器状态 - 前台和后台独立
        private val foregroundCircuitBreakerState = AtomicReference(CircuitBreakerState.CLOSED)
        private val backgroundCircuitBreakerState = AtomicReference(CircuitBreakerState.CLOSED)
        private val lastForeground429Time = AtomicLong(0)
        private val lastBackground429Time = AtomicLong(0)

        init {
            // 启动消费者线程
            Thread.ofVirtual().name("osu-api-scheduler").start {
                while (IocAllReadyRunner.APP_ALIVE) {
                    try {
                        // 从队列中获取任务（阻塞）
                        val task = taskQueue.take()

                        // 检查任务是否已超时
                        if (isTaskExpired(task)) {
                            task.completeExceptionally(TimeoutException("Request timeout before execution"))
                            continue
                        }

                        // 检查对应任务类型的熔断器
                        if (shouldSkipDueToCircuitBreaker(task)) {
                            continue
                        }

                        // 使用虚拟线程执行
                        Thread.ofVirtual().start {
                            executeTask(task)
                        }
                    } catch (_: InterruptedException) {
                        Thread.currentThread().interrupt()
                        break
                    } catch (e: Exception) {
                        log.error("Scheduler error", e)
                    }
                }
            }
        }

        private fun shouldSkipDueToCircuitBreaker(task: ApiRequestTask<*>): Boolean {
            val circuitBreaker = if (task.isBackground) backgroundCircuitBreakerState else foregroundCircuitBreakerState

            if (circuitBreaker.get() == CircuitBreakerState.OPEN) {
                val last429Time = if (task.isBackground) lastBackground429Time.get() else lastForeground429Time.get()
                val waitTime = last429Time - System.currentTimeMillis()

                if (waitTime > 0) {
                    // 将任务重新放回队列，等待熔断器恢复
                    Thread.ofVirtual().start {
                        Thread.sleep(min(waitTime, 1000L)) // 最多等待1秒再重试
                        if (!task.timedOut) {
                            taskQueue.put(task)
                        }
                    }
                    return true
                } else {
                    // 熔断器时间已过，关闭熔断器
                    circuitBreaker.set(CircuitBreakerState.CLOSED)
                }
            }
            return false
        }

        fun <T: Any> submit(
            request: (RestClient) -> T,
            isBackground: Boolean,
            priority: Int,
            timeout: Long
        ): CompletableFuture<T> {
            val future = CompletableFuture<T>()
            val task = ApiRequestTask(
                request = request,
                future = future,
                isBackground = isBackground,
                priority = priority,
                timeoutSeconds = timeout
            )

            // 检查对应类型的熔断器
            val circuitBreaker = if (isBackground) backgroundCircuitBreakerState else foregroundCircuitBreakerState
            val last429Time = if (isBackground) lastBackground429Time.get() else lastForeground429Time.get()

            if (circuitBreaker.get() == CircuitBreakerState.OPEN) {
                val waitTime = last429Time - System.currentTimeMillis()
                if (waitTime > 0) {
                    task.completeExceptionally(
                        RuntimeException("${if (isBackground) "Background" else "Foreground"} API circuit breaker open. Retry after ${waitTime}ms")
                    )
                    return future
                } else {
                    circuitBreaker.set(CircuitBreakerState.CLOSED)
                }
            }

            // 放入队列
            taskQueue.put(task)

            // 设置超时
            val timeoutFuture = future.orTimeout(timeout, TimeUnit.SECONDS)
            timeoutFuture.whenComplete { _: Any?, throwable: Throwable? ->
                if (throwable is TimeoutException) {
                    task.markTimedOut()
                }
            }

            return future
        }

        private fun <T: Any> executeTask(task: ApiRequestTask<T>) {
            // 获取执行许可
            if (!semaphore.tryAcquire()) {
                task.completeExceptionally(RejectedExecutionException("Too many concurrent requests"))
                return
            }

            try {
                inFlightCounter.incrementAndGet()

                // 选择限流器和配额跟踪器
                val limiter = if (task.isBackground) backgroundLimiter else foregroundLimiter
                val minuteQuotaTracker = if (task.isBackground) backgroundMinuteQuotaTracker else foregroundMinuteQuotaTracker

                // 等待配额（带超时）
                val waitResult = limiter.acquireWithTimeout(task.remainingTimeMillis())
                if (!waitResult) {
                    task.completeExceptionally(TimeoutException("Rate limit timeout"))
                    return
                }

                // 检查对应类型的分钟配额
                if (!minuteQuotaTracker.tryAcquire()) {
                    task.completeExceptionally(RuntimeException("${if (task.isBackground) "Background" else "Foreground"} minute quota exceeded"))
                    return
                }

                // 执行实际请求
                executeActualRequest(task)

            } catch (e: Exception) {
                task.completeExceptionally(e)
            } finally {
                semaphore.release()
                inFlightCounter.decrementAndGet()
            }
        }

        private fun <T: Any> executeActualRequest(task: ApiRequestTask<T>) {
            val remainingTime = task.remainingTimeMillis()
            if (remainingTime <= 0) {
                task.completeExceptionally(TimeoutException("No time left for request"))
                return
            }

            try {
                val result = task.request(this@OsuApiBaseService.osuApiRestClient)
                task.complete(result)
            } catch (error: Throwable) {
                handleRequestError(task, error)
            }
        }

        private fun <T: Any> handleRequestError(task: ApiRequestTask<T>, error: Throwable) {
            if (task.retryCount < MAX_RETRIES && isRecoverable(error)) {
                task.retryCount++
                reEnqueue(task)
            }

            when (error) {
                is HttpClientErrorException -> {
                    if (error.statusCode.value() == 429) {
                        handle429Error(task, error)
                    } else {
                        task.retryOrFail(error)
                    }
                }
                else -> {
                    task.completeExceptionally(error)
                }
            }
        }

        private fun <T: Any> handle429Error(task: ApiRequestTask<T>, error: HttpClientErrorException) {
            val retryAfter = error.responseHeaders?.getFirst("Retry-After")?.toLongOrNull() ?: 5L
            val waitUntil = System.currentTimeMillis() + (retryAfter * 1000) + 5000 // 额外5秒缓冲

            if (task.isBackground) {
                lastBackground429Time.set(waitUntil)
                backgroundCircuitBreakerState.set(CircuitBreakerState.OPEN)
                backgroundLimiter.reset()
                log.warn("Background API rate limited. Background circuit breaker OPEN until {}",
                    Instant.ofEpochMilli(waitUntil).atOffset(ZoneOffset.ofHours(8)))
            } else {
                lastForeground429Time.set(waitUntil)
                foregroundCircuitBreakerState.set(CircuitBreakerState.OPEN)
                foregroundLimiter.reset()
                log.warn("Foreground API rate limited. Foreground circuit breaker OPEN until {}",
                    Instant.ofEpochMilli(waitUntil).atOffset(ZoneOffset.ofHours(8)))
            }
        }

        private fun isTaskExpired(task: ApiRequestTask<*>): Boolean {
            return System.currentTimeMillis() > task.createdAt + (task.timeoutSeconds * 1000)
        }

        // 在 RequestScheduler 内部添加
        private fun <T : Any> reEnqueue(task: ApiRequestTask<T>) {
            val backoffMillis = (1L shl min(task.retryCount, 5)) * 1000L

            // 使用虚拟线程等待后重新入队
            Thread.ofVirtual().start {
                try {
                    Thread.sleep(backoffMillis)
                    if (!task.timedOut && task.remainingTimeMillis() > 1000) {
                        taskQueue.put(task) // 重新放回队列，重新竞争限流配额
                    } else {
                        task.completeExceptionally(TimeoutException("Retry aborted: No time left"))
                    }
                } catch (e: Exception) {
                    task.completeExceptionally(e)
                }
            }
        }

        private fun isRecoverable(error: Throwable): Boolean {
            return when (error) {
                // 1. 响应异常处理
                is RestClientResponseException -> {
                    val status = error.statusCode.value()
                    // 429 代表限流，500/502/503/504 代表服务器抖动，这些都值得重试
                    status == 429 || status >= 500
                }
                // 2. 网络层异常（连接超时、Socket 异常等）
                is IOException -> true
                // 3. 其他业务错误（如 400 参数错误, 401 授权错误, 404 不存在）不应重试
                else -> false
            }
        }
    }

    // 请求任务封装
    private data class ApiRequestTask<T: Any>(
        val request: (RestClient) -> T,
        val future: CompletableFuture<T>,
        val isBackground: Boolean,
        val priority: Int,
        val timeoutSeconds: Long,
        val createdAt: Long = System.currentTimeMillis(),
        var retryCount: Int = 0,
        var timedOut: Boolean = false
    ) {
        fun complete(result: T) {
            if (!timedOut && !future.isDone) {
                future.complete(result)
            }
        }

        fun completeExceptionally(error: Throwable) {
            if (!timedOut && !future.isDone) {
                future.completeExceptionally(error)
            }
        }

        fun markTimedOut() {
            timedOut = true
        }

        fun remainingTimeMillis(): Long {
            val elapsed = System.currentTimeMillis() - createdAt
            return max(0, timeoutSeconds * 1000 - elapsed)
        }

        fun retryOrFail(error: Throwable) {
            if (retryCount < MAX_RETRIES && !timedOut && remainingTimeMillis() > 1000) {
                retryCount++
                // 指数退避
                val backoffMillis = (1L shl min(retryCount, 5)) * 1000L
                Thread.ofVirtual().start {
                    Thread.sleep(backoffMillis)
                    // 重新加入队列（如果还有时间）
                    // if (remainingTimeMillis() > 1000 && !timedOut) {
                        // 这里需要重新加入任务队列，但为了简化，我们直接重新执行
                        // 在实际实现中，应该有一个方法将任务重新放入队列
                    // }
                }
            } else {
                completeExceptionally(error)
            }
        }
    }

    // 自适应限流器
    private class AdaptiveRateLimiter(
        private val baseQuotaPerSecond: Int,
        private val burstCapacity: Int,
        maxQuotaPerMinute: Int
    ) {
        private val tokens = AtomicLong(burstCapacity.toLong())
        private val lastRefillTime = AtomicLong(System.currentTimeMillis())
        private val lock = Any()

        private val minuteTracker = SlidingWindowQuotaTracker(60000L, maxQuotaPerMinute)

        fun acquireWithTimeout(timeoutMillis: Long): Boolean {
            val deadline = System.currentTimeMillis() + timeoutMillis

            while (System.currentTimeMillis() < deadline) {
                if (tryAcquire()) {
                    return true
                }

                // 计算下一次补充的时间
                val nextRefill = lastRefillTime.get() + 1000L
                val waitTime = max(1, min(nextRefill - System.currentTimeMillis(), 100L))

                try {
                    Thread.sleep(waitTime)
                } catch (_: InterruptedException) {
                    Thread.currentThread().interrupt()
                    return false
                }
            }

            return false
        }

        private fun tryAcquire(): Boolean {
            refillTokens()

            synchronized(lock) {
                if (tokens.get() > 0) {
                    if (minuteTracker.tryAcquire()) {
                        tokens.decrementAndGet()
                        return true
                    }
                }
            }

            return false
        }

        private fun refillTokens() {
            val now = System.currentTimeMillis()
            val last = lastRefillTime.get()

            if (now - last >= 1000) {
                synchronized(lock) {
                    if (lastRefillTime.compareAndSet(last, now)) {
                        val current = tokens.get()
                        val toAdd = baseQuotaPerSecond.toLong()
                        tokens.set(min(burstCapacity.toLong(), current + toAdd))
                    }
                }
            }
        }

        fun reset() {
            tokens.set(0)
            lastRefillTime.set(System.currentTimeMillis())
        }
    }

    // 滑动窗口配额跟踪器
    private class SlidingWindowQuotaTracker(
        private val windowSizeMillis: Long,
        private val maxRequests: Int
    ) {
        private val timestamps = ConcurrentLinkedDeque<Long>()
        private val lock = Any()

        fun tryAcquire(): Boolean {
            synchronized(lock) {
                val now = System.currentTimeMillis()
                val windowStart = now - windowSizeMillis

                // 清理过期记录
                while (timestamps.isNotEmpty() && timestamps.peekFirst() < windowStart) {
                    timestamps.pollFirst()
                }

                if (timestamps.size < maxRequests) {
                    timestamps.addLast(now)
                    return true
                }

                return false
            }
        }
    }

    // 熔断器状态
    private enum class CircuitBreakerState {
        CLOSED, OPEN, // HALF_OPEN
    }

    data class OauthTokenResponse(
        @field:JsonProperty("access_token") val accessToken: String,
        @field:JsonProperty("refresh_token") val refreshToken: String,
        @field:JsonProperty("expires_in") val expiresIn: Long,
    )

    fun syncUserToken(user: BindUser, isFirstTime: Boolean): String? {
        val token = user.refreshToken

        if (token.isNullOrBlank()) {
            throw NetworkException.UserException.Unauthorized()
        }

        val b = mapOf(
            "client_id" to oauthID.toString(),
            "client_secret" to oauthToken,
            "redirect_uri" to redirectUrl,
            "grant_type" to if (isFirstTime) "authorization_code" else "refresh_token",
            (if (isFirstTime) "code" else "refresh_token") to token
        )

        val rawFormString = b.entries.joinToString("&") {
            val key = URLEncoder.encode(it.key, StandardCharsets.UTF_8.name())
            val value = URLEncoder.encode(it.value, StandardCharsets.UTF_8.name())
            "$key=$value"
        }

        val resp = try {
            osuApiRestClient.post()
                .uri("https://osu.ppy.sh/oauth/token")
                .accept(MediaType.APPLICATION_JSON)
                .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                .body(rawFormString)
                .exchangeToBody<OauthTokenResponse>()
        } catch (e: Exception) {
            val ex = e.findCauseOfType<HttpStatusCodeException>()

            when(ex?.statusCode?.value()) {
                400 -> {
                    val body = ex.responseBodyAsString

                    if (body.contains("invalid_grant") || body.contains("Token has been revoked")) {
                        bindDao.downgradeBind(user.userID)
                        log.warn("更新令牌失败：玩家撤回了令牌授权，退回到名称绑定：${user.userID}")
                        return null
                        // throw NetworkException.UserException.TokenRevoked()
                    }

                    log.error("更新令牌失败：请求错误 400：${ex.responseBodyAsString}")
                    throw NetworkException.UserException.BadRequest()
                }

                401 -> {
                    bindDao.downgradeBind(user.userID)
                    log.warn("更新令牌失败：令牌过期，退回到名称绑定：${user.userID}")
                    return null
                }

                403 -> throw NetworkException.UserException.Forbidden()
                404 -> throw NetworkException.UserException.NotFound()
                408 -> throw NetworkException.UserException.RequestTimeout()
                422 -> throw NetworkException.UserException.UnprocessableEntity()
                429 -> throw NetworkException.UserException.TooManyRequests()
                500 -> throw NetworkException.UserException.InternalServerError()
                502 -> throw NetworkException.UserException.BadGateWay()
                503 -> throw NetworkException.UserException.ServiceUnavailable()
                504 -> throw NetworkException.UserException.GatewayTimeout()

                else -> {
                    if (e !is CancellationException && e !is NetworkException.UserException) {
                        log.error("刷新玩家令牌：未知错误", e)
                        throw NetworkException.UserException.Undefined(e)
                    } else {
                        throw e
                    }
                }
            }

        }

        user.accessToken = resp.accessToken
        user.refreshToken = resp.refreshToken
        val time = user.setTimeToAfter(resp.expiresIn * 1000)

        log.debug("同步用户令牌：{}, {}, {}s", user.userID, user.username, resp.expiresIn)

        if (isFirstTime) {
            // 不要在这里绑定！这样会导致已经绑定过的玩家数据库里又多一份绑定信息
            // 并且，这里的 userID 一定是 0
            // bindDao.saveBind(result)
        } else {
            bindDao.updateToken(BindUser(user.userID, resp.accessToken, resp.refreshToken, time))
        }

        return resp.accessToken
    }

    @EventListener(ApplicationReadyEvent::class)
    fun onApplicationReady() {
        val scheduler = Executors.newSingleThreadScheduledExecutor(
            Thread.ofVirtual().factory()
        )
        val maxAttempts = 30
        var attempts = 0

        scheduler.scheduleAtFixedRate({
            try {
                getBotToken()

                val remainingMinutes = ((tokenExpiresAt - System.currentTimeMillis()).coerceAtLeast(0L)) / 60_000L
                if (botTokenFromRecovery) {
                    log.info("已复用恢复的历史机器人全局令牌，无需重新获取（剩余约 {} 分钟有效）", remainingMinutes)
                } else {
                    log.info("机器人全局令牌已就绪（剩余约 {} 分钟有效）", remainingMinutes)
                }

                scheduler.shutdown() // 成功后停止调度
            } catch (e: Exception) {
                attempts++

                if (e is HttpClientErrorException || e is HttpServerErrorException) {
                    log.warn("获取令牌失败（第${attempts}次）：${e.statusCode.value()}\n可能是您没有填写正确的客户端编号和信息，或是网络错误。")
                } else {
                    log.warn("获取令牌失败（第${attempts}次）：", e)
                }

                if (attempts >= maxAttempts) {
                    log.error("获取令牌失败：已重试${maxAttempts}次（30分钟），停止尝试")
                    scheduler.shutdown()
                }
            }
        }, 0, 60, TimeUnit.SECONDS)
    }
}
