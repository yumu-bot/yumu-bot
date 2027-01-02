package com.now.nowbot.service.messageServiceImpl

import com.now.nowbot.dao.BindDao
import com.now.nowbot.dao.GroupDao
import com.now.nowbot.entity.ServiceCallStatistic
import com.now.nowbot.model.enums.OsuMode.Companion.orElse
import com.now.nowbot.qq.event.MessageEvent
import com.now.nowbot.service.ImageService
import com.now.nowbot.service.MessageService
import com.now.nowbot.service.messageServiceImpl.BPAnalysisService.BAParam
import com.now.nowbot.service.osuApiService.OsuBeatmapApiService
import com.now.nowbot.service.osuApiService.OsuCalculateApiService
import com.now.nowbot.service.osuApiService.OsuScoreApiService
import com.now.nowbot.service.osuApiService.OsuUserApiService
import com.now.nowbot.throwable.botRuntimeException.IllegalStateException
import com.now.nowbot.util.AsyncMethodExecutor
import com.now.nowbot.util.BeatmapUtil
import com.now.nowbot.util.Instruction
import com.now.nowbot.util.InstructionUtil
import com.now.nowbot.util.UserIDUtil
import org.slf4j.Logger
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import java.util.concurrent.atomic.AtomicBoolean
import java.util.regex.Matcher

@Service("BP_ANALYSIS_LEGACY")
class BPAnalysisLegacyService(
    private val scoreApiService: OsuScoreApiService,
    private val userApiService: OsuUserApiService,
    private val imageService: ImageService,
    private val calculateApiService: OsuCalculateApiService,
    private val bindDao: BindDao,
    private val groupDao: GroupDao,
    private val beatmapApiService: OsuBeatmapApiService
) : MessageService<BAParam> {

    override fun isHandle(event: MessageEvent, messageText: String): Boolean {
        return Instruction.BP_ANALYSIS_LEGACY.matcher(messageText).find()
    }

    override fun beforeHandle(event: MessageEvent, messageText: String, data: MessageService.DataValue<BAParam>): Boolean {
        val matcher = Instruction.BP_ANALYSIS_LEGACY.matcher(messageText)

        if (!matcher.find()) {
            return false
        }

        data.value = getParam(event, matcher)

        return true
    }


    private fun getParam(event: MessageEvent, matcher: Matcher): BAParam {
        val isMyself = AtomicBoolean(false)
        val mode = InstructionUtil.getMode(matcher)
        val id = UserIDUtil.getUserIDWithoutRange(event, matcher, mode, isMyself)

        // 1. 使用 if 表达式并结合解构声明，集中处理数据的获取逻辑
        val (user, bests) = if (id != null) {
            val m = mode.data
                .orElse(groupDao.getGroupMode(event))
                .orElse(bindDao.getBindModeFromID(id))

            if (m.isNotDefault) {
                AsyncMethodExecutor.awaitPair(
                    { userApiService.getOsuUser(id, m) },
                    { scoreApiService.getBestScores(id, m) }
                )
            } else {
                val fetchedUser = userApiService.getOsuUser(id)
                val fetchedBests = scoreApiService.getBestScores(id, fetchedUser.mode)
                fetchedUser to fetchedBests
            }
        } else {
            val fetchedUser = InstructionUtil.getUserWithoutRange(event, matcher, mode, isMyself)
            val fetchedBests = scoreApiService.getBestScores(fetchedUser.userID, fetchedUser.mode)
            fetchedUser to fetchedBests
        }

        // extend 会整体替换 score.beatmap 并从原对象抄 cs/ar/od/hp/bpm/starRating，必须最先执行且串行
        beatmapApiService.applyBeatmapExtend(bests)
        calculateApiService.applyStarToScores(bests)
        BeatmapUtil.applyBeatmapChanges(bests)

        return BAParam(user, bests, isMyself.get(), emptyList(), 1)
    }

    override fun handleMessage(event: MessageEvent, param: BAParam): ServiceCallStatistic? {
        val image = imageService.getPanel(param.toMap(), "J")

        try {
            event.replyAsync(image)
        } catch (e: Exception) {
            log.error("最好成绩分析：发送失败", e)
            throw IllegalStateException.Send("最好成绩分析")
        }

        return ServiceCallStatistic.build(event, userID = param.user.userID, mode = param.user.mode)
    }

    companion object {
        private val log: Logger = LoggerFactory.getLogger(BPAnalysisLegacyService::class.java)
    }
}