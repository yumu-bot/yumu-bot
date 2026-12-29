package com.now.nowbot.image.render

import com.now.nowbot.config.BrowserConfig
import jakarta.annotation.PreDestroy
import kotlinx.coroutines.asContextElement
import org.springframework.beans.factory.annotation.Value
import org.springframework.stereotype.Component
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.ExecutionException
import java.util.concurrent.FutureTask
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

internal object RenderBudget {
    private data class Deadline(val end: Long, val assets: Long)
    private val deadline = ThreadLocal<Deadline?>()

    fun remainingMillis(): Long = remaining(deadline.get()?.end)

    fun assetMillis(): Long = remaining(deadline.get()?.assets)

    private fun remaining(end: Long?): Long {
        if (end == null) return Long.MAX_VALUE
        return TimeUnit.NANOSECONDS.toMillis(end - System.nanoTime()).coerceAtLeast(0)
    }

    fun context(): kotlin.coroutines.CoroutineContext = deadline.asContextElement()

    fun <T> runUntil(end: Long, block: () -> T): T {
        val reserve = minOf(10_000L, remaining(end) / 5)
        deadline.set(Deadline(end, end - TimeUnit.MILLISECONDS.toNanos(reserve)))
        try {
            if (remainingMillis() == 0L) throw TimeoutException("渲染请求排队超时")
            return block()
        } finally {
            deadline.remove()
        }
    }
}

@Component
class RenderRequests(
    browser: BrowserConfig,
    @Value("\${render.queue-capacity:16}") queueCapacity: Int,
    @Value("\${render.request-timeout-millis:120000}") private val timeoutMillis: Long,
) {
    init {
        require(queueCapacity in 1..1024)
        require(timeoutMillis in 1_000L..900_000L)
    }

    // 在拼图前排队. 调用者超时后, 仍在执行的任务继续占用并发名额直到真正退出.
    private val executor = ThreadPoolExecutor(
        browser.poolSize, browser.poolSize, 0, TimeUnit.MILLISECONDS,
        ArrayBlockingQueue(queueCapacity), Thread.ofVirtual().name("panel-render-", 0).factory(),
    )

    fun <T> execute(block: () -> T): T {
        val end = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMillis)
        val task = FutureTask<T> { RenderBudget.runUntil(end, block) }
        executor.execute(task)
        try {
            return task.get(end - System.nanoTime(), TimeUnit.NANOSECONDS)
        } catch (e: ExecutionException) {
            throw e.cause ?: e
        } finally {
            if (task.cancel(true)) executor.remove(task)
        }
    }

    @PreDestroy
    fun close() {
        executor.shutdownNow().forEach { (it as FutureTask<*>).cancel(false) }
    }
}
