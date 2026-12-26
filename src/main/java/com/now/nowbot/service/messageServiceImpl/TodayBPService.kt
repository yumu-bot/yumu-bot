package com.now.nowbot.service.messageServiceImpl

import com.now.nowbot.dao.OsuUserInfoDao
import com.now.nowbot.entity.ServiceCallStatistic
import com.now.nowbot.model.enums.OsuMode
import com.now.nowbot.model.filter.ScoreFilter
import com.now.nowbot.model.osu.Covers.Companion.CoverType
import com.now.nowbot.model.osu.LazerScore
import com.now.nowbot.model.osu.OsuUser
import com.now.nowbot.qq.event.MessageEvent
import com.now.nowbot.qq.message.MessageChain
import com.now.nowbot.qq.tencent.TencentMessageService
import com.now.nowbot.service.ImageService
import com.now.nowbot.service.MessageService
import com.now.nowbot.service.MessageService.DataValue
import com.now.nowbot.service.NewbieRestrictService
import com.now.nowbot.service.messageServiceImpl.TodayBPService.TodayBPParam
import com.now.nowbot.service.messageServiceImpl.UUPRService.Companion.getUUScore
import com.now.nowbot.service.messageServiceImpl.UUPRService.Companion.getUUScores
import com.now.nowbot.service.osuApiService.OsuBeatmapApiService
import com.now.nowbot.service.osuApiService.OsuCalculateApiService
import com.now.nowbot.service.osuApiService.OsuScoreApiService
import com.now.nowbot.service.osuApiService.OsuUserApiService
import com.now.nowbot.throwable.botRuntimeException.IllegalArgumentException
import com.now.nowbot.throwable.botRuntimeException.IllegalStateException
import com.now.nowbot.throwable.botRuntimeException.NetworkException
import com.now.nowbot.throwable.botRuntimeException.NoSuchElementException
import com.now.nowbot.util.*
import com.now.nowbot.util.StringUtil.asConditions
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

