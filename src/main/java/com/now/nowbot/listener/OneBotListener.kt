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
import java.util.zip.CRC32C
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
        val time = groupEvent.time.let { if (it < 10_000_000_000L) it else it / 1000L }
        if (System.currentTimeMillis() / 1000L - time > 30) return

        val crc = CRC32C().apply { update(groupEvent.rawMessage.orEmpty().toByteArray(Charsets.UTF_8)) }
        val messageID = "onebot:${groupEvent.groupId}:${groupEvent.sender.userId}:$time:${crc.value}"

        idempotentService.executeIdempotent(messageID, bot.selfId, 30) {
            if (messageCacheProvider.putMessage(groupEvent)) {
                val payload = "$instanceID:${groupEvent.groupId}:${groupEvent.sender.userId}:${groupEvent.messageId}"
                runCatching { notifications.publish(REPLY, payload) }
                    .onFailure { log.warn("发送群消息回复通知失败", it) }
            }

            val event = OneBotGroupMessageEvent(bot, groupEvent)

            if (event.sender.contactID == 365246692L) {
                ContextUtil.setContext("isTest", java.lang.Boolean.TRUE)
            }

            try {
                RestrictImplement.onMessage(event) { messageEvent: MessageEvent, e: Throwable ->
                    this.errorHandle(messageEvent, e)
                }
            } finally {
                ContextUtil.remove()
            }
        }
    }

    fun errorHandle(event: MessageEvent, e: Throwable) {
        when (e) {
            is BotException -> handleBotException(event, e)
            is SocketTimeoutException,
            is ConnectException,
            is TimeoutException,
            is TimeoutCancellationException,
            is UnknownHttpStatusCodeException
                -> handleNetworkException(event, e)
            is LogException -> log.info(e.message)
            is ExecutionException -> event.replyAsync(MessageChain(e.cause!!.message!!))
            is IllegalArgumentException -> log.error("正则异常", e)
            is DecodingException -> log.error("JSON 解码异常", e)
            else -> handleOtherException(event, e)
        }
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
        val RECALL_TIME: Duration = 100.seconds
        private var messageServiceMap: MutableMap<String?, MessageService<*>?>? = null
    }
}
