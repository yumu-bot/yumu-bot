package com.now.nowbot.service.messageServiceImpl

import com.now.nowbot.entity.ServiceCallStatistic
import com.now.nowbot.model.osu.LazerScore
import com.now.nowbot.qq.event.MessageEvent
import com.now.nowbot.qq.message.MessageChain
import com.now.nowbot.qq.tencent.TencentMessageService
import com.now.nowbot.service.ImageService
import com.now.nowbot.service.MessageService
import com.now.nowbot.service.MessageService.DataValue
import com.now.nowbot.service.NewbieRestrictService
import com.now.nowbot.service.messageServiceImpl.ScorePRCardService.PRCardParam
import com.now.nowbot.service.osuApiService.OsuBeatmapApiService
import com.now.nowbot.service.osuApiService.OsuCalculateApiService
import com.now.nowbot.service.osuApiService.OsuScoreApiService

import com.now.nowbot.throwable.botRuntimeException.IllegalStateException
import com.now.nowbot.throwable.botRuntimeException.NoSuchElementException
import com.now.nowbot.util.BeatmapUtil
import com.now.nowbot.util.Instruction
import com.now.nowbot.util.InstructionUtil
import com.now.nowbot.util.OfficialInstruction
import org.slf4j.Logger
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import java.util.concurrent.atomic.AtomicBoolean
import java.util.regex.Matcher

@Service("PR_CARD")
class ScorePRCardService(
    private val imageService: ImageService,
    private val scoreApiService: OsuScoreApiService,
    private val beatmapApiService: OsuBeatmapApiService,
    private val calculateApiService: OsuCalculateApiService,
    private val restrict: NewbieRestrictService

    ) : MessageService<PRCardParam>, TencentMessageService<PRCardParam> {

    data class PRCardParam(val score: LazerScore)


    override fun isHandle(event: MessageEvent, messageText: String): Boolean {
        return Instruction.PR_CARD.matcher(messageText).find()
    }

    override fun beforeHandle(event: MessageEvent, messageText: String, data: DataValue<PRCardParam>): Boolean {
        val matcher = Instruction.PR_CARD.matcher(messageText)
        if (!matcher.find()) return false
        val score: LazerScore?

        val mode = InstructionUtil.getMode(matcher)
        val range = InstructionUtil.getUserWithRange(event, matcher, mode, AtomicBoolean())
        range.setZeroToRange100()

        val offset = range.getOffset(0, false)
        val scores = if (matcher.group("recent").isNullOrBlank().not()) {
            scoreApiService.getPassedScore(range.data!!.userID, mode.data, offset, 1)
        } else if (matcher.group("pass").isNullOrBlank().not()) {
            scoreApiService.getRecentScore(range.data!!.userID, mode.data, offset, 1)
        } else {
            throw IllegalStateException.ClassCast("迷你")
        }

        if (range.data == null) throw NoSuchElementException.Player()

        score = if (scores.isNotEmpty()) {
            scores.first()
        } else {
            throw NoSuchElementException.RecentScore(range.data!!.username, mode.data!!)
        }

        restrict.checkAsync(event, score)

        data.value = PRCardParam(score)
        return true
    }


    @Throws(Throwable::class)
    override fun handleMessage(event: MessageEvent, param: PRCardParam): ServiceCallStatistic? {
        val score = param.score

        val message = getMessageChain(score)
        try {
            event.replyAsync(message)
        } catch (e: Exception) {
            log.error("迷你成绩面板：发送失败", e)
            throw IllegalStateException.Send("迷你")
        }

        return ServiceCallStatistic.build(
            event,
            beatmapID = param.score.beatmapID,
            userID = param.score.userID,
            mode = param.score.mode,
        )
    }

    override fun accept(event: MessageEvent, messageText: String): PRCardParam? {
        val m1 = OfficialInstruction.PR_CARD.matcher(messageText)
        val m2 = OfficialInstruction.RE_CARD.matcher(messageText)

        val matcher: Matcher
        val isRecent: Boolean

        if (m1.find()) {
            matcher = m1
            isRecent = false
        } else if (m2.find()) {
            matcher = m2
            isRecent = true
        } else {
            return null
        }

        val mode = InstructionUtil.getMode(matcher)
        val range = InstructionUtil.getUserWithRange(event, matcher, mode, AtomicBoolean())

        val offset = range.getOffset(0, false)

        val scores = if (isRecent) {
            scoreApiService.getRecentScore(range.data!!.userID, mode.data, offset, 1)
        } else {
            scoreApiService.getPassedScore(range.data!!.userID, mode.data, offset, 1)
        }

        if (scores.isEmpty()) {
            throw NoSuchElementException.RecentScore(range.data!!.username, mode.data!!)
        }

        return PRCardParam(scores.first())
    }

    override fun reply(event: MessageEvent, param: PRCardParam): MessageChain? {
        return getMessageChain(param.score)
    }

    private fun getMessageChain(score: LazerScore): MessageChain {
        try {
            beatmapApiService.applyBeatmapExtend(score)
        } catch (_: Exception) {
            throw IllegalStateException.Fetch("谱面")
        }

        // 顺序固定：extend 之后才是最终实例，星数 → PP → 模组，且只做一次
        calculateApiService.applyStarToScore(score)
        calculateApiService.applyPPToScore(score)
        BeatmapUtil.applyBeatmapChanges(score)
        beatmapApiService.applyAlias(score)

        val image = imageService.getPanelGamma(score)

        return MessageChain(image)
    }

    companion object {
        private val log: Logger = LoggerFactory.getLogger(ScorePRCardService::class.java)
    }
}