@Service("TODAY_BP")
class TodayBPService(
    private val imageService: ImageService,
    private val scoreApiService: OsuScoreApiService,
    private val beatmapApiService: OsuBeatmapApiService,
    private val userApiService: OsuUserApiService,
    private val calculateApiService: OsuCalculateApiService,
    private val infoDao: OsuUserInfoDao,

    private val restrict: NewbieRestrictService,
) : MessageService<TodayBPParam>, TencentMessageService<TodayBPParam> {

    data class TodayBPParam(
        val user: OsuUser,
        val historyUser: OsuUser? = null,
        val mode: OsuMode,
        val scores: Map<Int, LazerScore>,
        val filteredCount: Int = 0,
        val isToday: Boolean = true,
        val isCompact: Boolean = false,
        val newbieFilteredCount: Int = 0,
    )

    @Throws(Throwable::class)
    override fun isHandle(event: MessageEvent, messageText: String, data: DataValue<TodayBPParam>): Boolean {
        val matcher = Instruction.TODAY_BP.matcher(messageText)

        if (!matcher.find()) {
            return false
        }

        val param = getParam(matcher, event, isCompact = false)

        restrict.checkAsync(event, param.scores)

        data.value = param
        return true
    }

    @Throws(Throwable::class)
    override fun handleMessage(event: MessageEvent, param: TodayBPParam): ServiceCallStatistic? {
        // param.asyncImage()
        val message = param.getMessageChain()

        try {
            event.replyAsync(message)
        } catch (e: Exception) {
            log.error("今日最好成绩：发送失败", e)
            throw IllegalStateException.Send("今日最好成绩")
        }

        val scores = param.scores.toList()

        return ServiceCallStatistic.builds(
            event,
            beatmapIDs = scores.map { it.second.beatmapID }.distinct(),
            userIDs = listOf(param.user.userID),
            modes = listOf(param.mode)
        )
    }

    override fun accept(event: MessageEvent, messageText: String): TodayBPParam? {
        val matcher = OfficialInstruction.TODAY_BP.matcher(messageText)
        return if (matcher.find()) {
            getParam(matcher, event, isCompact = true)
        } else {
            null
        }
    }

    override fun reply(event: MessageEvent, param: TodayBPParam): MessageChain? {
        // param.asyncImage()
        return param.getMessageChain()
    }

    private fun getParam(matcher: Matcher, event: MessageEvent, isCompact: Boolean): TodayBPParam {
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

        val id = UserIDUtil.getUserIDWithRange(event, matcher, mode, isMyself, maximum = 999)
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
                { userApiService.getOsuUser(id.data!!, mode.data!!) },
                { scoreApiService.getBestScores(id.data!!, mode.data!!) }
            )

            user = async.first
            bests = async.second.toList()
        } else {
            val range = InstructionUtil.getUserWithRange(event, matcher, mode, isMyself)
            range.setZeroDay()

            user = range.data ?: throw NoSuchElementException.Player()

            dayStart = ranges?.mapNotNull { it.toIntOrNull() }?.minByOrNull { it }?.coerceIn(1, 999)?.minus(1)
                ?: range.getDayStart()
            dayEnd = ranges?.mapNotNull { it.toIntOrNull() }?.maxByOrNull { it }?.coerceIn(1, 999) ?: range.getDayEnd()

            bests = scoreApiService.getBestScores(user.userID, mode.data)
        }

        val isToday = (dayStart == 0 && dayEnd == 1)

        val laterDay = OffsetDateTime.now().minusDays(dayStart.toLong())
        val earlierDay = OffsetDateTime.now().minusDays(dayEnd.toLong())

        val dataMap = bests.mapIndexed { i, it ->
            return@mapIndexed if (it.endedTime.withOffsetSameInstant(ZoneOffset.ofHours(8)).isBefore(laterDay)
                && it.endedTime.withOffsetSameInstant(ZoneOffset.ofHours(8)).isAfter(earlierDay)
            ) {
                i + 1 to it
            } else {
                null
            }
        }.filterNotNull().toMap()

        if (dataMap.isEmpty()) {
            if (!user.isActive) {
                throw NoSuchElementException.PlayerInactive(user.username)
            } else if (isToday) {
                throw NoSuchElementException.TodayBestScore(user.username, user.mode)
            } else {
                throw NoSuchElementException.PeriodBestScore(user.username, user.mode)
            }
        }

        beatmapApiService.applyBeatmapExtend(dataMap)
        calculateApiService.applyStarToScores(dataMap)
        BeatmapUtil.applyBeatmapChanges(dataMap)
        beatmapApiService.applyAlias(dataMap)

        val filteredScores = ScoreFilter.filterScores(dataMap, conditions)

        if (filteredScores.isEmpty()) {
            throw NoSuchElementException.TodayBestScoreFiltered(user.username)
        }

        val newbieFiltered = restrict.filterForNewbieGroup(event, filteredScores)

        if (newbieFiltered.scores.isEmpty()) {
            throw NoSuchElementException.TodayBestScoreFilteredNewbie(user.username, newbieFiltered.filteredCount)
        }

        val historyUser = infoDao.getHistoryUser(user)

        return TodayBPParam(
            user, historyUser, mode.data!!, newbieFiltered.scores,
            dataMap.size - filteredScores.size, isToday, isCompact, newbieFiltered.filteredCount
        )
    }

//    fun TodayBPParam.asyncImage() {
//        scoreApiService.asyncDownloadBackgroundFromScores(scores.values, listOf(CoverType.COVER, CoverType.LIST))
//    }

    fun TodayBPParam.getMessageChain(): MessageChain {
        val message = try {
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

                val body = ScorePRService.getE5ParamForFilteredScore(user, historyUser, score, "T", beatmapApiService, calculateApiService)

                MessageChain(imageService.getPanel(body, "E5"))
            }
        } catch (e: NetworkException) {
            log.info("今日最好成绩：渲染失败，回退到文字成绩（{}）", e.code)
            getUUMessageChain()
        } catch (e: Exception) {
            log.error(e.message)
            getUUMessageChain()
        }
        return restrict.appendNewbieFilteredTip(message, newbieFilteredCount)
    }
    private fun TodayBPParam.getUUMessageChain(): MessageChain {
        return if (scores.size > 1) {
            val entries = scores.entries.take(5)
            val ss = entries.map { it.value }
            val list = entries.map { it.key to it.value }

            AsyncMethodExecutor.awaitPair (
                { beatmapApiService.applyBeatmapExtend(ss) },
                { calculateApiService.applyPPToScores(ss) },
            )

            val covers = scoreApiService.getCovers(ss, CoverType.COVER)

            getUUScores(user, list, covers)
        } else {
            val (ranking, score) = scores.entries.single()
            score.ranking = ranking

            val cover = scoreApiService.getCover(score, CoverType.COVER)

            AsyncMethodExecutor.awaitPair (
                { beatmapApiService.applyBeatmapExtend(score) },
                { calculateApiService.applyPPToScore(score) },
            )

            getUUScore(user, score, cover)
        }
    }

    companion object {
        private val log: Logger = LoggerFactory.getLogger(TodayBPService::class.java)

    }
}
