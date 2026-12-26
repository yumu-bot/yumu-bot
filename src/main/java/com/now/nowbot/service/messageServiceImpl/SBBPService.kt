package com.now.nowbot.service.messageServiceImpl

import com.now.nowbot.dao.BindDao
import com.now.nowbot.entity.ServiceCallStatistic
import com.now.nowbot.model.osu.Covers.Companion.CoverType
import com.now.nowbot.model.enums.OsuMode
import com.now.nowbot.model.enums.OsuMode.Companion.toOsuMode
import com.now.nowbot.model.filter.ScoreFilter
import com.now.nowbot.model.osu.LazerScore
import com.now.nowbot.model.osu.OsuUser
import com.now.nowbot.model.ppysb.SBUser
import com.now.nowbot.qq.event.MessageEvent
import com.now.nowbot.qq.message.MessageChain
import com.now.nowbot.service.ImageService
import com.now.nowbot.service.MessageService
import com.now.nowbot.service.NewbieRestrictService
import com.now.nowbot.service.messageServiceImpl.BPService.BPParam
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
import com.now.nowbot.util.*
import com.now.nowbot.util.StringUtil.asConditions
import com.now.nowbot.util.command.FLAG_ANY
import com.now.nowbot.util.command.FLAG_RANGE
import com.now.nowbot.util.command.REGEX_HYPHEN
import org.slf4j.Logger
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import java.util.concurrent.atomic.AtomicBoolean
import java.util.regex.Matcher

