package com.now.nowbot.service.messageServiceImpl

import com.now.nowbot.dao.OsuUserInfoDao
import com.now.nowbot.entity.ServiceCallStatistic
import com.now.nowbot.model.filter.ScoreClassifier
import com.now.nowbot.model.filter.ScoreClassifier.Companion.classify
import com.now.nowbot.model.filter.hasCondition
import com.now.nowbot.model.osu.Covers.Companion.CoverType
import com.now.nowbot.model.osu.LazerMod.Companion.toAcronyms
import com.now.nowbot.model.osu.LazerScore
import com.now.nowbot.model.osu.OsuUser
import com.now.nowbot.qq.event.MessageEvent
import com.now.nowbot.qq.interactions.ButtonActionType
import com.now.nowbot.qq.interactions.ButtonStyle
import com.now.nowbot.qq.interactions.keyboardMessage
import com.now.nowbot.qq.message.MessageChain
import com.now.nowbot.qq.tencent.TencentMessageService
import com.now.nowbot.service.ImageService
import com.now.nowbot.service.MessageService
import com.now.nowbot.service.MessageService.DataValue
import com.now.nowbot.service.NewbieRestrictService
import com.now.nowbot.service.messageServiceImpl.ScorePRService.ScorePRParam
import com.now.nowbot.service.messageServiceImpl.UUPRService.Companion.getUUScore
import com.now.nowbot.service.messageServiceImpl.UUPRService.Companion.getUUScores
import com.now.nowbot.service.osuApiService.OsuBeatmapApiService
import com.now.nowbot.service.osuApiService.OsuCalculateApiService
import com.now.nowbot.service.osuApiService.OsuScoreApiService
import com.now.nowbot.service.osuApiService.OsuUserApiService
import com.now.nowbot.throwable.botRuntimeException.BindException
import com.now.nowbot.throwable.botRuntimeException.IllegalStateException
import com.now.nowbot.throwable.botRuntimeException.NetworkException
import com.now.nowbot.throwable.botRuntimeException.NoSuchElementException
import com.now.nowbot.util.*
import com.now.nowbot.util.command.*
import org.slf4j.Logger
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import java.util.regex.Matcher

