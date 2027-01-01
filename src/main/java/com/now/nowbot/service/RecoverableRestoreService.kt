package com.now.nowbot.service

import com.mikuac.shiro.core.Bot
import com.mikuac.shiro.core.BotContainer
import com.mikuac.shiro.enums.ActionPathEnum
import com.now.nowbot.dao.RecoverableDao
import com.now.nowbot.entity.Recoverable
import com.now.nowbot.model.enums.RecoverableStatus
import jakarta.annotation.PostConstruct
import jakarta.annotation.PreDestroy
import org.slf4j.LoggerFactory
import org.springframework.boot.context.event.ApplicationReadyEvent
import org.springframework.context.ApplicationContext
import org.springframework.context.event.EventListener
import org.springframework.core.Ordered
import org.springframework.core.annotation.Order
import org.springframework.stereotype.Service
import java.util.concurrent.*
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.random.Random

/**
 * 可恢复任务的上线恢复服务。
 *
 * 启动时不会立刻恢复任务；它等待机器人实例连接，拿到机器人所在的群聊后，
 * 再找到群聊匹配的任务，向目标群发送“正在恢复服务 ...”的提示，然后调用
 * [RecoverableService.resume]。
 *
 * 提示消息之间有 1.5 秒间隔，避免触发平台限速。恢复失败会重试几次；
 * 仍然失败时保留任务，等下一次机器人上线或下次启动再处理。
 */
