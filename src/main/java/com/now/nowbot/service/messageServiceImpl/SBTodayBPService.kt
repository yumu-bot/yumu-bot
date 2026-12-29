package com.now.nowbot.service.messageServiceImpl

import com.now.nowbot.entity.ServiceCallStatistic
import com.now.nowbot.model.osu.Covers.Companion.CoverType
import com.now.nowbot.model.enums.OsuMode.Companion.orElse
import com.now.nowbot.model.filter.ScoreFilter
import com.now.nowbot.model.osu.LazerScore
import com.now.nowbot.model.osu.OsuUser
import com.now.nowbot.qq.event.MessageEvent
import com.now.nowbot.qq.message.MessageChain
import com.now.nowbot.service.ImageService
import com.now.nowbot.service.MessageService
import com.now.nowbot.service.NewbieRestrictService
import com.now.nowbot.service.messageServiceImpl.TodayBPService.TodayBPParam
import com.now.nowbot.service.messageServiceImpl.UUPRService.Companion.getUUScore
import com.now.nowbot.service.messageServiceImpl.UUPRService.Companion.getUUScores
import com.now.nowbot.service.osuApiService.OsuBeatmapApiService
import com.now.nowbot.service.osuApiService.OsuCalculateApiService
import com.now.nowbot.service.osuApiService.OsuScoreApiService
import com.now.nowbot.service.sbApiService.SBScoreApiService
import com.now.nowbot.service.sbApiService.SBUserApiService
import com.now.nowbot.throwable.botRuntimeException.IllegalArgumentException
import com.now.nowbot.throwable.botRuntimeException.IllegalStateException
import com.now.nowbot.throwable.botRuntimeException.NetworkException
import com.now.nowbot.throwable.botRuntimeException.NoSuchElementException
import com.now.nowbot.util.AsyncMethodExecutor
import com.now.nowbot.util.BeatmapUtil
import com.now.nowbot.util.Instruction
import com.now.nowbot.util.InstructionUtil
import com.now.nowbot.util.StringUtil.asConditions
import com.now.nowbot.util.UserIDUtil
import com.now.nowbot.util.command.FLAG_ANY
import com.now.nowbot.util.command.FLAG_RANGE
import com.now.nowbot.util.command.REGEX_HYPHEN
import org.slf4j.Logger
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.concurrent.atomic.AtomicBoolean
import java.util.regex.Matcher
import kotlin.collections.isNotEmpty
import kotlin.collections.orEmpty

