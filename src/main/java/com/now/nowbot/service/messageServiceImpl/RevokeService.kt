package com.now.nowbot.service.messageServiceImpl

import com.mikuac.shiro.core.Bot
import com.mikuac.shiro.core.BotContainer
import com.now.nowbot.cache.QQMessageCacheProvider
import com.now.nowbot.entity.ServiceCallStatistic
import com.now.nowbot.qq.contact.Group
import com.now.nowbot.qq.enums.Role
import com.now.nowbot.qq.event.MessageEvent
import com.now.nowbot.qq.event.getResponseFromStringOrArray
import com.now.nowbot.restrict.RestrictUtils.isCommonUser
import com.now.nowbot.service.MessageService
import com.now.nowbot.service.RevokeDispatcher
import com.now.nowbot.throwable.botRuntimeException.PermissionException
import com.now.nowbot.throwable.botRuntimeException.UnsupportedOperationException
import com.now.nowbot.util.Instruction
import org.springframework.stereotype.Service
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

@Service("REVOKE")
class RevokeService(
    private val botContainer: BotContainer,
    private val qqMessageCacheProvider: QQMessageCacheProvider,
    private val dispatcher: RevokeDispatcher,
): MessageService<RevokeService.RevokeParam> {
    sealed interface RevokeParam {
        data class Local(val bot: Bot, val messageID: Long) : RevokeParam
        data class Shared(val group: Group, val request: RevokeDispatcher.Request) : RevokeParam
    }

    private fun revokeLatest(event: MessageEvent): RevokeParam {
        val groupID = event.subject.contactID
        val latestMessage = qqMessageCacheProvider.getLatestBotMessage(groupID)
            ?: throw UnsupportedOperationException.BotOperation.LatestMessageUnavailable()
        val targetBotID = latestMessage.sender?.userId
            ?: throw UnsupportedOperationException.BotOperation.SenderUnavailable()

        val messageID = latestMessage.messageId?.toLong() ?: throw UnsupportedOperationException.BotOperation.MessageIDUnavailable()

        val group = (event.subject as? Group)
            ?: throw UnsupportedOperationException.BotOperation.BotOffline()

        val request = RevokeDispatcher.Request(groupID, targetBotID, messageID, latestMessage.time ?: 0L)
        return RevokeParam.Shared(group, request)
    }

    private fun revokeReply(event: MessageEvent, replyID: Long): RevokeParam {
        val botID = event.bot?.botID
            ?: throw UnsupportedOperationException.BotOperation.BotOffline()

        val bot = botContainer.robots[botID]
            ?: throw UnsupportedOperationException.BotOperation.BotOffline()

        val sub = event.subject

        val botRole = if (sub is Group) {
            sub.getUser(bot.selfId).role ?: Role.MEMBER
        } else {
            Role.MEMBER
        }

        val response = bot.getResponseFromStringOrArray(replyID.toInt())

        val sender = response.sender ?: throw UnsupportedOperationException.BotOperation.SenderUnavailable()

        val senderID = sender.userId

        val now = System.currentTimeMillis().milliseconds

        val time = response.time?.seconds ?: now

        val group = sub as? Group

        // 被回复的消息是否由我们自己的某个机器人发出（即使它当前不在线，也可以用缓存识别）
        val isBotSender = botContainer.robots.containsKey(senderID)
                || (group != null && qqMessageCacheProvider.isBotSender(group.contactID, senderID))

        if (group != null && response.groupID != null && response.groupID != group.contactID) {
            throw UnsupportedOperationException.BotOperation.MessageUnavailable(replyID.toInt())
        }
        if (isBotSender && group != null) {
            val original = qqMessageCacheProvider.sentMessageID(group.contactID, senderID, replyID, time.inWholeSeconds)
                ?: if (botID == senderID) replyID else throw UnsupportedOperationException.BotOperation.MessageUnavailable(
                    replyID.toInt()
                )
            return RevokeParam.Shared(
                group,
                RevokeDispatcher.Request(group.contactID, senderID, original, time.inWholeSeconds)
            )
        }

        testRole(event, botID, senderID, botRole, Role.getRole(sender.role))

        // 如果不是成员，可以无视 2 分钟的限制
        if (now - time > 120.seconds && botRole == Role.MEMBER) {
            throw UnsupportedOperationException.BotOperation.Overtime()
        }

        return RevokeParam.Local(bot, replyID)
    }



    override fun isHandle(event: MessageEvent, messageText: String): Boolean {
        return Instruction.REVOKE.matcher(messageText).find()
    }

    override fun beforeHandle(
        event: MessageEvent,
        messageText: String,
        data: MessageService.DataValue<RevokeParam>
    ): Boolean {
        val m = Instruction.REVOKE.matcher(messageText)
        if (!m.find()) {
            return false
        }

        data.value = if (event.hasReply()) {
            revokeReply(event, event.replyMessage!!.id)
        } else {
            revokeLatest(event)
        }

        return true
    }

    private fun testRole(
        event: MessageEvent, executorID: Long, executedID: Long, executorRole: Role, executedRole: Role
    ) {
        val requestID = event.sender.contactID

        if (executorID != executedID) {
            // 只有管理员及以上才有权撤回他人消息
            if (event.isCommonUser() && requestID != executedID) {
                throw PermissionException.GroupException.BelowGroupOwner()
            }

            when (executorRole) {
                // 机器人是管理员：只能撤回普通成员的消息
                Role.ADMIN -> {
                    if (executedRole == Role.OWNER) {
                        throw PermissionException.GroupException.NotGroupOwner()
                    }

                    if (executedRole == Role.ADMIN) {
                        throw PermissionException.GroupException.BelowGroupOwner()
                    }
                }

                // 机器人是普通成员：无法撤回他人消息
                Role.MEMBER -> throw PermissionException.GroupException.BelowGroupAdministrator()

                // 机器人是群主：拥有最高权限，可以撤回任何人（除了自己，已在上方处理）
                else -> {}
            }
        }
    }

    override fun handleMessage(
        event: MessageEvent,
        param: RevokeParam
    ): ServiceCallStatistic? {

        when (param) {
            is RevokeParam.Local -> dispatcher.delete(param.bot, param.messageID)
            is RevokeParam.Shared -> dispatcher.revoke(param.request) {
                param.group.allUser.filter { it.role == Role.ADMIN || it.role == Role.OWNER }
                    .sortedBy { if (it.role == Role.OWNER) 0 else 1 }
                    .map { it.contactID }
            }
        }
        return ServiceCallStatistic.building(event)
    }
}