@Service
class RecoverableRestoreService(
    private val recoverableDao: RecoverableDao,
    private val botContainer: BotContainer,
    private val applicationContext: ApplicationContext,
) {
    companion object {
        private val log = LoggerFactory.getLogger(RecoverableRestoreService::class.java)

        @Volatile
        private var instance: RecoverableRestoreService? = null

        /**
         * 找一个当前在线、并且位于目标群里的机器人。
         *
         * 同一个群可能有多个机器人，因此恢复时不绑定启动任务时的 botID，
         * 只要群号匹配就由当前在线的机器人接手。
         */
        fun findBotForGroup(groupID: Long): Bot? {
            return instance?.findBotForGroup(groupID)
        }

        /** 两条恢复提示之间的基础间隔，实际还会加上随机抖动 */
        private const val NOTICE_BASE_INTERVAL_MILLIS = 1500L

        /** 随机抖动上限：不超过 1 秒 */
        private const val NOTICE_JITTER_MILLIS = 1000L

        private const val MAX_RESUME_ATTEMPTS = 3

        private const val RESUME_RETRY_DELAY_SECONDS = 2L

        /** 过期任务的检查间隔 */
        private const val EXPIRE_CHECK_INTERVAL_MINUTES = 10L
    }

    private data class RestoreJob(
        val bot: Bot?,
        val task: Recoverable,
        val targetGroups: Set<Long>,
        val attempt: Int = 1,
    )

    private val services: Map<String, RecoverableService> by lazy {
        applicationContext.getBeansOfType(RecoverableService::class.java)
    }

    private val queue = LinkedBlockingQueue<RestoreJob>()
    private val restoredIDs = ConcurrentHashMap.newKeySet<Long>()
    private val queuedIDs = ConcurrentHashMap.newKeySet<Long>()
    private val notifiedKeys = ConcurrentHashMap.newKeySet<String>()
    private val scanningBots = ConcurrentHashMap.newKeySet<Bot>()
    private val expireCheckStarted = AtomicBoolean(false)

    /**
     * 每个机器人账号成功获取到的群聊集合。
     *
     * 机器人反复重连时直接使用这里的结果，不会重复请求群列表。
     */
    private val botGroups = ConcurrentHashMap<Long, Set<Long>>()
    private val groupRequests = ConcurrentHashMap<Bot, CompletableFuture<Set<Long>?>>()
    private val groupExecutor = Executors.newThreadPerTaskExecutor(
        Thread.ofVirtual().name("recoverable-groups-", 0).factory()
    )

    private val running = AtomicBoolean(true)

    private val scheduler = Executors.newSingleThreadScheduledExecutor(
        Thread.ofVirtual().name("recoverable-bot-", 0).factory()
    )

    private val worker = Thread.ofVirtual().name("recoverable-restore-worker").start {
        processQueue()
    }

    /**
     * 应用启动时，如果已经有机器人连上了，立即为它们各扫描一次。
     * 正常情况下机器人会在启动之后才连上，由 [onBotOnline] 触发。
     */
    @PostConstruct
    fun init() {
        instance = this
    }

    @EventListener(ApplicationReadyEvent::class)
    @Order(Ordered.HIGHEST_PRECEDENCE)
    fun restoreExistingBots() {
        // 不依赖群聊的全局状态（例如机器人令牌）先于机器人上线恢复，
        // 这样后续请求可以直接复用停机前保存的令牌。
        restoreImmediateTasks()
        startExpireCheck()
        botContainer.robots.values.toList().forEach { onBotOnline(it) }
    }

    /**
     * 启动后立刻恢复不依赖机器人和群聊的任务。
     *
     * 与群聊任务不同，这类任务不需要等待机器人上线，也不会发送恢复提示；
     * 这里直接在当前事件线程里处理，保证令牌等状态在其它启动任务之前可用。
     */
    private fun restoreImmediateTasks() {
        if (!running.get()) return

        val tasks = try {
            recoverableDao.findUnfinished()
        } catch (e: Exception) {
            log.error(
                "可恢复任务：读取待立即恢复任务失败：{}",
                e.message ?: e::class.java.simpleName,
            )
            return
        }

        tasks.forEach { task ->
            val taskID = task.id ?: return@forEach
            if (taskID in restoredIDs) return@forEach

            val service = services[task.name] ?: return@forEach

            val immediate = try {
                service.restoreImmediately(task)
            } catch (e: Throwable) {
                log.warn(
                    "可恢复任务：判断任务 {} 是否需要立即恢复失败：{}",
                    taskID,
                    e.message ?: e::class.java.simpleName,
                )
                false
            }
            if (!immediate) return@forEach

            if (task.expired) {
                discardExpiredImmediate(task)
                return@forEach
            }

            if (queuedIDs.add(taskID)) {
                log.info("可恢复任务：立即恢复 id={}, name={}", taskID, task.name)
                process(RestoreJob(null, task, emptySet()))
            }
        }
    }

    /**
     * 立即恢复的全局任务过期后直接从数据库删除，不再保留其中的状态。
     *
     * 其他群聊任务仍然沿用“标记失败并清空参数”的旧逻辑。
     */
    private fun discardExpiredImmediate(task: Recoverable) {
        val taskID = task.id ?: return

        val deleted = try {
            recoverableDao.delete(taskID)
        } catch (e: Exception) {
            log.error(
                "可恢复任务：删除过期的立即恢复任务 {} 失败：{}",
                taskID,
                e.message ?: e::class.java.simpleName,
            )
            runCatching { recoverableDao.fail(taskID) }
            false
        }

        if (deleted) {
            log.warn("可恢复任务：功能={} 的立即恢复快照已过期，已从数据库删除且未使用", task.name)
        }
    }

    /**
     * 找一个当前在线、并且位于目标群里的机器人。
     */
    fun findBotForGroup(groupID: Long): Bot? {
        botGroups.forEach { (selfId, groups) ->
            if (groupID in groups) {
                botContainer.robots[selfId]?.let { return it }
            }
        }
        if (!running.get()) return null

        // 没有群任务时不预热缓存, 审核等首次查询只等到有一个在线账号匹配.
        val match = CompletableFuture<Bot?>()
        val requests = botContainer.robots.values.map { bot ->
            groupsFor(bot).thenAccept { groups ->
                if (groups != null && groupID in groups && botContainer.robots[bot.selfId] === bot) {
                    match.complete(bot)
                }
            }
        }
        CompletableFuture.allOf(*requests.toTypedArray()).whenComplete { _, _ -> match.complete(null) }
        return match.completeOnTimeout(null, 2, TimeUnit.SECONDS).join()
    }

    /**
     * 机器人上线：读取它所在的群聊，寻找群号匹配的未完成任务。
     */
    fun onBotOnline(bot: Bot) {
        if (!running.get() || !scanningBots.add(bot)) return

        scheduler.schedule({ scanBot(bot) }, RESUME_RETRY_DELAY_SECONDS, TimeUnit.SECONDS)
    }

    fun onBotOffline(account: Long) {
        // 已经被取出的任务可能正在使用这个机器人；失败后会走重试/保留逻辑。
        log.info("可恢复任务：机器人 {} 已离线", account)
    }

    /**
     * 某条任务是否已经成功恢复。管理器在停机时用它判断哪些快照还不能丢弃。
     */
    fun isRestored(id: Long): Boolean = id in restoredIDs

    /**
     * 任务已经进入终态，之后不需要再按“已恢复任务”对待。
     */
    fun forget(id: Long) {
        restoredIDs.remove(id)
        queuedIDs.remove(id)
    }

    fun shutdown() {
        if (running.compareAndSet(true, false)) {
            if (instance === this) {
                instance = null
            }

            scheduler.shutdownNow()
            groupExecutor.shutdownNow()
            worker.interrupt()

            try {
                worker.join(2_000L)
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
            }
        }
    }

    @PreDestroy
    fun onDestroy() {
        shutdown()
    }

    private fun scanBot(bot: Bot, attempt: Int = 1) {
        if (!running.get() || botContainer.robots[bot.selfId] !== bot) {
            scanningBots.remove(bot)
            return
        }

        if (botGroups[bot.selfId] == null && pendingGroupTasks().isEmpty()) {
            scanningBots.remove(bot)
            return
        }

        groupsFor(bot).whenCompleteAsync({ groups, error ->
            if (!running.get() || botContainer.robots[bot.selfId] !== bot) {
                scanningBots.remove(bot)
                return@whenCompleteAsync
            }
            if (error != null) log.warn("可恢复任务: 机器人 {} 查询群列表异常", bot.selfId, error)
            if (groups == null && attempt < MAX_RESUME_ATTEMPTS) {
                scheduler.schedule({ scanBot(bot, attempt + 1) }, RESUME_RETRY_DELAY_SECONDS, TimeUnit.SECONDS)
                return@whenCompleteAsync
            }

            scanningBots.remove(bot)
            if (groups == null) {
                log.warn("可恢复任务: 机器人 {} 获取群列表失败 {} 次, 等待下次上线", bot.selfId, attempt)
            } else if (groups.isNotEmpty()) {
                // 等待回执期间, 其他账号可能已恢复并结束了同一任务.
                scanTasks(bot, groups)
            }
        }, scheduler)
    }

    private fun groupsFor(bot: Bot): CompletableFuture<Set<Long>?> {
        botGroups[bot.selfId]?.let { return CompletableFuture.completedFuture(it) }
        val request = groupRequests.computeIfAbsent(bot) {
            CompletableFuture.supplyAsync({
                val groups = botGroups[bot.selfId] ?: requestGroupIDs(bot)
                if (!groups.isNullOrEmpty() && botContainer.robots[bot.selfId] === bot) botGroups[bot.selfId] = groups
                groups
            }, groupExecutor)
        }
        request.whenComplete { _, _ -> groupRequests.remove(bot, request) }
        return request
    }

    private fun requestGroupIDs(bot: Bot): Set<Long>? {
        val response = try {
            bot.customRawRequest(ActionPathEnum.GET_GROUP_LIST, null)
        } catch (e: Exception) {
            log.warn("可恢复任务: 读取机器人 {} 的群聊失败: {}", bot.selfId, e.message)
            return null
        }
        if (response == null || response.status == "failed" || (response.retCode ?: 0) != 0) return null

        fun groupID(value: Any?): Long? {
            val group = value as? Map<*, *> ?: return null
            return (group["group_id"] ?: group["groupId"])?.toString()?.toLongOrNull()?.takeIf { it > 0 }
        }

        return when (val data = response.data) {
            is List<*> -> data.mapNotNull(::groupID).toSet().takeIf { data.isEmpty() || it.isNotEmpty() }
            is Map<*, *> -> groupID(data)?.let { setOf(it) }
            else -> null
        }
    }

    private fun startExpireCheck() {
        if (!expireCheckStarted.compareAndSet(false, true)) return

        failExpiredTasks()
        scheduler.scheduleWithFixedDelay(
            { failExpiredTasks() },
            EXPIRE_CHECK_INTERVAL_MINUTES,
            EXPIRE_CHECK_INTERVAL_MINUTES,
            TimeUnit.MINUTES,
        )
    }

    private fun failExpiredTasks() {
        if (!running.get()) return

        val tasks = try {
            recoverableDao.findUnfinished()
        } catch (e: Exception) {
            log.error("可恢复任务：检查过期任务失败：{}", e.message ?: e::class.java.simpleName)
            return
        }

        tasks.filter { it.expired }.forEach { failExpired(it) }
    }

    private fun failExpired(task: Recoverable) {
        val taskID = task.id ?: return

        val groups = try {
            services[task.name]?.targetGroups(task) ?: emptySet()
        } catch (_: Throwable) {
            emptySet()
        }

        runCatching { recoverableDao.fail(taskID) }
            .onSuccess {
                log.warn(
                    "可恢复任务已过期，已标记失败：功能={}, 群聊ID={}",
                    task.name,
                    groups.joinToString(",").ifBlank { "未知" },
                )
            }
            .onFailure { e ->
                log.error(
                    "可恢复任务：标记过期任务 {} 失败：{}",
                    taskID,
                    e.message ?: e::class.java.simpleName,
                )
            }
    }

    private fun scanTasks(bot: Bot, groups: Set<Long>) {
        pendingGroupTasks().forEach { (task, targets) ->
            val taskID = task.id ?: return@forEach
            val matched = targets intersect groups
            if (matched.isNotEmpty() && queuedIDs.add(taskID)) {
                log.info("可恢复任务: 机器人 {} 匹配到任务 id={}, name={}, 准备恢复", bot.selfId, taskID, task.name)
                queue.offer(RestoreJob(bot, task, matched))
            }
        }
    }

    private fun pendingGroupTasks(): List<Pair<Recoverable, Set<Long>>> {
        val tasks = try {
            recoverableDao.findUnfinished()
        } catch (e: Exception) {
            log.error(
                "可恢复任务：读取未完成任务失败：{}",
                e.message ?: e::class.java.simpleName,
            )
            return emptyList()
        }

        val pending = mutableListOf<Pair<Recoverable, Set<Long>>>()
        tasks.forEach { task ->
            val taskID = task.id ?: return@forEach
            if (taskID in restoredIDs || taskID in queuedIDs) return@forEach

            if (task.expired) {
                failExpired(task)
                return@forEach
            }

            val service = services[task.name]
            if (service == null) {
                log.error("可恢复任务：没有找到服务 {}，标记为失败", task.name)
                runCatching { recoverableDao.fail(taskID) }
                return@forEach
            }

            val immediate = try {
                service.restoreImmediately(task)
            } catch (e: Throwable) {
                log.warn(
                    "可恢复任务：判断任务 {} 是否需要立即恢复失败：{}",
                    taskID,
                    e.message ?: e::class.java.simpleName,
                )
                false
            }
            // 已经由启动时的立即恢复流程处理，不等待群聊匹配。
            if (immediate) return@forEach

            val targetGroups = try {
                service.targetGroups(task)
            } catch (e: Throwable) {
                log.warn(
                    "可恢复任务：解析任务 {} 的目标群聊失败：{}",
                    taskID,
                    e.message ?: e::class.java.simpleName,
                )
                emptySet()
            }

            if (targetGroups.isNotEmpty()) pending.add(task to targetGroups)
        }
        return pending
    }

    private fun processQueue() {
        while (running.get()) {
            val job = try {
                queue.take()
            } catch (_: InterruptedException) {
                break
            }

            process(job)
        }
    }

    private fun process(job: RestoreJob) {
        val taskID = job.task.id ?: run {
            queuedIDs.remove(job.task.id)
            return
        }

        try {
            if (taskID in restoredIDs) return

            // 先把每个目标群的提示发出去，间隔 1.5 秒，避免触发限速。
            job.targetGroups.forEach { groupID ->
                if (!running.get()) return

                val key = "$groupID:${job.task.name}"
                if (notifiedKeys.add(key)) {
                    // 同一个群里可能有多个机器人，优先使用当前在线的那个发提示。
                    val noticeBot = findBotForGroup(groupID) ?: job.bot

                    if (noticeBot == null) {
                        log.warn("可恢复任务：找不到可以向群 {} 发送恢复提示的机器人", groupID)
                        return@forEach
                    }

                    try {
                        noticeBot.sendGroupMsg(groupID, "正在恢复服务 ${job.task.name}...", false)
                        log.info(
                            "可恢复任务：已在群 {} 提示正在恢复服务 {}",
                            groupID, job.task.name,
                        )
                    } catch (e: Throwable) {
                        log.warn(
                            "可恢复任务：向群 {} 发送恢复提示失败：{}",
                            groupID,
                            e.message ?: e::class.java.simpleName,
                        )
                    }

                    sleepNotice()
                }
            }

            if (!running.get()) return

            if (job.task.expired) {
                if (job.bot == null) {
                    discardExpiredImmediate(job.task)
                } else {
                    failExpired(job.task)
                }
                return
            }

            val service = services[job.task.name]
            if (service == null) {
                log.error("可恢复任务：没有找到服务 {}，标记为失败", job.task.name)
                recoverableDao.fail(taskID)
                return
            }

            when (service.resume(job.task)) {
                RecoverableResumeResult.RESUMED -> {
                    if (recoverableDao.updateStatus(taskID, RecoverableStatus.RUNNING)) {
                        restoredIDs.add(taskID)
                        log.info("可恢复任务恢复成功: id={}, name={}", taskID, job.task.name)
                    } else {
                        // 恢复期间任务已经自己结束并被标记完成，不能再改回 RUNNING。
                        log.info("可恢复任务在恢复期间已结束: id={}, name={}", taskID, job.task.name)
                    }
                }

                RecoverableResumeResult.FINISHED -> {
                    recoverableDao.finish(taskID)
                    log.info("可恢复任务已结束，标记完成: id={}, name={}", taskID, job.task.name)
                }

                RecoverableResumeResult.RETRY -> retry(job, "服务拒绝恢复")
            }
        } catch (e: Throwable) {
            retry(job, e.message ?: e::class.java.simpleName)
        } finally {
            queuedIDs.remove(taskID)
        }
    }

    private fun retry(job: RestoreJob, reason: String) {
        val taskID = job.task.id ?: return
        if (taskID in restoredIDs) return

        if (!running.get()) return

        if (job.attempt >= MAX_RESUME_ATTEMPTS) {
            log.warn(
                "可恢复任务：id={}, name={} 恢复失败（{}），保留任务等待下一次机器人上线",
                taskID, job.task.name, reason,
            )
            return
        }

        scheduler.schedule({
            if (running.get() && queuedIDs.add(taskID)) {
                queue.offer(job.copy(attempt = job.attempt + 1))
            }
        }, RESUME_RETRY_DELAY_SECONDS, TimeUnit.SECONDS)
    }

    private fun sleepNotice() {
        val delay = NOTICE_BASE_INTERVAL_MILLIS + Random.nextLong(NOTICE_JITTER_MILLIS + 1)

        try {
            Thread.sleep(delay)
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
        }
    }
}
