package com.now.nowbot.listener

import com.mikuac.shiro.annotation.GroupMessageHandler
import com.mikuac.shiro.annotation.common.Shiro
import com.mikuac.shiro.core.Bot
import com.mikuac.shiro.core.BotContainer
import com.mikuac.shiro.dto.event.message.GroupMessageEvent
import com.now.nowbot.cache.QQMessageCacheProvider
import com.now.nowbot.qq.event.MessageEvent
import com.now.nowbot.qq.message.MessageChain
import com.now.nowbot.restrict.RestrictImplement
import com.now.nowbot.restrict.RestrictUtils.isSuperAdmin
import com.now.nowbot.service.IdempotentService
import com.now.nowbot.service.MessageService
import com.now.nowbot.service.PostgresNotificationService
import com.now.nowbot.service.RecoverableRestoreService
import com.now.nowbot.throwable.BotException
import com.now.nowbot.throwable.botRuntimeException.LogException
import com.now.nowbot.util.AsyncMessageUtil
import com.now.nowbot.util.ContextUtil
import kotlinx.coroutines.TimeoutCancellationException
import org.slf4j.Logger
import org.slf4j.LoggerFactory
import org.springframework.beans.BeansException
import org.springframework.core.annotation.Order
import org.springframework.core.codec.DecodingException
import org.springframework.scheduling.annotation.Async
import org.springframework.stereotype.Component
import org.springframework.web.client.UnknownHttpStatusCodeException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.util.*
import java.util.concurrent.ExecutionException
import java.util.concurrent.TimeoutException
import java.util.regex.PatternSyntaxException
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import com.now.nowbot.qq.onebot.event.GroupMessageEvent as OneBotGroupMessageEvent

////////////////////////////////////////////////////////////////////
//                          _ooOoo_                               //
//                         o8888888o                              //
//                         88" . "88                              //
//                         (| ^_^ |)                              //
//                         O\  =  /O                              //
//                      ____/`---'\____                           //
//                    .'  \\|     |//  `.                         //
//                   /  \\|||  :  |||//  \                        //
//                  /  _||||| -:- |||||-  \                       //
//                  |   | \\\  -  /// |   |                       //
//                  | \_|  ''\---/''  |   |                       //
//                  \  .-\__  `-`  ___/-. /                       //
//                ___`. .'  /--.--\  `. . ___                     //
//              ."" '<  `.___\_<|>_/___.'  >'"".                  //
//            | | :  `- \`.;`\ _ /`;.`/ - ` : | |                 //
//            \  \ `-.   \_ __\ /__ _/   .-` /  /                 //
//      ========`-.____`-.___\_____/___.-`____.-'========         //
//                           `=---='                              //
//      ^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^^        //
//              佛祖保佑       永不宕机     永无BUG                   //
////////////////////////////////////////////////////////////////////

