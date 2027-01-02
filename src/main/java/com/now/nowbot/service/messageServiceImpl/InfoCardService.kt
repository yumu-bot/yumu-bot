package com.now.nowbot.service.messageServiceImpl

import com.now.nowbot.entity.ServiceCallStatistic
import com.now.nowbot.model.osu.OsuUser
import com.now.nowbot.qq.event.MessageEvent
import com.now.nowbot.qq.message.MessageChain
import com.now.nowbot.qq.tencent.TencentMessageService
import com.now.nowbot.service.ImageService
import com.now.nowbot.service.MessageService
import com.now.nowbot.service.MessageService.DataValue
import com.now.nowbot.throwable.botRuntimeException.IllegalStateException
import com.now.nowbot.util.Instruction
import com.now.nowbot.util.InstructionUtil
import com.now.nowbot.util.OfficialInstruction
import org.slf4j.Logger
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service

@Service("INFO_CARD")
class InfoCardService(
    val imageService: ImageService,
) : MessageService<OsuUser>, TencentMessageService<OsuUser> {

    override fun isHandle(event: MessageEvent, messageText: String): Boolean {
        return Instruction.INFO_CARD.matcher(messageText).find()
    }

    override fun beforeHandle(event: MessageEvent, messageText: String, data: DataValue<OsuUser>): Boolean {
        val matcher = Instruction.INFO_CARD.matcher(messageText)
        if (!matcher.find()) return false

        val mode = InstructionUtil.getMode(matcher)
        val user = InstructionUtil.getUserWithoutRange(event, matcher, mode)

        data.value = user
        return true
    }

    override fun handleMessage(event: MessageEvent, param: OsuUser): ServiceCallStatistic? {
        val image: ByteArray

        try {
            image = imageService.getPanelGamma(param)
        } catch (e: Exception) {
            log.error("迷你信息面板：渲染失败", e)
            throw IllegalStateException.Render("迷你信息")
        }

        try {
            event.replyAsync(image)
        } catch (e: Exception) {
            log.error("迷你信息面板：发送失败", e)
            throw IllegalStateException.Send("迷你信息")
        }

        return ServiceCallStatistic.build(event, userID = param.userID, mode = param.mode)
    }

    override fun accept(event: MessageEvent, messageText: String): OsuUser? {
        val matcher = OfficialInstruction.INFO_CARD.matcher(messageText)
        return if (matcher.find()) {
            val mode = InstructionUtil.getMode(matcher)
            InstructionUtil.getUserWithoutRange(event, matcher, mode)
        } else {
            null
        }
    }

    override fun reply(event: MessageEvent, param: OsuUser): MessageChain? = MessageChain(imageService.getPanelGamma(param))

    companion object {
        private val log: Logger = LoggerFactory.getLogger(InfoCardService::class.java)
    }
}
