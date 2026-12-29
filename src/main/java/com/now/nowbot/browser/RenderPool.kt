package com.now.nowbot.browser

import com.now.nowbot.config.BrowserConfig
import com.now.nowbot.image.render.RenderBudget
import org.slf4j.LoggerFactory
import java.util.*
import java.util.concurrent.*
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

internal class RenderPool(private val config: BrowserConfig) {
    private val log = LoggerFactory.getLogger(RenderPool::class.java)
    private val lock = ReentrantLock()
    private val available = lock.newCondition()
    private val watchdog = ScheduledThreadPoolExecutor(1, ThreadFactory { runnable ->
        Thread(runnable, "html-renderer-watchdog").apply { isDaemon = true }
    }).apply { removeOnCancelPolicy = true }
    private val timers = mutableMapOf<RenderSlot, ScheduledFuture<*>>()
    private val idle = ArrayDeque<RenderSlot>()
    private val retiring = mutableSetOf<RenderSlot>()
    private var nextIndex = 0
    private var closed = false
    private var cleanupFailed = false

    fun render(html: String, options: ScreenshotOptions): ByteArray {
        val timeout = minOf(
            config.renderTimeoutMillis,
            options.timeoutMillis ?: Long.MAX_VALUE,
            RenderBudget.remainingMillis(),
        )
        val deadline = RenderDeadline(timeout)
        val lease = options.resourceLease
        lease?.retain()
        val future = try {
            submit(deadline) { slot ->
                // 调用方可能已超时或被中断, 只有槽线程能确认页面不再使用素材.
                try {
                    slot.execute(html, options, deadline)
                } finally {
                    lease?.release()
                }
            }
        } catch (t: Throwable) {
            lease?.release()
            throw t
        }

        try {
            return future.get(deadline.remainingNanos(), TimeUnit.NANOSECONDS)
        } catch (_: TimeoutException) {
            throw RenderException("等待渲染结果超时 (${options.format}, 上限 ${timeout}ms)")
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
            throw RenderException("等待渲染结果时被中断", e)
        } catch (e: ExecutionException) {
            val cause = e.cause
            if (cause is RenderException) throw cause
            throw RenderException("渲染任务异常: ${cause?.javaClass?.simpleName}")
        }
    }

    private fun submit(deadline: RenderDeadline, render: (RenderSlot) -> ByteArray): Future<ByteArray> = lock.withLock {
        val slot = acquire(deadline)
        try {
            arm(slot, deadline.remainingMillis() + config.resultWaitGraceMillis)
            slot.executor.submit(Callable {
                try {
                    render(slot)
                } finally {
                    release(slot)
                }
            })
        } catch (t: Throwable) {
            retire(slot)
            throw t
        }
    }

    private fun acquire(deadline: RenderDeadline): RenderSlot {
        val waitMillis = minOf(config.acquireTimeoutMillis, deadline.remainingMillis())
        val waitUntil = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(waitMillis)
        while (true) {
            check(!closed) { "HtmlRenderer 已关闭" }
            if (Thread.currentThread().isInterrupted) {
                throw RenderException("等待空闲渲染槽位时被中断", InterruptedException())
            }
            val remaining = waitUntil - System.nanoTime()
            if (remaining <= 0L) {
                throw RenderException("等待空闲渲染槽位超时 (${waitMillis}ms, poolSize=${config.poolSize})")
            }
            idle.pollFirst()?.let { return it }
            // 卡死的旧线程退出前仍占用资源, 连续超时不能无限创建替代进程.
            if (timers.size < config.poolSize && timers.size + retiring.size < 2 * config.poolSize) {
                return RenderSlot(nextIndex++, config, ::onClosed)
            }
            try {
                available.awaitNanos(remaining)
            } catch (e: InterruptedException) {
                Thread.currentThread().interrupt()
                throw RenderException("等待空闲渲染槽位时被中断", e)
            }
        }
    }

    private fun release(slot: RenderSlot) = lock.withLock {
        if (slot !in timers) return@withLock
        idle.addFirst(slot)
        if (!closed) arm(slot, config.idleTimeoutMillis)
        available.signalAll()
    }

    private fun arm(slot: RenderSlot, delayMillis: Long) {
        lateinit var timer: ScheduledFuture<*>
        timer = watchdog.schedule(Runnable {
            lock.withLock {
                // 旧回调可能已启动且正在等锁, 不能回收已转借的槽位.
                if (closed || timers[slot] !== timer) return@withLock
                if (slot !in idle) {
                    log.warn("渲染超过恢复宽限, 隔离槽位 slot={} grace={}ms", slot.slotIndex, config.resultWaitGraceMillis)
                }
                retire(slot)
            }
        }, delayMillis, TimeUnit.MILLISECONDS)
        timers.put(slot, timer)?.cancel(false)
    }

    private fun retire(slot: RenderSlot) {
        timers.remove(slot)?.cancel(false)
        retiring.add(slot)
        slot.shutdown(interrupt = !idle.remove(slot))
        available.signalAll()
    }

    private fun onClosed(slot: RenderSlot, clean: Boolean) = lock.withLock {
        retiring.remove(slot)
        if (!clean) {
            log.warn("浏览器资源清理失败 slot={}", slot.slotIndex)
            if (closed) cleanupFailed = true
        }
        available.signalAll()
    }

    fun close(): Boolean = lock.withLock {
        closed = true
        watchdog.shutdownNow()
        available.signalAll()
        var interrupted = false
        fun await(timeoutMillis: Long, finished: () -> Boolean): Boolean {
            val end = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMillis)
            while (!finished()) {
                val remaining = end - System.nanoTime()
                if (remaining <= 0L) return false
                try {
                    available.awaitNanos(remaining)
                } catch (_: InterruptedException) {
                    interrupted = true
                }
            }
            return true
        }
        val drained = await(config.closeWaitTimeoutMillis) { timers.size == idle.size }
        timers.keys.toList().forEach(::retire)
        val cleaned = await(config.closeCleanupTimeoutMillis) { retiring.isEmpty() }
        if (interrupted) Thread.currentThread().interrupt()
        drained && cleaned && !cleanupFailed
    }
}

internal class RenderDeadline(val totalMillis: Long) {
    private val deadlineNanos = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(totalMillis)

    fun remainingNanos(): Long = (deadlineNanos - System.nanoTime()).coerceAtLeast(0L)

    fun remainingMillis(): Long = TimeUnit.NANOSECONDS.toMillis(remainingNanos())

    fun timeout(stage: String): Double {
        val remaining = remainingMillis()
        if (remaining <= 0L) throw RenderException("渲染超时: $stage (上限 ${totalMillis}ms)")
        return remaining.toDouble()
    }
}