@Service("SB_BP")
class SBBPService(
    private val userApiService: SBUserApiService,
    private val scoreApiService: SBScoreApiService,

    private val osuCalculateApiService: OsuCalculateApiService,
    private val osuBeatmapApiService: OsuBeatmapApiService,
    private val osuScoreApiService: OsuScoreApiService,
    private val imageService: ImageService,
    private val bindDao: BindDao,
    private val restrict: NewbieRestrictService
) : MessageService<BPParam> {
    override fun isHandle(event: MessageEvent, messageText: String, data: MessageService.DataValue<BPParam>): Boolean {
        val matcher = Instruction.SB_BP.matcher(messageText)
        if (!matcher.find()) return false

        val isMultiple = matcher.group("s").isNullOrBlank().not()
        val isShow = matcher.group("w").isNullOrBlank().not()

        val param = getParam(event, messageText, matcher, isMultiple, isShow) ?: return false

        restrict.checkAsync(event, param.scores)

        data.value = param
        return true
    }

    override fun handleMessage(event: MessageEvent, param: BPParam): ServiceCallStatistic? {
        // param.asyncImage()

        val message = param.getMessageChain()

        try {
            event.replyAsync(message)
        } catch (e: Exception) {
            log.error("偏偏要上班最好成绩：发送失败", e)
            throw IllegalStateException.Send("偏偏要上班最好成绩")
        }

        val scores = param.scores.toList()

        return ServiceCallStatistic.builds(
            event,
            beatmapIDs = scores.map { it.second.beatmapID }.distinct(),
            userIDs = listOf(param.user.userID),
            modes = listOf(param.user.mode),
        )
    }


    /**
     * 封装主获取方法
     * 请在 matcher.find() 后使用
     */
    private fun getParam(event: MessageEvent, messageText: String, matcher: Matcher, isMultiple: Boolean, isShow: Boolean): BPParam? {
        val any: String = matcher.group(FLAG_ANY) ?: ""

        // 避免指令冲突
        if (any.contains("&sb", ignoreCase = true)) return null

        val isRelax = if (any.isNotBlank()) {
            val rxMatcher = ScoreFilter.MOD.regex.toPattern().matcher(any)

            rxMatcher.find() && rxMatcher.group("n").contains("([Rr][Xx])|([Rr]elax)".toRegex())
        } else {
            false
        }

        val isMyself = AtomicBoolean(true) // 处理 range
        val mode = InstructionUtil.getMode(matcher)

        val id = UserIDUtil.getSBUserIDWithRange(event, matcher, mode, isMyself)

        id.setZeroToRange100()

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

        val user: OsuUser
        val scores: Map<Int, LazerScore>

        // 高效的获取方式
        if (id.data != null) {
            val id2 = if (id.start != null) {
                id
            } else {
                val start = ranges?.firstOrNull()?.toIntOrNull()
                val end = if (ranges?.size == 2) {
                    ranges.last().toIntOrNull()
                } else {
                    null
                }

                InstructionRange(id.data!!, start, end)
            }

            val rx = if (isRelax && mode.data!!.modeValue in 0..3) {
                (mode.data!!.modeValue + 4.toByte()).toOsuMode()
            } else {
                mode.data!!
            }

            val async = AsyncMethodExecutor.awaitPair(
                { userApiService.getUser(id2.data!!)?.toOsuUser(rx) },
                { id2.getBestsFromUserID(rx, isMultiple, hasCondition) }
            )

            user = async.first ?: throw NoSuchElementException.Player(id2.data!!.toString())
            scores = async.second
        } else {
            // 经典的获取方式

            val range = InstructionUtil.getSBUserAndRangeWithBackoff(event, matcher, mode, isMyself, messageText, "bp")
            range.setZeroToRange100()

            val range2 = if (range.start != null) {
                range
            } else {
                val start = ranges?.firstOrNull()?.toIntOrNull()
                val end = if (ranges?.size == 2) {
                    ranges.last().toIntOrNull()
                } else {
                    null
                }

                InstructionRange(range.data!!, start, end)
            }

            val rx = if (isRelax && mode.data!!.modeValue in 0..3) {
                (mode.data!!.modeValue + 4.toByte()).toOsuMode()
            } else {
                mode.data!!
            }

            user = range2.data!!.toOsuUser(rx)

            scores = range2.getBestsFromSBUser(rx, isMultiple, hasCondition)
        }

        runCatching {
            osuBeatmapApiService.applyBeatmapExtend(scores)
        }

        // 别名要在筛选之前挂到整批成绩上，筛选后的子集才不会漏别名
        osuBeatmapApiService.applyAlias(scores)

        val filteredScores = ScoreFilter.filterScores(scores, conditions)

        if (filteredScores.isEmpty()) {
            throw NoSuchElementException.BestScoreFiltered(user.username)
        }

        return BPParam(user, null, filteredScores, isShow)
    }

    private fun <T> InstructionRange<T>.getOffsetAndLimit(
        isMultiple: Boolean,
        isSearch: Boolean = false,
    ): Pair<Int, Int> {
        val offset: Int
        val limit: Int

        if (isSearch && this.start == null) {
            offset = 0
            limit = 100
        } else if (isMultiple) {
            offset = getOffset(0, true)
            limit = getLimit(20, true)
        } else {
            offset = getOffset(0, false)
            limit = getLimit(1, false)
        }

        return offset to limit
    }

    private fun InstructionRange<Long>.getBestsFromUserID(
        mode: OsuMode,
        isMultiple: Boolean,
        isSearch: Boolean = false,
    ): Map<Int, LazerScore> {
        val o = this.getOffsetAndLimit(isMultiple, isSearch)

        val offset: Int = o.first
        val limit: Int = o.second

        val scores = scoreApiService.getBestScore(
            id = this.data!!,
            mode = mode,
            offset = offset,
            limit = limit
        ).map { it.toLazerScore() }

        // 检查查到的数据是否为空
        if (scores.isEmpty()) {
            val name = bindDao.getSBUserName(this.data!!)

            if (offset > 0) {
                throw NoSuchElementException.BestScoreWithModeAndOffset(name, mode, offset)
            } else {
                throw NoSuchElementException.BestScoreWithMode(name, mode)
            }
        }

        osuCalculateApiService.applyStarToScores(scores)
        BeatmapUtil.applyBeatmapChanges(scores)

        return scores.mapIndexed { index, score -> (index + offset + 1) to score }.toMap()
    }

    private fun InstructionRange<SBUser>.getBestsFromSBUser(
        mode: OsuMode,
        isMultiple: Boolean,
        isSearch: Boolean = false,
    ): Map<Int, LazerScore> {
        val o = this.getOffsetAndLimit(isMultiple, isSearch)

        val offset: Int = o.first
        val limit: Int = o.second

        val scores = scoreApiService.getBestScore(
            id = data!!.userID,
            mode = mode,
            offset = offset,
            limit = limit
        ).map { it.toLazerScore() }

        // 检查查到的数据是否为空
        if (scores.isEmpty()) {
            val name = this.data!!.username

            if (offset > 0) {
                throw NoSuchElementException.BestScoreWithModeAndOffset(name, mode, offset)
            } else {
                throw NoSuchElementException.BestScoreWithMode(name, mode)
            }
        }

        osuCalculateApiService.applyStarToScores(scores)
        BeatmapUtil.applyBeatmapChanges(scores)

        return scores.mapIndexed { index, score -> (index + offset + 1) to score }.toMap()
    }

//    private fun BPParam.asyncImage() = run {
//        osuScoreApiService.asyncDownloadBackgroundFromScores(scores.values, listOf(CoverType.COVER, CoverType.LIST))
//    }

    private fun BPParam.getMessageChain(): MessageChain {
        return try {
            if (scores.size > 1) {
                val ranks = scores.keys
                val scores = scores.values

                // osuBeatmapApiService.applyBeatmapExtend(scores)

                val body = mapOf(
                    "user" to user,
                    "history_user" to historyUser,
                    "scores" to scores,
                    "rank" to ranks,
                    "panel" to "BS"
                )

                MessageChain(imageService.getPanel(body, "A4"))
            } else {
                val (ranking, score) = scores.entries.single()
                score.ranking = ranking

                val e5Param = ScorePRService.getE5ParamForFilteredScore(
                    user, null, score, "B", osuBeatmapApiService, osuCalculateApiService
                )

                MessageChain(imageService.getPanel(e5Param.toMap(), if (isShow) "E10" else "E5"))
            }
        } catch (e: NetworkException) {
            log.info("偏偏要上班：渲染失败，回退到文字成绩（{}）", e.code)
            return getUUMessageChain()
        } catch (e: Exception) {
            log.error("偏偏要上班：降级运行", e)
            return getUUMessageChain()
        }
    }


    private fun BPParam.getUUMessageChain(): MessageChain {
        return if (scores.size > 1) {
            val entries = scores.entries.take(5)
            val ss = entries.map { it.value }
            val list = entries.map { it.key to it.value }

            runCatching {
                osuBeatmapApiService.applyBeatmapExtend(ss)
            }

            val covers = osuScoreApiService.getCovers(ss, CoverType.COVER)

            getUUScores(user, list, covers)
        } else {
            val (ranking, score) = scores.entries.single()
            score.ranking = ranking

            val cover = osuScoreApiService.getCover(score, CoverType.COVER)

            runCatching {
                osuBeatmapApiService.applyBeatmapExtend(score)
            }

            getUUScore(user, score, cover)
        }
    }

    companion object {
        private val log: Logger = LoggerFactory.getLogger(SBBPService::class.java)

    }
}
