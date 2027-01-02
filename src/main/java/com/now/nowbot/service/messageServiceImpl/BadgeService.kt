package com.now.nowbot.service.messageServiceImpl

import com.now.nowbot.entity.ServiceCallStatistic
import com.now.nowbot.model.enums.OsuMode
import com.now.nowbot.model.osu.OsuUser
import com.now.nowbot.qq.event.MessageEvent
import com.now.nowbot.qq.message.MessageChain
import com.now.nowbot.qq.tencent.TencentMessageService
import com.now.nowbot.service.ImageService
import com.now.nowbot.service.MessageService

import com.now.nowbot.throwable.botRuntimeException.IllegalStateException
import com.now.nowbot.throwable.botRuntimeException.NoSuchElementException
import com.now.nowbot.util.InstructionObject
import com.now.nowbot.util.Instruction
import com.now.nowbot.util.InstructionUtil
import com.now.nowbot.util.OfficialInstruction
import com.now.nowbot.util.command.FLAG_NAME
import org.springframework.stereotype.Service
import java.util.concurrent.atomic.AtomicBoolean

@Service("BADGE") class BadgeService(
    private val imageService: ImageService,
) : MessageService<OsuUser>, TencentMessageService<OsuUser> {
    override fun isHandle(event: MessageEvent, messageText: String): Boolean {
        return Instruction.BADGE.matcher(messageText).find()
    }

    override fun beforeHandle(event: MessageEvent, messageText: String, data: MessageService.DataValue<OsuUser>): Boolean {
        val m = Instruction.BADGE.matcher(messageText)
        if (!m.find()) {
            return false
        }

        // 过滤猫猫指令
        when (m.group(FLAG_NAME)?.trim()?.lowercase()) {
            "set", "info", "list", "redeem" -> return false
            else -> {}
        }

        val isMyself = AtomicBoolean(false)

        val user = InstructionUtil.getUserWithoutRange(event, m, InstructionObject(OsuMode.DEFAULT), isMyself = isMyself)

        if (user.badges.isEmpty()) {
            if (isMyself.get()) {
                throw NoSuchElementException.PlayerBadge()
            } else {
                throw NoSuchElementException.PlayerBadge(user.username)
            }
        }

        data.value = user
        return true
    }

    override fun handleMessage(event: MessageEvent, param: OsuUser): ServiceCallStatistic? {
        val image = getImage(param)

        try {
            event.replyAsync(image)
        } catch (_: Exception) {
            throw IllegalStateException.Send("奖牌信息")
        }

        return ServiceCallStatistic.build(event, userID = param.userID, mode = param.mode)
    }

    override fun accept(event: MessageEvent, messageText: String): OsuUser? {
        val m = OfficialInstruction.BADGE.matcher(messageText)
        if (!m.find()) {
            return null
        }

        val isMyself = AtomicBoolean(false)

        val user = InstructionUtil.getUserWithoutRange(event, m, InstructionObject(OsuMode.DEFAULT), isMyself = isMyself)

        if (user.badges.isEmpty()) {
            if (isMyself.get()) {
                throw NoSuchElementException.PlayerBadge()
            } else {
                throw NoSuchElementException.PlayerBadge(user.username)
            }
        }

        return user
    }

    override fun reply(event: MessageEvent, param: OsuUser): MessageChain? {
        return MessageChain(getImage(param))
    }

    private fun getImage(user: OsuUser): ByteArray {
        return imageService.getPanel(mapOf("user" to user), "A10")
    }
}