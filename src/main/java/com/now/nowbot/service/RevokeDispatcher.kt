package com.now.nowbot.service

import com.mikuac.shiro.core.Bot
import com.mikuac.shiro.core.BotContainer
import com.now.nowbot.cache.QQMessageCacheProvider
import com.now.nowbot.mapper.TemporaryCacheRepository
import com.now.nowbot.qq.event.getResponseFromStringOrArray
import com.now.nowbot.throwable.botRuntimeException.IllegalStateException
import com.now.nowbot.throwable.botRuntimeException.UnsupportedOperationException
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import java.util.*
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

@Service
class RevokeDispatcher(
    private val bots: BotContainer,
    private val messages: QQMessageCacheProvider,
    private val cache: TemporaryCacheRepository,
    private val notifications: PostgresNotificationService,
) {
    data class Request(
        val group: Long,
        val sender: Long,
        val message: Long,
        val time: Long,
        val admins: List<Long> = emptyList(),
    )

    private val log = LoggerFactory.getLogger(javaClass)
    private val pending = ConcurrentHashMap<String, CompletableFuture<Boolean>>()

    init {
        notifications.subscribe(REQUEST, ::receive)
        notifications.subscribe(RESULT, ::complete)
    }

    fun revoke(request: Request, administrators: () -> List<Long>) {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(3)
        val sender = bots.robots[request.sender]
        if (sender != null) {
            if (eligible(sender, request)) return delete(sender, request.message)
        } else if (dispatch(request, deadline)) return

        val admins = administrators().filterNot { it == request.sender }
        if (admins.isNotEmpty()) {
            val fallback = request.copy(admins = admins)
            val local = admins.firstNotNullOfOrNull { bots.robots[it]?.takeIf { bot -> eligible(bot, fallback) } }
            if (local != null) return delete(local, fallback.message)
            if (dispatch(fallback, deadline)) return
        }
        throw UnsupportedOperationException.BotOperation.NoRoledBot()
    }

    fun delete(bot: Bot, message: Long) {
        val operation = runCatching { bot.deleteMsg(message.toInt()) }.getOrNull()
        log.info(
            "撤回消息 bot={}, message={}, status={}, code={}",
            bot.selfId,
            message,
            operation?.status,
            operation?.retCode
        )
        if (operation?.retCode?.toString() != "0") throw IllegalStateException.Revoke(message.toString())
    }

    private fun eligible(bot: Bot, request: Request): Boolean = runCatching {
        if (request.admins.isNotEmpty() || System.currentTimeMillis() / 1000 - request.time > 120) {
            val role = bot.getGroupMemberInfo(request.group, bot.selfId, false).data?.role
            if (role != "owner" && role != "admin") return false
        }
        val msg = bot.getResponseFromStringOrArray(request.message.toInt())
        if (msg.sender?.userId != request.sender || msg.messageID?.toLong() != request.message) return false
        if (msg.groupID != null) return msg.groupID == request.group
        // 部分 OneBot 的 get_msg 不返回群号, 仅允许原发送端按本群发送记录确认.
        bot.selfId == request.sender &&
                messages.sentMessageID(request.group, request.sender, request.message, request.time) == request.message
    }.getOrDefault(false)

    private fun receive(id: String) {
        if (id.length != 36) return
        val entry = cache.get(REQUEST, id) ?: return
        val request = entry.decode<Request>()
        val candidates = request.admins.ifEmpty { listOf(request.sender) }
        val bot =
            candidates.firstNotNullOfOrNull { bots.robots[it]?.takeIf { bot -> eligible(bot, request) } } ?: return
        if (!cache.remove(REQUEST, id, entry.version)) return
        val success = runCatching { delete(bot, request.message) }.isSuccess
        cache.put(RESULT, id, success, 10)
        notifications.publish(RESULT, id)
    }

    private fun complete(id: String) {
        val future = pending[id] ?: return
        cache.get(RESULT, id)?.let { future.complete(it.decode<Boolean>()) }
    }

    // 只有成功取消尚未认领的请求, 才能交给其他机器人重试.
    private fun dispatch(request: Request, deadline: Long): Boolean {
        if (System.nanoTime() >= deadline) return false
        val id = UUID.randomUUID().toString()
        val result = CompletableFuture<Boolean>()
        pending[id] = result
        try {
            val version = cache.put(REQUEST, id, request, 10)
            notifications.publish(REQUEST, id)
            val remaining = deadline - System.nanoTime()
            val wait = if (request.admins.isEmpty()) minOf(remaining, TimeUnit.SECONDS.toNanos(1)) else remaining
            val success = try {
                result.get(wait, TimeUnit.NANOSECONDS)
            } catch (_: TimeoutException) {
                if (cache.remove(REQUEST, id, version)) return false
                complete(id)
                try {
                    result.get(deadline - System.nanoTime(), TimeUnit.NANOSECONDS)
                } catch (_: TimeoutException) {
                    cache.get(RESULT, id)?.decode<Boolean>() ?: false
                }
            }
            if (!success) throw IllegalStateException.Revoke(request.message.toString())
            return true
        } finally {
            pending.remove(id)
        }
    }

    private companion object {
        const val REQUEST = "nowbot_revoke"
        const val RESULT = "nowbot_revoke_result"
    }
}