@Shiro
@Order(9)
@Component("OneBotListener")
@Suppress("UNUSED")
class OneBotListener(
    private val idempotentService: IdempotentService,
    private val messageCacheProvider: QQMessageCacheProvider,
    private val notifications: PostgresNotificationService,
    private val bots: BotContainer,
) {
    var log: Logger = LoggerFactory.getLogger(OneBotListener::class.java)
    private val instanceID = UUID.randomUUID().toString()

    init {
        notifications.subscribe(REPLY, ::receiveReply)
    }

    private fun receiveReply(payload: String) {
        val parts = payload.split(':')
        if (parts.size != 4 || parts[0] == instanceID) return
        val group = parts[1].toLongOrNull() ?: return
        val sender = parts[2].toLongOrNull() ?: return
        val message = parts[3].toLongOrNull() ?: return
        if (!AsyncMessageUtil.hasWaiter(group, sender)) return

        val event = messageCacheProvider.getMessage(group, message, sender) ?: return
        val bot = bots.robots[event.selfId] ?: RecoverableRestoreService.findBotForGroup(group)
        ?: bots.robots.values.firstOrNull { bot ->
            runCatching { bot.groupList.data?.any { it.groupId == group } == true }.getOrDefault(false)
        } ?: return
        RestrictImplement.notifyWaiters(OneBotGroupMessageEvent(bot, event))
    }

    @Throws(BeansException::class)
    fun init(beanMap: MutableMap<String?, MessageService<*>?>?) {
        messageServiceMap = beanMap
    }

    @GroupMessageHandler
    @Async
    fun handle(bot: Bot, groupEvent: GroupMessageEvent) {
        val senderID = groupEvent.sender?.userId ?: groupEvent.userId ?: return
        if (senderID == bot.selfId || bots.robots.containsKey(senderID)) return
        val groupID = groupEvent.groupId ?: return
        val event = OneBotGroupMessageEvent(bot, groupEvent)
        if (senderID == 365246692L) ContextUtil.setContext("isTest", true)
        try {
            groupEvent.time?.takeIf { it > 0 }?.let {
                val time = if (it < 10_000_000_000L) it else it / 1000L
                if (System.currentTimeMillis() / 1000L - time > 30) return
            }

            val rawMessage = groupEvent.rawMessage?.takeIf { it.isNotEmpty() } ?: groupEvent.message ?: return
            val key = "group:$groupID|sender:$senderID|${rawMessage.hashCode()}"
            idempotentService.executeIdempotent(key, bot.selfId, 30) {
                val report: ((Throwable) -> Unit)? = if (ContextUtil.isTestUser) {
                    { e -> replyTestException(event, e) }
                } else null
                if (messageCacheProvider.putMessage(groupEvent, report)) {
                    val payload = "$instanceID:$groupID:$senderID:${groupEvent.messageId}"
                    runCatching { notifications.publish(REPLY, payload) }.onFailure {
                        log.warn("发送群消息回复通知失败", it)
                        report?.invoke(it)
                    }
                }

                RestrictImplement.onMessage(event, ::errorHandle)
            }
        } catch (e: Exception) {
            if (!ContextUtil.isTestUser) throw e
            errorHandle(event, e)
        } finally {
            ContextUtil.remove()
        }
    }

    fun errorHandle(event: MessageEvent, e: Throwable) {
        if (ContextUtil.isTestUser) {
            if (e !is BotException) log.warn("测试消息处理异常", e)
            replyTestException(event, e)
            return
        }
        when (e) {
            is BotException -> handleBotException(event, e)
            is SocketTimeoutException,
            is ConnectException,
            is TimeoutException,
            is TimeoutCancellationException,
            is UnknownHttpStatusCodeException
                -> handleNetworkException(event, e)
            is LogException -> log.info(e.message)
            is ExecutionException -> event.replyAsync(MessageChain(e.cause ?: e))
            is PatternSyntaxException -> log.error("正则异常", e)
            is IllegalArgumentException -> log.error("参数异常", e)
            is DecodingException -> log.error("JSON 解码异常", e)
            else -> handleOtherException(event, e)
        }
    }

    private fun replyTestException(event: MessageEvent, e: Throwable) {
        val seen = Collections.newSetFromMap(IdentityHashMap<Throwable, Boolean>())
        var root = e
        while (seen.add(root)) root = root.cause ?: (root as? LogException)?.throwable ?: break

        val text = if (root === e) e.description() else "${e.description()}\n根因: ${root.description()}"
        val image = (e as? BotException)?.image ?: (root as? BotException)?.image
        event.replyAndRecallAsync(if (image == null) text else MessageChain(text, image), RECALL_TIME)
    }

    private fun Throwable.description(): String {
        val type = javaClass.simpleName.ifEmpty { javaClass.name }
        val detail = message?.trim()?.take(500) ?: return type
        if (detail.isEmpty()) return type
        if (SENSITIVE.containsMatchIn(detail)) return "$type: [已隐藏敏感信息]"
        return "$type: $detail"
    }

    private fun handleBotException(event: MessageEvent, e: BotException) {
        if (e.hasImage()) {
            event.replyAsync(e.image!!)
        } else {
            event.replyAndRecallAsync(e.message ?: return, RECALL_TIME)
        }
    }

    private fun handleNetworkException(event: MessageEvent, e: Exception) {
        log.info("连接超时：", e)
        event.replyAndRecallAsync("请求超时。", RECALL_TIME)
    }

    private fun handleOtherException(event: MessageEvent, e: Throwable) {
        if (event.isSuperAdmin()) {
            event.replyAndRecallAsync(e, RECALL_TIME)
        }
        log.error("捕捉其他异常：", e)
    }

    companion object {
        private const val REPLY = "nowbot_reply"
        private val SENSITIVE = Regex(
            """(?i)\bbearer\s+|\b(?:authorization|cookie|password|(?:access[_-]?|refresh[_-]?)?token|client[_-]?secret|api[_-]?key)["']?\s*[:=]"""
        )
        val RECALL_TIME: Duration = 100.seconds
        private var messageServiceMap: MutableMap<String?, MessageService<*>?>? = null
    }
}