@Service("SB_TODAY_BP")
class SBTodayBPService(
    private val userApiService: SBUserApiService,
    private val scoreApiService: SBScoreApiService,

    private val osuBeatmapApiService: OsuBeatmapApiService,
    private val osuCalculateApiService: OsuCalculateApiService,
    private val osuScoreApiService: OsuScoreApiService,
    private val imageService: ImageService,
    private val restrict: NewbieRestrictService,

    ) : MessageService<TodayBPParam> {
    override fun isHandle(
        event: MessageEvent,
        messageText: String,
        data: MessageService.DataValue<TodayBPParam>
    ): Boolean {
        val matcher = Instruction.SB_TODAY_BP.matcher(messageText)

        if (!matcher.find()) {
            return false
        }

        val param = getParam(matcher, event)

        restrict.checkAsync(event, param.scores)

        data.value = param
        return true
    }

    override fun handleMessage(event: MessageEvent, param: TodayBPParam): ServiceCallStatistic? {
        // param.asyncImage()
        val image = param.getMessageChain()
        try {
            event.replyAsync(image)
        } catch (e: Exception) {
            log.error("偏偏要上班今日最好成绩：发送失败", e)
            throw IllegalStateException.Send("偏偏要上班今日最好成绩")
        }

        val scores = param.scores.toList()

        return ServiceCallStatistic.builds(
            event,
            beatmapIDs = scores.map { it.second.beatmapID }.distinct(),
            userIDs = listOf(param.user.userID),
            modes = listOf(param.mode)
        )
    }
    private fun getParam(matcher: Matcher, event: MessageEvent): TodayBPParam {
        val any: String = matcher.group(FLAG_ANY) ?: ""
        val mode = InstructionUtil.getMode(matcher)
        val isMyself = AtomicBoolean()

        val conditions = any.asConditions(ScoreFilter.regexes)

        // 如果不加井号，则有时候范围会被匹配到这里来
        val rangeInConditions = conditions.lastOrNull().orEmpty()
        val hasRangeInConditions = rangeInConditions.isNotEmpty()
        val hasCondition = conditions.dropLast(1).any { it.isNotEmpty() }

        if (hasRangeInConditions.not() && hasCondition.not() && any.isNotBlank()) {
            throw IllegalArgumentException.WrongException.Cabbage()
        }

        val ranges = if (hasRangeInConditions) {
            rangeInConditions
        } else {
            matcher.group(FLAG_RANGE)?.split(REGEX_HYPHEN)
        }

        val id = UserIDUtil.getSBUserIDWithRange(event, matcher, mode, isMyself, 999)
        id.setZeroDay()

        val user: OsuUser
        val bests: List<LazerScore>
        val dayStart: Int
        val dayEnd: Int

        if (id.data != null) {
            dayStart = ranges?.mapNotNull { it.toIntOrNull() }?.minByOrNull { it }?.coerceIn(1, 999)?.minus(1)
                ?: id.getDayStart()
            dayEnd = ranges?.mapNotNull { it.toIntOrNull() }?.maxByOrNull { it }?.coerceIn(1, 999) ?: id.getDayEnd()

            val async = AsyncMethodExecutor.awaitPair(
                { userApiService.getUser(id.data!!) },
                { scoreApiService.getBestScore(
                    id = id.data!!,
                    mode = mode.data.orElse()
                ) }
            )

            user = async.first?.toOsuUser(mode.data!!) ?: throw NoSuchElementException.Player(id.data!!.toString())
            bests = async.second.map { it.toLazerScore() }
        } else {
            val range = InstructionUtil.getSBUserWithRange(event, matcher, mode, isMyself)
            range.setZeroDay()

            user = range.data?.toOsuUser(mode.data)
                ?: throw NoSuchElementException.Player()

            dayStart = ranges?.mapNotNull { it.toIntOrNull() }?.minByOrNull { it }?.coerceIn(1, 999)?.minus(1)
                ?: range.getDayStart()
            dayEnd = ranges?.mapNotNull { it.toIntOrNull() }?.maxByOrNull { it }?.coerceIn(1, 999) ?: range.getDayEnd()

            bests = scoreApiService.getBestScore(
                id = user.userID,
                mode = mode.data
            ).map { it.toLazerScore() }
        }

        val isToday = (dayStart == 0 && dayEnd == 1)

        val laterDay = OffsetDateTime.now().minusDays(dayStart.toLong())
        val earlierDay = OffsetDateTime.now().minusDays(dayEnd.toLong())

        val dataMap = bests.mapIndexed { i, it ->
            return@mapIndexed if (it.endedTime.withOffsetSameInstant(ZoneOffset.ofHours(8)).isBefore(laterDay)
                && it.endedTime.withOffsetSameInstant(ZoneOffset.ofHours(8)).isAfter(earlierDay)) {
                i + 1 to it
            } else {
                null
            }
        }.filterNotNull().toMap()

        if (dataMap.isEmpty()) {
            if (isToday) {
                throw NoSuchElementException.TodayBestScore(user.username, user.mode)
            } else {
                throw NoSuchElementException.PeriodBestScore(user.username, user.mode)
            }
        }

        // extend 会整体替换 score.beatmap 并从原对象抄 cs/ar/od/hp/bpm/starRating，必须最先执行且串行
        osuBeatmapApiService.applyBeatmapExtend(dataMap)
        osuCalculateApiService.applyStarToScores(dataMap)
        BeatmapUtil.applyBeatmapChanges(dataMap)

        // 别名要在筛选之前挂到整批成绩上，筛选后的子集才不会漏别名
        osuBeatmapApiService.applyAlias(dataMap)

        val filteredScores = ScoreFilter.filterScores(dataMap, conditions)

        if (filteredScores.isEmpty()) {
            throw NoSuchElementException.TodayBestScoreFiltered(user.username)
        }

        return TodayBPParam(user, null, mode.data!!, filteredScores, dataMap.size - filteredScores.size, isToday)
    }

    /*
    fun TodayBPParam.asyncImage() {
        scoreApiService.asyncDownloadBackground(scores.values, listOf(CoverType.COVER, CoverType.LIST))
    }

     */

    fun TodayBPParam.getMessageChain(): MessageChain {
        return try {
            if (scores.size > 1) {

                val ranks = scores.keys
                val ss = scores.values

                val body = mapOf(
                    "user" to user,
                    "history_user" to historyUser,
                    "scores" to ss,
                    "rank" to ranks,
                    "filtered" to filteredCount,
                    "panel" to "T",
                    "compact" to ((isCompact && scores.size >= 10) || scores.size > 100)
                )

                MessageChain(imageService.getPanel(body, "A4"))
            } else {
                val (ranking, score) = scores.entries.single()

                score.ranking = ranking

                val body = ScorePRService.getE5ParamForFilteredScore(user, null, score, "T", osuBeatmapApiService, osuCalculateApiService)

                MessageChain(imageService.getPanel(body, "E5"))
            }
        } catch (e: NetworkException) {
            log.info("偏偏要上班今日最好成绩：渲染失败，回退到文字成绩（{}）", e.code)
            return getUUMessageChain()
        } catch (e: Exception) {
            log.error(e.message)
            return getUUMessageChain()
        }
    }

    private fun TodayBPParam.getUUMessageChain(): MessageChain {
        return if (scores.size > 1) {
            val entries = scores.entries.take(5)
            val ss = entries.map { it.value }
            val list = entries.map { it.key to it.value }

            AsyncMethodExecutor.awaitPair (
                { osuBeatmapApiService.applyBeatmapExtend(ss) },
                { osuCalculateApiService.applyPPToScores(ss) },
            )

            val covers = osuScoreApiService.getCovers(ss, CoverType.COVER)

            getUUScores(user, list, covers)
        } else {
            val (ranking, score) = scores.entries.single()
            score.ranking = ranking

            val cover = osuScoreApiService.getCover(score, CoverType.COVER)

            AsyncMethodExecutor.awaitPair (
                { osuBeatmapApiService.applyBeatmapExtend(score) },
                { osuCalculateApiService.applyPPToScore(score) },
            )

            getUUScore(user, score, cover)
        }
    }

    companion object {
        private val log: Logger = LoggerFactory.getLogger(SBTodayBPService::class.java)

    }
}
