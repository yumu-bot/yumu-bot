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
import com.now.nowbot.throwable.botRuntimeException.IllegalStateException
import com.now.nowbot.throwable.botRuntimeException.PermissionException
import com.now.nowbot.throwable.botRuntimeException.UnsupportedOperationException
import com.now.nowbot.util.Instruction
import org.slf4j.Logger
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

@Service("REVOKE")
class RevokeService(
    private val botContainer: BotContainer,
    private val qqMessageCacheProvider: QQMessageCacheProvider,
): MessageService<RevokeService.RevokeParam> {
    data class RevokeParam(
        val bot: Bot,
        val messageID: Long
    )

    private fun revokeLatest(event: MessageEvent): RevokeParam {
        val groupID = event.subject.contactID
        val messages = qqMessageCacheProvider.getBotMessagesByGroup(groupID)

        val latestMessage = messages.lastOrNull()
            ?: throw UnsupportedOperationException.BotOperation.LatestMessageUnavailable()
        val targetBotID = latestMessage.sender?.userId
            ?: throw UnsupportedOperationException.BotOperation.SenderUnavailable()

        val messageID = latestMessage.messageId?.toLong() ?: throw UnsupportedOperationException.BotOperation.MessageIDUnavailable()

        val group = (event.subject as? Group)
            ?: throw UnsupportedOperationException.BotOperation.BotOffline()

        val now = System.currentTimeMillis().milliseconds
        val time = (latestMessage.time ?: 0L).seconds

        // 发送这条消息的机器人还在线：优先让它自己撤回
        val targetBot = botContainer.robots[targetBotID]
        if (targetBot != null) {
            val targetRole = group.getUser(targetBotID).role ?: Role.MEMBER
            if (targetRole != Role.MEMBER || now - time <= 120.seconds) {
                return RevokeParam(targetBot, messageID)
            }
        }

        // 发送者离线，或它只是普通成员且已超过 2 分钟，需要群内其他在线的管理员/群主机器人
        return RevokeParam(findRoleBot(group), messageID)
    }

    /**
     * 找群内一个在线的、有权限撤回他人消息的机器人（优先群主，其次管理员）。
     */
    private fun findRoleBot(group: Group): Bot {
        val member = group.allUser
            .filter { it.contactID in botContainer.robots.keys && (it.role == Role.ADMIN || it.role == Role.OWNER) }
            .minByOrNull { if (it.role == Role.OWNER) 0 else 1 }
            ?: throw UnsupportedOperationException.BotOperation.NoRoledBot()

        return botContainer.robots[member.contactID]
            ?: throw UnsupportedOperationException.BotOperation.RoledBotOffline(member.contactID)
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

        if (isBotSender) {
            // 机器人消息由发送它的机器人自己撤回，不需要普通用户具备群管理权限
            val senderBot = botContainer.robots[senderID]
            if (senderBot != null) {
                val senderRole = group?.getUser(senderID)?.role ?: Role.MEMBER
                if (senderRole != Role.MEMBER || now - time <= 120.seconds) {
                    return RevokeParam(senderBot, replyID)
                }
            }

            // 发送者离线或超时，改由群内其他在线的管理员/群主机器人撤回
            return RevokeParam(findRoleBot(group ?: throw UnsupportedOperationException.BotOperation.BotOffline()), replyID)
        }

        testRole(event, botID, senderID, botRole, Role.getRole(sender.role))

        // 如果不是成员，可以无视 2 分钟的限制
        if (now - time > 120.seconds && botRole == Role.MEMBER) {
            throw UnsupportedOperationException.BotOperation.Overtime()
        }

        return RevokeParam(bot, replyID)
    }



    override fun isHandle(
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

        val operation = runCatching {
            param.bot.deleteMsg(param.messageID.toInt())
        }.getOrElse {
            throw IllegalStateException.Revoke(param.messageID.toString())
        }

        log.info("""
            机器人 ${param.bot.selfId} 撤回消息：ID ${param.messageID}。
            状态：${operation?.status}，${operation?.retCode}，${operation?.echo}
        """.trimIndent())

        return ServiceCallStatistic.building(event)
    }

    companion object {
        private val log: Logger = LoggerFactory.getLogger(RevokeService::class.java)
    }
}