@Service("SCORE_PR")
class ScorePRService(
    private val imageService: ImageService,
    private val userApiService: OsuUserApiService,
    private val scoreApiService: OsuScoreApiService,
    private val beatmapApiService: OsuBeatmapApiService,
    private val calculateApiService: OsuCalculateApiService,
    private val infoDao: OsuUserInfoDao,
    private val commandUtil: CommandUtil,
    private val restrict: NewbieRestrictService,
) : MessageService<ScorePRParam>, TencentMessageService<ScorePRParam> {

    data class ScorePRParam(
        val user: OsuUser,
        val history: OsuUser? = null,
        val scores: Map<Int, LazerScore>,
        val isPass: Boolean = false,
        val isShow: Boolean = false,
        val isCompact: Boolean = false,
        val newbieFilteredCount: Int = 0,
    )

    data class PanelE5Param(
        val user: OsuUser,
        val history: OsuUser? = null,
        val score: LazerScore,
        val position: Int?,
        val density: IntArray,
        val progress: Double,
        val original: Map<String, Any>,
        val attributes: Any?,
        val panel: String,
        val health: Map<Int, Double>? = null,
    ) {
        fun toMap(): Map<String, Any?> {
            val out = mapOf(
                "user" to user,
                "score" to score,
                "history_user" to history,
                "density" to density,
                "progress" to progress,
                "original" to original,
                "attributes" to attributes,
                "panel" to panel,
                "position" to position,
                "health" to mapOf(
                    "time" to health?.keys,
                    "percent" to health?.values
                )
            )

            return out
        }

        override fun equals(other: Any?): Boolean {
            if (this === other) return true
            if (javaClass != other?.javaClass) return false

            other as PanelE5Param

            return score.scoreID == other.score.scoreID
        }

        override fun hashCode(): Int {
            return score.scoreID.hashCode()
        }
    }

    override fun isHandle(event: MessageEvent, messageText: String): Boolean {
        return Instruction.SCORE_PR.matcher(messageText).find()
    }

    @Throws(Throwable::class)
    override fun beforeHandle(
        event: MessageEvent,
        messageText: String,
        data: DataValue<ScorePRParam>
    ): Boolean {
        val matcher = Instruction.SCORE_PR.matcher(messageText)
        if (!matcher.find()) return false

        val isMultiple = (matcher.group("s").isNullOrBlank().not() || matcher.group("es").isNullOrBlank().not())
        val isShow = matcher.group("w").isNullOrBlank().not()

        val isPass =
            matcher.group("recent") == null && if (matcher.group("pass") != null) {
                true
            } else {
                log.error("最近成绩分类失败：")
                throw IllegalStateException.ClassCast("最近成绩")
            }


        val param = getParam(event, matcher, isMultiple, isPass, isShow, isCompact = false) ?: return false

        restrict.checkAsync(event, param.scores)

        data.value = param
        return true
    }

    override fun handleMessage(event: MessageEvent, param: ScorePRParam): ServiceCallStatistic? {
        // param.asyncImage()
        val messageChain: MessageChain = param.getMessageChain()

        try {
            event.replyAsync(messageChain)
        } catch (e: Exception) {
            log.error("最近成绩：发送失败", e)
            throw IllegalStateException.Send("最近成绩")
        }

        val scores = param.scores.toList()
        // 只有单成绩才记录成绩 id；多成绩不记录
        val scoreIDs = scores.singleOrNull()?.second?.scoreID?.takeIf { it > 0 }?.let { listOf(it) }

        return ServiceCallStatistic.builds(
            event,
            beatmapIDs = scores.map { it.second.beatmapID }.distinct(),
            userIDs = listOf(param.user.userID),
            modes = listOf(param.user.mode),
            scoreIDs = scoreIDs,
        )
    }

    override fun accept(event: MessageEvent, messageText: String): ScorePRParam? {
        val m1 = OfficialInstruction.SCORE_PASS.matcher(messageText)
        val m2 = OfficialInstruction.SCORE_PASSES.matcher(messageText)
        val m3 = OfficialInstruction.SCORE_RECENT.matcher(messageText)
        val m4 = OfficialInstruction.SCORE_RECENTS.matcher(messageText)
        val m5 = OfficialInstruction.SCORE_PASS_SHOW.matcher(messageText)
        val m6 = OfficialInstruction.SCORE_RECENT_SHOW.matcher(messageText)

        val matcher: Matcher

        val isPass: Boolean
        val isMultiple: Boolean
        val isShow: Boolean

        if (m5.find()) {
            matcher = m5
            isPass = true
            isMultiple = false
            isShow = true
        } else if (m6.find()) {
            matcher = m6
            isPass = false
            isMultiple = false
            isShow = true
        } else if (m1.find()) {
            matcher = m1
            isPass = true
            isMultiple = false
            isShow = false
        } else if (m2.find()) {
            matcher = m2
            isPass = true
            isMultiple = true
            isShow = false
        } else if (m3.find()) {
            matcher = m3
            isPass = false
            isMultiple = false
            isShow = false
        } else if (m4.find()) {
            matcher = m4
            isPass = false
            isMultiple = true
            isShow = false
        } else {
            return null
        }

        val param = getParam(event, matcher, isMultiple, isPass, isShow, isCompact = true)

        return param
    }

    private fun LazerScore.rebuildQuery(): String {
        val sb = StringBuilder()

        sb.append(":${this.mode.safeModeValue}")
        sb.append(' ').append(this.beatmapID)

        if (this.mods.isNotEmpty()) {
            sb.append(' ').append("+${this.mods.toAcronyms()}")
        }

        return sb.toString()
    }

    override fun reply(event: MessageEvent, param: ScorePRParam): MessageChain? {
        val result = param.getMessageChain()

        // 多成绩面板 A5 往往很高，挂按钮会强制走 Markdown 图片链路，腾讯侧容易加载失败。
        // 这里不挂按钮，让单图消息走普通富媒体发送。
        if (param.scores.size > 1) {
            return result
        }

        val score = param.scores.entries.single().value

        val query = score.rebuildQuery()

        result.addMessage(keyboardMessage {
            row {
                button("\u2139\uFE0F谱面信息", "/m $query", style = ButtonStyle.GREY, enter = true)
                button("\uD83C\uDFE0谱面主页",
                    data = "https://osu.ppy.sh/b/${score.beatmapID}",
                    actionType = ButtonActionType.LINK,
                    tips = "当前客户端不支持打开链接"
                )
            }

            row {
                if (param.isPass) {
                    button("\u2705我的通过成绩", "/p", enter = true)
                } else {
                    button("\u274C我的最近成绩", "/r", enter = true)
                }

                button("\uD83C\uDFC6谱面排行榜", "/l $query", style = ButtonStyle.GREY, enter = true)
            }

            row {
                button("\uD83D\uDD16我的谱面成绩", "/s $query", enter = true)
                button("\uD83C\uDD9A对比成绩", "/vs e=${score.scoreID}", enter = true)
            }
        })

        return result
    }


    /**
     * 封装主获取方法
     * 请在 matcher.find() 后使用
     */
    private fun getParam(
        event: MessageEvent,
        matcher: Matcher,
        isMultiple: Boolean,
        isPass: Boolean,
        isShow: Boolean,
        isCompact: Boolean
    ): ScorePRParam? {
        val any: String = matcher.group(FLAG_ANY) ?: ""

        // 避免指令冲突
        val pipeline = StripPipeline(any).apply(ScoreQueryExtractor)
        if (pipeline.context.text.contains("&sb", ignoreCase = true)) return null

        // 指令已经把玩家名、模式、范围、条件全部收进 any 里，这里统一剥离。
        pipeline
            .apply(OsuModeExtractor)
            .apply(LazerModExtractor)
            .apply(UserIDExtractor)
            .apply(QQExtractor)
            .apply(ScoreClassifierExtractor)
            .apply(RangeExtractor)
            .trim()

        val context = pipeline.context

        val userID = commandUtil.getUserID(
            context,
            event,
            onNull = { isMyself ->
                if (isMyself) {
                    throw BindException.NotBindException.YouNotBind()
                } else {
                    throw BindException.NotBindException.UserNotBind()
                }
            },
        ) ?: throw NoSuchElementException.Player()

        val mode = commandUtil.getMode(context, event, userID)

        commandUtil.addResidualAliases(context)

        // 只有 ScoreClassifier 真的会用来筛成绩的参数才算条件；模式、玩家名、范围不算；`+HR` 会被 LazerModExtractor 桥接成 mod 条件，算。
        val hasCondition = context.hasCondition(ScoreClassifier.entries)

        // 这里只是「最终展示多少条」，不是「抓多少条」：带条件时抓满 100 条候选再筛，展示上仍是多条。
        val resultLimit = when {
            hasCondition -> 100
            isMultiple -> 20
            else -> 1
        }

        val (offset, limit) = commandUtil.getRange(
            context,
            defaultOffset = 0,
            defaultLimit = resultLimit,
            multiple = isMultiple,
            max = 100,
        )

        // 新人群里所有会展示多条成绩的查询都隐式附加 sr<6 过滤（含 isMultiple、条件查询和 0 范围）。
        val newbieStarFilter = (isMultiple || hasCondition || limit > 1) && restrict.isNewbieGroup(event)

        // 有条件时 offset/limit 指的是「符合条件的第几个 / 前几个」，不能直接交给接口切片：
        // 先多取一批候选，筛完再按 offset/limit 取，否则条件筛不到几条第 N 个也对不上。
        val fetchOffset = if (hasCondition) 0 else offset
        val fetchLimit = if (hasCondition) 100 else limit

        val async = AsyncMethodExecutor.awaitPair(
            { userApiService.getOsuUser(userID, mode) },
            { scoreApiService.getScore(userID, mode, fetchOffset, fetchLimit, isPass) },
        )

        val user: OsuUser = async.first
        val scores: List<LazerScore> = async.second

        if (scores.isEmpty()) {
            if (isPass) {
                if (offset > 0) {
                    throw NoSuchElementException.PassedScoreWithOffset(user.username, mode, offset)
                } else {
                    throw NoSuchElementException.PassedScore(user.username, mode)
                }
            } else {
                if (offset > 0) {
                    throw NoSuchElementException.RecentScoreWithOffset(user.username, mode, offset)
                } else {
                    throw NoSuchElementException.RecentScore(user.username, mode)
                }
            }
        }

        calculateApiService.applyStarToScores(scores)
        beatmapApiService.applyBeatmapExtend(scores)
        beatmapApiService.applyAlias(scores)
        BeatmapUtil.applyBeatmapChanges(scores)

        val scoresByRank: Map<Int, LazerScore> = buildMap(scores.size) {
            scores.forEachIndexed { index, score -> put(index + fetchOffset + 1, score) }
        }

        val classified = scoresByRank.classify(context)

        if (classified.isEmpty()) {
            if (hasCondition) {
                if (isPass) {
                    throw NoSuchElementException.PassedScoreFiltered(user.username, user.mode)
                } else {
                    throw NoSuchElementException.RecentScoreFiltered(user.username, user.mode)
                }
            } else {
                if (isPass) {
                    throw NoSuchElementException.PassedScore(user.username, user.mode)
                } else {
                    throw NoSuchElementException.RecentScore(user.username, user.mode)
                }
            }
        }

        // 带条件时 offset/limit 指的是「符合条件的第几个 / 前几个」，筛完再切；
        // 默认 limit 是 100，所以 `!p +DT` / `!r +DT` 依旧展示全部符合条件的成绩。
        val selected: List<Map.Entry<Int, LazerScore>> = if (hasCondition) {
            classified.entries.drop(offset).take(limit)
        } else {
            classified.entries.toList()
        }

        if (selected.isEmpty()) {
            if (isPass) {
                throw NoSuchElementException.PassedScoreWithOffset(user.username, mode, offset)
            } else {
                throw NoSuchElementException.RecentScoreWithOffset(user.username, mode, offset)
            }
        }

        val selectedScores = selected.associate { it.key to it.value }
        val newbieFiltered = if (newbieStarFilter) {
            restrict.filterForNewbieGroup(event, selectedScores)
        } else {
            NewbieRestrictService.NewbieFilterResult(selectedScores, 0)
        }

        if (newbieFiltered.scores.isEmpty()) {
            if (hasCondition) {
                if (isPass) {
                    throw NoSuchElementException.PassedScoreFilteredNewbie(user.username, user.mode, newbieFiltered.filteredCount)
                } else {
                    throw NoSuchElementException.RecentScoreFilteredNewbie(user.username, user.mode, newbieFiltered.filteredCount)
                }
            } else {
                if (isPass) {
                    throw NoSuchElementException.PassedScoreNewbie(user.username, user.mode, newbieFiltered.filteredCount)
                } else {
                    throw NoSuchElementException.RecentScoreNewbie(user.username, user.mode, newbieFiltered.filteredCount)
                }
            }
        }

        val historyUser = infoDao.getHistoryUser(user)

        return ScorePRParam(user, historyUser, newbieFiltered.scores, isPass, isShow, isCompact, newbieFiltered.filteredCount)
    }

    private fun ScorePRParam.getMessageChain(): MessageChain {
        val message = try {
            if (scores.size > 1) {
                val ranks = scores.keys
                val scores = scores.values

                val body = mapOf(
                    "user" to user,
                    "history_user" to history,
                    "scores" to scores,
                    "rank" to ranks,
                    "panel" to if (isPass) "PS" else "RS",
                    "compact" to ((isCompact && scores.size >= 10) || scores.size > 100)
                )

                calculateApiService.applyPPToScores(scores)

                val image = imageService.getPanel(body, "A5")
                MessageChain(image)
            } else {
                // 单成绩发送
                val (ranking, score) = scores.entries.single()

                score.ranking = ranking

                val e5 = getE5ParamForFilteredScore(user, history, score, (if (isPass) "P" else "R"), beatmapApiService, calculateApiService)

                MessageChain(imageService.getPanel(e5.toMap(), if (isShow) "E10" else "E5"))
            }
        } catch (e: NetworkException) {
            // 渲染模块网络波动（如 504）属于已知可恢复情况，回退文字成绩，不按错误记录。
            log.info("最近成绩：渲染失败，回退到文字成绩（{}）", e.code)
            getUUMessageChain()
        } catch (e: Exception) {
            log.error("最近成绩：渲染失败", e)
            getUUMessageChain()
        }
        return restrict.appendNewbieFilteredTip(message, newbieFilteredCount)
    }

    private fun ScorePRParam.getUUMessageChain(): MessageChain {
        return if (scores.size > 1) {
            val list = scores.entries.take(5).map { Pair(it.key, it.value) }
            val ss = list.map { it.second }

            val covers = scoreApiService.getCovers(ss, CoverType.COVER)

            calculateApiService.applyPPToScores(ss)

            getUUScores(user, list, covers)
        } else {
            val (ranking, score) = scores.entries.single()
            score.ranking = ranking

            val cover = scoreApiService.getCover(score, CoverType.COVER)
            beatmapApiService.applyBeatmapExtend(score)
            calculateApiService.applyPPToScore(score)

            getUUScore(user, score, cover)
        }
    }

    companion object {
        private val log: Logger = LoggerFactory.getLogger(ScorePRService::class.java)

        // 用于已筛选过的成绩。此时成绩内的谱面是已经计算过的，无需再次计算
        fun getE5ParamForFilteredScore(user: OsuUser, history: OsuUser? = null, score: LazerScore, panel: String, beatmapApiService: OsuBeatmapApiService, calculateApiService: OsuCalculateApiService): PanelE5Param {
            //beatmapApiService.applyBeatmapExtend(score)

            val original = score.beatmap.originalDetails.toMap()

            calculateApiService.applyPPToScore(score)

            val attributes = calculateApiService.getScoreStatisticsWithFullAndPerfectPP(score)

            val density = beatmapApiService.getBeatmapObjectGrouping26(score.beatmap)
            val progress = beatmapApiService.getPlayPercentage(score)

            return PanelE5Param(user, history, score, score.ranking, density, progress, original, attributes, panel)

        }

        // 用于未筛选过的成绩。此时成绩的谱面还需要重新计算
        fun getE5Param(
            user: OsuUser,
            history: OsuUser? = null,
            score: LazerScore,
            panel: String,
            beatmapApiService: OsuBeatmapApiService,
            calculateApiService: OsuCalculateApiService
        ): PanelE5Param {
            beatmapApiService.applyBeatmapExtend(score)
            beatmapApiService.applyAlias(score)
            return getE5ParamAfterExtended(user, history, score, score.ranking, panel, beatmapApiService, calculateApiService)
        }

        private fun getE5ParamAfterExtended(
            user: OsuUser,
            history: OsuUser? = null,
            score: LazerScore,
            position: Int? = null,
            panel: String,
            beatmapApiService: OsuBeatmapApiService,
            calculateApiService: OsuCalculateApiService,
        ): PanelE5Param {
            val beatmap = score.beatmap
            val original = BeatmapUtil.getDetailMap(beatmap)

            // 同一份成绩对象的就地加工必须串行（applyBeatmapChanges 是就地叠加，不能与其他步骤交叉）
            calculateApiService.applyPPToScore(score)
            BeatmapUtil.applyBeatmapChanges(score)
            calculateApiService.applyStarToScore(score)

            val attributes = calculateApiService.getScoreStatisticsWithFullAndPerfectPP(score)

            val density = beatmapApiService.getBeatmapObjectGrouping26(beatmap)
            val progress = beatmapApiService.getPlayPercentage(score)

            return PanelE5Param(user, history, score, position ?: score.ranking, density, progress, original, attributes, panel)
        }
    }
}
