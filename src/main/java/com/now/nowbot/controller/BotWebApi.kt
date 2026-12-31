package com.now.nowbot.controller

import ch.qos.logback.classic.Level
import ch.qos.logback.classic.LoggerContext
import com.now.nowbot.aop.DiscordParam
import com.now.nowbot.dao.OsuUserInfoDao
import com.now.nowbot.dao.PPMinusDao
import com.now.nowbot.model.beatmapParse.OsuFile
import com.now.nowbot.model.enums.IDType
import com.now.nowbot.model.enums.LeaderBoardType
import com.now.nowbot.model.enums.OsuMode
import com.now.nowbot.model.enums.OsuMode.Companion.takeIfConvertable
import com.now.nowbot.model.enums.OsuMode.Companion.toOsuMode
import com.now.nowbot.model.mappool.old.MapPoolDto
import com.now.nowbot.model.match.Match
import com.now.nowbot.model.match.MatchRating
import com.now.nowbot.model.osu.*
import com.now.nowbot.model.osu.ActivityEvent.Companion.filterIsMapping
import com.now.nowbot.model.osu.ActivityEvent.Companion.squash
import com.now.nowbot.model.osu.LazerMod.Companion.filterMod
import com.now.nowbot.model.osu.LazerMod.Companion.toLazerMods
import com.now.nowbot.model.skill.SkillMania
import com.now.nowbot.model.skill.SkillMania6
import com.now.nowbot.service.ImageService
import com.now.nowbot.service.messageServiceImpl.*
import com.now.nowbot.service.messageServiceImpl.MapStatisticsService.PanelRParam
import com.now.nowbot.service.osuApiService.*
import com.now.nowbot.throwable.TipsRuntimeException
import com.now.nowbot.throwable.botException.MRAException
import com.now.nowbot.throwable.botException.MapPoolException
import com.now.nowbot.throwable.botRuntimeException.*
import com.now.nowbot.throwable.botRuntimeException.NoSuchElementException
import com.now.nowbot.util.AsyncMethodExecutor
import com.now.nowbot.util.BeatmapUtil
import com.now.nowbot.util.DataUtil.getImageExtension
import com.now.nowbot.util.DataUtil.parseRange2Limit
import com.now.nowbot.util.DataUtil.parseRange2Offset
import com.now.nowbot.util.JacksonUtil
import com.now.nowbot.util.QQMsgUtil
import com.now.nowbot.util.command.REGEX_NUMBER
import org.slf4j.Logger
import org.slf4j.LoggerFactory
import org.springframework.http.*
import org.springframework.web.bind.annotation.*
import org.springframework.web.client.HttpClientErrorException
import java.time.OffsetDateTime
import java.util.*
import javax.annotation.Nullable
import kotlin.math.max
import kotlin.math.min
import kotlin.time.Duration.Companion.days

@RestController @ResponseBody
// @CrossOrigin("*")
@CrossOrigin("http://localhost:5173", "http://localhost:8388", "https://siyuyuko.github.io", "https://a.yasunaori.be")
@RequestMapping(value = ["/pub"], method = [RequestMethod.GET]) class BotWebApi(
    private val userApiService: OsuUserApiService,
    private val matchApiService: OsuMatchApiService,
    private val scoreApiService: OsuScoreApiService,
    private val beatmapApiService: OsuBeatmapApiService,
    private val calculateApiService: OsuCalculateApiService,
    private val imageService: ImageService,
    private val discussionApiService: OsuDiscussionApiService,
    private val diceService: DiceService,
    private val infoDao: OsuUserInfoDao,
    private val ppMinusDao: PPMinusDao,
) {

    /**
     * SN 图片接口 (SAN)
     * 私密，仅消防栓使用
     *
     * @param name     玩家名称
     * @param playMode 模式，可为空
     * @return image PPM 图片
     */
    @GetMapping(value = ["san"]) @DiscordParam(name = "sn", description = "查询玩家的 SAN") fun getSan(
        @DiscordParam(
            name = "name", description = "第一个玩家的名称", required = true
        ) @RequestParam(value = "name") name: String,
        @DiscordParam(name = "mode", description = "游戏模式") @Nullable @RequestParam("mode") playMode: String?
    ): ResponseEntity<ByteArray> {
        return getImageOrThrow(name.trim(), "sn", "查询玩家的 SAN") {

            val mode = playMode.toOsuMode()

            val me: OsuUser
            val myBests: List<LazerScore>

            try {
                me = userApiService.getOsuUser(name.trim(), mode)
                myBests = scoreApiService.getBestScores(me.userID, mode, 0, 100)
            } catch (e: Exception) {
                throw TipsRuntimeException(e.message)
            }

            val param = PPMinusService.PPMinusParam(false, me, myBests, null, null, mode, -1)

            return@getImageOrThrow imageService.getPanel(PPMinusService.prepare(param, ppMinusDao).toMap(), "Gamma")
        }
    }

    /**
     * PM 图片接口 (PPM)
     *
     * @param name     玩家名称
     * @param name2    第二个玩家名称，不为空会转到 PV 接口
     * @param playMode 模式，可为空
     * @return image PPM 图片
     */
    @GetMapping(value = ["ppm"]) @DiscordParam(name = "pm", description = "查询玩家的 PPM") fun getPPMinus(
        @DiscordParam(name = "name", description = "第一个玩家的名称", required = true) @RequestParam(
            value = "name", required = true
        ) name: String,
        @DiscordParam(name = "name2", description = "第二个玩家的名称") @Nullable @RequestParam("name2") name2: String? = null,
        @DiscordParam(name = "mode", description = "游戏模式") @Nullable @RequestParam("mode") playMode: String? = "osu",
        @RequestParam(value = "u1", required = false) u1: String? = null
    ): ResponseEntity<ByteArray> {
        if (!name2.isNullOrBlank()) {
            return getPPMinusVS(name, name2, playMode)
        }

        if (!u1.isNullOrBlank()) {
            return getPPMinus(name = u1, playMode = playMode)
        }

        return getImageOrThrow(name.trim(), "pm", "查询玩家的 PPM") {
            val mode = playMode.toOsuMode()

            val me = userApiService.getOsuUser(name.trim(), mode)
            val myBest = scoreApiService.getBestScores(me, mode, 0, 100)

            val param = PPMinusService.PPMinusParam(false, me, myBest, null, null, mode, 4)
            
            return@getImageOrThrow imageService.getPanel(PPMinusService.prepare(param, ppMinusDao).toMap(), "B1")
        }
    }

    /**
     * PV 图片接口 (PV)
     *
     * @param name     玩家名称
     * @param name2    第二个玩家名称，必填
     * @param playMode 模式，可为空
     * @return image PPM 图片
     */
    @GetMapping(value = ["ppm/vs"]) @DiscordParam(name = "pv", description = "比较玩家的 PPM") fun getPPMinusVS(
        @DiscordParam(name = "name", description = "第一个玩家的名称", required = true) @RequestParam("name") name: String,
        @DiscordParam(name = "name2", description = "第二个玩家的名称", required = true) @RequestParam("name2") name2: String,
        @DiscordParam(name = "mode", description = "游戏模式") @Nullable @RequestParam("mode") playMode: String?
    ): ResponseEntity<ByteArray> {
        return getImageOrThrow("${name.trim()} vs ${name2.trim()}", "pv", "比较玩家的 PPM") {

            val mode = playMode.toOsuMode()

            val me = userApiService.getOsuUser(name.trim(), mode)
            val myBest = scoreApiService.getBestScores(me, mode, 0, 100)

            val other = if (name2.isBlank()) null else userApiService.getOsuUser(name2.trim(), mode)
            val othersBest = if (other == null) null else scoreApiService.getBestScores(other, mode, 0, 100)

            val param = PPMinusService.PPMinusParam(other != null, me, myBest, other, othersBest, mode, 4)

            return@getImageOrThrow imageService.getPanel(PPMinusService.prepare(param, ppMinusDao).toMap(), "B1")
        }
    }

    /**
     * 比赛结果图片接口 (MN)
     *
     * @param matchID 比赛编号
     * @param k       跳过开头对局数量，跳过热手
     * @param d       忽略结尾对局数量，忽略 TB 表演赛
     * @param f       是否删除低于 1w 分的成绩，不传默认删除
     * @param r       是否保留重复对局，不传默认保留
     * @return image 比赛结果图片
     */
    @GetMapping(value = ["match/now"]) @DiscordParam(name = "mn", description = "查询比赛结果")
    @Throws(TipsRuntimeException::class) fun getMatchNow(
        @DiscordParam(name = "matchid", description = "比赛编号", required = true) @RequestParam("id") matchID: Long,
        @DiscordParam(name = "easy-multiplier", description = "Easy 模组倍率") @Nullable e: Double?,
        @DiscordParam(name = "skip", description = "跳过开头") @Nullable k: Long?,
        @DiscordParam(name = "ignore", description = "忽略结尾") @Nullable d: Long?,
        @DiscordParam(name = "delete-low", description = "删除低分成绩") @Nullable f: Boolean?,
        @DiscordParam(name = "keep-rematch", description = "保留重复对局") @Nullable r: Boolean?
    ): ResponseEntity<ByteArray> {

        return getImageOrThrow(matchID, "match", "查询比赛结果") {
            val image: ByteArray
            val match: Match

            try {
                match = matchApiService.getMatch(matchID, 10)
            } catch (_: NetworkException) {
                throw TipsRuntimeException(IllegalArgumentException.WrongException.MatchID())
            }

            try {
                val param = MatchRating.RatingParam((k ?: 0L).toInt(), (d ?: 0L).toInt(), null, e ?: 1.0, f ?: true, r ?: true)

                val data = MatchNowService.calculate(
                    MuRatingService.MuRatingPanelParam(
                        match, param, false
                    ), beatmapApiService, calculateApiService
                )
                image = imageService.getPanel(mapOf(
                    "match" to data,
                    "panel" to "MN"
                ), "F")
            } catch (err: Exception) {
                log.error("比赛结果：API 异常", err)
                throw TipsRuntimeException("比赛结果：API 异常")
            }

            return@getImageOrThrow image

        }
    }

    /**
     * 比赛评分图片接口 (RA)
     *
     * @param matchID 比赛编号
     * @param k       跳过开头对局数量，跳过热手
     * @param d       忽略结尾对局数量，忽略 TB 表演赛
     * @param f       是否删除低于 1w 分的成绩，不传默认删除
     * @param r       是否保留重复对局，不传默认保留
     * @return image 评分图片
     */
    @GetMapping(value = ["match/rating"]) @DiscordParam(name = "ra", description = "查询比赛评分") fun getRating(
        @DiscordParam(name = "matchid", description = "比赛编号", required = true) @RequestParam("id") matchID: Long,
        @DiscordParam(name = "easy-multiplier", description = "Easy 模组倍率") @Nullable e: Double?,
        @DiscordParam(name = "skip", description = "跳过开头") @Nullable k: Long?,
        @DiscordParam(name = "ignore", description = "忽略结尾") @Nullable d: Long?,
        @DiscordParam(name = "delete-low", description = "删除低分成绩") @Nullable f: Boolean?,
        @DiscordParam(name = "keep-rematch", description = "保留重复对局") @Nullable r: Boolean?
    ): ResponseEntity<ByteArray> {

        return getImageOrThrow(matchID, "rating", "查询比赛评分") {
            val image: ByteArray
            val match: Match

            try {
                match = matchApiService.getMatch(matchID, 10)
            } catch (_: HttpClientErrorException) {
                throw TipsRuntimeException(IllegalArgumentException.WrongException.MatchID())
            }

            try {
                val param = MatchRating.RatingParam((k ?: 0L).toInt(), (d ?: 0L).toInt(), null, e ?: 1.0, f ?: true, r ?: true)

                val c = MuRatingService.calculate(
                    MuRatingService.MuRatingPanelParam(
                        match, param, false
                    ), beatmapApiService, calculateApiService
                )
                image = imageService.getPanel(c, "C")
            } catch (err: Exception) {
                log.error("比赛评分：API 异常", err)
                throw TipsRuntimeException(MRAException.Type.RATING_Send_MRAFailed.message)
            }

            return@getImageOrThrow image
        }
    }

    /**
     * 生成图池接口 (GP)
     *
     * @param name    玩家名称
     * @param dataMap 需要传进来的图池请求体。结构是 {"HD": [114514, 1919810]} 组成的 Map
     * @return image 生成图池图片
     */
    @PostMapping(value = ["match/getpool"]) @Throws(TipsRuntimeException::class) fun getPool(
        @RequestParam("name") @Nullable name: String?,
        @RequestParam("mode") @Nullable modeStr: String?,
        @RequestBody dataMap: Map<String, List<Long>>
    ): ResponseEntity<ByteArray> {
        val mode = modeStr.toOsuMode()
        val mapPool = MapPoolDto(name, mode, dataMap, beatmapApiService, calculateApiService)
        if (mapPool.modPools.isEmpty()) throw TipsRuntimeException(MapPoolException.Type.GP_Map_Empty.message)

        // 图池面板直接传 beatmap，这里给这些谱面所属的谱面集挂上别名
        beatmapApiService.applyAliasForBeatmaps(mapPool.modPools.flatMap { it.beatmaps })

        val body = mapOf(
            "pool" to mapPool, "mode" to mode.shortName
        )

        val image = imageService.getPanel(body, "H")

        val extension = image.getImageExtension()
        return ResponseEntity(
            image, getImageHeader(
                "${mapPool.name}-pool$extension", image.size
            ), HttpStatus.OK
        )
    }

    enum class ScoreType {
        TodayBP, BP, Pass, Recent, PassCard, RecentCard,
    }

    /**
     * 多组成绩接口（当然单成绩也行，我把接口改了）
     *
     * @param name     玩家名称
     * @param modeStr 模式,可为空
     * @param type     scoreType
     * @param start    !bp 45-55 或 !bp 45 里的 45
     * @param end      !bp 45-55 里的 55
     * @return image 成绩图片
     */
    fun getScore(
        name: String,
        modeStr: String?,
        type: ScoreType?,
        start: Long?,
        end: Long?,
        isMultiple: Boolean = false,
    ): ResponseEntity<ByteArray> {
        val mode = modeStr.toOsuMode()

        val user = userApiService.getOsuUser(name.trim(), mode)
        val scores: Collection<LazerScore>

        val offset = parseRange2Offset(start?.toInt(), end?.toInt())
        var limit = parseRange2Limit(start?.toInt(), end?.toInt())

        if (isMultiple && offset == 0 && limit == 1) {
            limit = 20
        }

        val isMultipleScore = (limit > 1)

        //渲染面板
        val data: ByteArray
        val suffix: String

        when (type) {
            ScoreType.BP -> {
                scores = scoreApiService.getBestScores(user.userID, mode, offset, limit)
                    .takeIf { it.isNotEmpty() }
                    ?: throw TipsRuntimeException(NoSuchElementException.BestScoreWithMode(user.username, user.mode))

                val ranks = ArrayList<Int>()
                for (i in offset..(offset + limit)) ranks.add(i + 1)

                if (isMultipleScore) {
                    BeatmapUtil.applyBeatmapChanges(scores)
                    calculateApiService.applyStarToScores(scores)

                    data = imageService.getPanel(
                        mapOf(
                            "user" to user, "scores" to scores, "rank" to ranks, "panel" to "BS"
                        ), "A4"
                    )

                    val extension = data.getImageExtension()
                    suffix = "-bps$extension"
                } else {
                    try {
                        val e5Param = ScorePRService.getE5Param(
                            user, null, scores.first(), "B", beatmapApiService, calculateApiService
                        )
                        data = imageService.getPanel(e5Param.toMap(), "E5")
                    } catch (_: Exception) {
                        throw TipsRuntimeException(
                            IllegalStateException.Render("最好成绩")
                        )
                    }

                    val extension = data.getImageExtension()
                    suffix = "-bp$extension"
                }
            }

            ScoreType.Pass -> {
                scores = scoreApiService.getPassedScore(user.userID, mode, offset, limit)
                    .takeIf { it.isNotEmpty() }
                    ?: throw TipsRuntimeException(NoSuchElementException.PassedScore(user.username, user.mode))

                BeatmapUtil.applyBeatmapChanges(scores)
                calculateApiService.applyStarToScores(scores)

                val ranks = ((offset + 1)..scores.size).toList()

                if (isMultipleScore) {
                    // 别名要在渲染之前挂到整批成绩上，A5 的卡面才能显示外号
                    beatmapApiService.applyAlias(scores)

                    data = imageService.getPanel(
                        mapOf(
                            "user" to user, "scores" to scores, "rank" to ranks, "panel" to "PS"
                        ), "A5"
                    )

                    val extension = data.getImageExtension()

                    suffix = "-passes$extension"
                } else {
                    try {
                        val e5Param = ScorePRService.getE5Param(
                            user, null, scores.first(), "P", beatmapApiService, calculateApiService
                        )
                        data = imageService.getPanel(e5Param.toMap(), "E5")
                    } catch (_: Exception) {
                        throw TipsRuntimeException(IllegalStateException.Render("通过成绩")
                        )
                    }

                    val extension = data.getImageExtension()
                    suffix = "-pass$extension"
                }
            }

            ScoreType.Recent -> {
                scores = scoreApiService.getPassedScore(user.userID, mode, offset, limit)
                    .takeIf { it.isNotEmpty() }
                    ?: throw TipsRuntimeException(NoSuchElementException.RecentScore(user.username, user.mode))

                BeatmapUtil.applyBeatmapChanges(scores)
                calculateApiService.applyStarToScores(scores)

                if (isMultipleScore) {
                    val ranks = ((offset + 1)..scores.size).toList()

                    // 别名要在渲染之前挂到整批成绩上，A5 的卡面才能显示外号
                    beatmapApiService.applyAlias(scores)

                    data = imageService.getPanel(
                        mapOf(
                            "user" to user, "scores" to scores, "rank" to ranks, "panel" to "RS"
                        ), "A5"
                    )

                    val extension = data.getImageExtension()

                    suffix = "-recents$extension"
                } else {
                    try {
                        val e5Param = ScorePRService.getE5Param(
                            user, null, scores.first(), "R", beatmapApiService, calculateApiService
                        )
                        data = imageService.getPanel(e5Param.toMap(), "E5")
                    } catch (_: Exception) {
                        throw TipsRuntimeException(IllegalStateException.Render("最近成绩")
                        )
                    }

                    val extension = data.getImageExtension()
                    suffix = "-recent$extension"
                }
            }

            ScoreType.PassCard -> {
                scores = scoreApiService.getScore(user.userID, mode, offset, 1, true)
                    .takeIf { it.isNotEmpty() }
                    ?: throw TipsRuntimeException(NoSuchElementException.PassedScore(user.username, user.mode))
                val score: LazerScore = scores.first()

                BeatmapUtil.applyBeatmapChanges(scores)
                calculateApiService.applyStarToScores(scores)

                data = imageService.getPanelGamma(score)

                val extension = data.getImageExtension()
                suffix = "-pass_card$extension"
            }

            ScoreType.RecentCard -> {
                scores = scoreApiService.getScore(user.userID, mode, offset, 1, false)
                    .takeIf { it.isNotEmpty() }
                    ?: throw TipsRuntimeException(NoSuchElementException.RecentScore(user.username, user.mode))
                val score: LazerScore = scores.first()

                BeatmapUtil.applyBeatmapChanges(scores)
                calculateApiService.applyStarToScores(scores)

                data = imageService.getPanelGamma(score)

                val extension = data.getImageExtension()
                suffix = "-recent_card$extension"
            }

            else -> { // 时间计算
                val day = max(min((start ?: 1), 999), 1)
                val dayBefore = OffsetDateTime.now().minusDays(day)

                val bests =
                    scoreApiService.getBestScores(user.userID, mode).mapIndexed { i, it -> i + 1 to it }.toMap()
                        .filter { dayBefore.isBefore(it.value.endedTime) }
                        .takeIf { it.isNotEmpty() }
                        ?: throw TipsRuntimeException(NoSuchElementException.TodayBestScore(user.username, user.mode))

                val ranks = bests.keys
                scores = bests.values

                BeatmapUtil.applyBeatmapChanges(scores)
                calculateApiService.applyStarToScores(scores)

                data = imageService.getPanel(
                    mapOf(
                        "user" to user, "scores" to scores, "rank" to ranks, "panel" to "T"
                    ), "A4"
                )

                val extension = data.getImageExtension()
                suffix = "-todaybp$extension"
            }
        }

        return ResponseEntity(data, getImageHeader(name + suffix, data.size), HttpStatus.OK)
    }

    /**
     * 今日最好成绩接口 (T)
     *
     * @param name     玩家名称
     * @param mode 模式，可为空
     * @param day      天数，不传默认一天内
     * @return image 今日最好成绩图片
     */
    @GetMapping(value = ["bp/today"]) @DiscordParam(name = "t", description = "查询今日最好成绩") fun getTodayBP(
        @DiscordParam(name = "name", description = "玩家名称", required = true) @RequestParam("name") name: String,
        @DiscordParam(name = "mode", description = "游戏模式") @Nullable @RequestParam("mode") mode: String?,
        @DiscordParam(name = "day", description = "天数") @Nullable @RequestParam("day") day: Long?
    ): ResponseEntity<ByteArray> {
        return getScore(name, mode, ScoreType.TodayBP, day, null)
    }

    @GetMapping(value = ["bp/scores"]) @DiscordParam(name = "bs", description = "查询多个最好成绩") fun getBPScores(
        @DiscordParam(name = "name", description = "玩家名称", required = true) @RequestParam("name") name: String,
        @DiscordParam(name = "mode", description = "游戏模式") @Nullable @RequestParam("mode") mode: String?,
        @DiscordParam(name = "start", description = "开始位置") @Nullable @RequestParam("start") start: Long?,
        @DiscordParam(name = "end", description = "结束位置") @Nullable @RequestParam("end") end: Long?
    ): ResponseEntity<ByteArray> {
        return getScore(name, mode, ScoreType.BP, start, end, isMultiple = true)
    }

    /**
     * 多个最近通过成绩接口 (PS) 不计入 Failed 成绩
     *
     * @param name     玩家名称
     * @param playMode 模式，可为空
     * @param start    开始位置，不传默认 1
     * @param end      结束位置，不传默认等于开始位置
     * @return image 多个最近通过成绩图片
     */
    @GetMapping(value = ["score/passes"]) @DiscordParam(name = "ps", description = "查询多个最近通过成绩") fun getPassedScores(
        @DiscordParam(name = "name", description = "玩家名称", required = true) @RequestParam("name") name: String,
        @DiscordParam(name = "mode", description = "游戏模式") @Nullable @RequestParam("mode") playMode: String?,
        @DiscordParam(name = "start", description = "开始位置") @Nullable @RequestParam("start") start: Long?,
        @DiscordParam(name = "end", description = "结束位置") @Nullable @RequestParam("end") end: Long?
    ): ResponseEntity<ByteArray> {
        return getScore(name, playMode, ScoreType.Pass, start, end, isMultiple = true)
    }

    /**
     * 多个最近成绩接口 (RS) 计入 Failed 成绩
     *
     * @param name     玩家名称
     * @param playMode 模式，可为空
     * @param start    开始位置，不传默认 1
     * @param end      结束位置，不传默认等于开始位置
     * @return image 多个最近成绩图片
     */
    @GetMapping(value = ["score/recents"]) @DiscordParam(name = "rs", description = "查询多个最近成绩") fun getRecentScores(
        @DiscordParam(name = "name", description = "玩家名称", required = true) @RequestParam("name") name: String,
        @DiscordParam(name = "mode", description = "游戏模式") @Nullable @RequestParam("mode") playMode: String?,
        @DiscordParam(name = "start", description = "开始位置") @Nullable @RequestParam("start") start: Long?,
        @DiscordParam(name = "end", description = "结束位置") @Nullable @RequestParam("end") end: Long?
    ): ResponseEntity<ByteArray> {
        return getScore(name, playMode, ScoreType.Recent, start, end, isMultiple = true)
    }

    /**
     * 最好成绩接口 (B)
     *
     * @param name     玩家名称
     * @param playMode 模式，可为空
     * @param start    开始位置，不传默认 1
     * @return image 最好成绩图片
     */
    @GetMapping(value = ["bp"]) @DiscordParam(name = "b", description = "查询最好成绩") fun getBPScore(
        @DiscordParam(name = "name", description = "玩家名称", required = true) @RequestParam("name") name: String,
        @DiscordParam(name = "mode", description = "游戏模式") @Nullable @RequestParam("mode") playMode: String?,
        @DiscordParam(name = "start", description = "位置") @Nullable @RequestParam("start") start: Long?
    ): ResponseEntity<ByteArray> {
        return getScore(name, playMode, ScoreType.BP, start, null)
    }

    /**
     * 最近通过成绩接口 (P) 不计入 Failed 成绩
     *
     * @param name     玩家名称
     * @param playMode 模式，可为空
     * @param start    开始位置，不传默认 1
     * @return image 最近通过成绩图片
     */
    @GetMapping(value = ["score/pass"]) @DiscordParam(name = "p", description = "查询最近通过成绩") fun getPassedScore(
        @DiscordParam(name = "name", description = "玩家名称", required = true) @RequestParam("name") name: String,
        @DiscordParam(name = "mode", description = "游戏模式") @Nullable @RequestParam("mode") playMode: String?,
        @DiscordParam(name = "start", description = "位置") @Nullable @RequestParam("start") start: Long?
    ): ResponseEntity<ByteArray> {
        return getScore(name, playMode, ScoreType.Pass, start, null)
    }

    /**
     * 最近成绩接口 (R) 计入 Failed 成绩
     *
     * @param name     玩家名称
     * @param playMode 模式，可为空
     * @param start    开始位置，不传默认 1
     * @return image 最近成绩图片
     */
    @GetMapping(value = ["score/recent"]) @DiscordParam(name = "r", description = "查询最近成绩") fun getRecentScore(
        @DiscordParam(name = "name", description = "玩家名称", required = true) @RequestParam("name") name: String,
        @DiscordParam(name = "mode", description = "游戏模式") @Nullable @RequestParam("mode") playMode: String?,
        @DiscordParam(name = "start", description = "位置") @Nullable @RequestParam("start") start: Long?
    ): ResponseEntity<ByteArray> {
        return getScore(name, playMode, ScoreType.Recent, start, null)
    }

    /**
     * 玩家成绩接口 (S)
     *
     * @param name     玩家名称
     * @param bid      谱面编号
     * @param playMode 模式，可为空
     * @param mods     模组字符串，可为空
     * @return image 谱面成绩图片
     */
    @GetMapping(value = ["score"]) @DiscordParam(name = "s", description = "查询玩家成绩") fun getBeatmapScore(
        @DiscordParam(name = "name", description = "玩家名称", required = true) @RequestParam("name") name: String,
        @DiscordParam(name = "bid", description = "谱面编号", required = true) @RequestParam("bid") bid: Long,
        @DiscordParam(name = "mode", description = "游戏模式") @Nullable @RequestParam("mode") playMode: String?,
        @DiscordParam(name = "mods", description = "模组") @Nullable @RequestParam("mods") mods: String?
    ): ResponseEntity<ByteArray> {
        return getImageOrThrow(bid, "score", "查询玩家成绩") {
            val user: OsuUser

            val mode = playMode.toOsuMode()
            val uid: Long
            val ms = mods.toLazerMods()

            try {
                user = userApiService.getOsuUser(name)
                uid = user.userID
            } catch (_: HttpClientErrorException.NotFound) {
                throw TipsRuntimeException(NoSuchElementException.Player(name))
            }

            val scores: List<LazerScore> = try {
                if (mods.isNullOrBlank()) {
                    val score = scoreApiService.getBeatmapScore(bid, uid, mode)?.score
                        ?: throw TipsRuntimeException(NoSuchElementException.BeatmapScore(bid))

                    listOf(score)
                } else {
                    val ss = scoreApiService.getBeatmapScores(bid, uid, mode)

                    ss.filterMod(ms) {
                        throw TipsRuntimeException(NoSuchElementException.BeatmapScoreFiltered(bid))
                    }
                }
            } catch (_: HttpClientErrorException.NotFound) {
                throw TipsRuntimeException(IllegalStateException.Fetch("成绩列表"))
            }

            if (scores.isEmpty()) {
                throw TipsRuntimeException(NoSuchElementException.BeatmapScore(bid))
            }

            val image: ByteArray = try {
                if (scores.size > 1) {
                    val map = beatmapApiService.getBeatmap(bid)

                    beatmapApiService.applyBeatmapExtendForSameScore(scores, map)
                    calculateApiService.applyStarToScores(scores)

                    // 必须在 extend 之后：extend 会替换 score.beatmapset，提前挂的别名会丢
                    beatmapApiService.applyAlias(scores)

                    // asyncDownloadBackground()

                    val body = mapOf(
                        "user" to user,

                        "rank" to (1..(scores.size)).toList(),
                        "scores" to scores,
                        "panel" to "SS",
                        "compact" to (scores.size > 100)
                    )

                    imageService.getPanel(body, "A5")
                } else {
                    val e5Param = ScorePRService.getE5Param(
                        user, null, scores.first(), "S", beatmapApiService, calculateApiService
                    )

                    imageService.getPanel(e5Param.toMap(), "E5")
                }

            } catch (_: Exception) {
                throw TipsRuntimeException(IllegalStateException.Render("成绩列表"))
            }

            return@getImageOrThrow image
        }
    }

    /**
     * 最好成绩分析接口 (BA)
     *
     * @param name     玩家名称
     * @param modeStr 模式，可为空
     * @return image 最好成绩分析图片
     */
    @GetMapping(value = ["bp/analysis"]) @DiscordParam(name = "ba", description = "最好成绩分析")
    @Throws(TipsRuntimeException::class) fun getBPAnalysis(
        @DiscordParam(name = "name", description = "玩家名称", required = true) @RequestParam("name") name: String,
        @DiscordParam(name = "mode", description = "游戏模式") @Nullable @RequestParam("mode") modeStr: String?
    ): ResponseEntity<ByteArray> {
        return getImageOrThrow(name, "ba", "最好成绩分析") {
            val mode = modeStr.toOsuMode()
            val user: OsuUser = userApiService.getOsuUser(name.trim(), mode)
            val bests: List<LazerScore> = scoreApiService.getBestScores(user.userID, mode)
            val mappers: List<MicroUser> = userApiService.getMicroUsers(bests.flatMap { it.beatmap.mapperIDs }.toSet())

            BeatmapUtil.applyBeatmapChanges(bests)
            calculateApiService.applyStarToScores(bests)

            val param = BPAnalysisService.BAParam(user, bests, true, mappers, 2)

            imageService.getPanel(param.toMap(), "J2")
        }
    }

    /**
     * 扔骰子接口 (D)
     *
     * @param range   范围，支持 0 ~ 2147483647
     * @param compare 需要比较的文本，也可以把范围输入到这里来
     * @return String 扔骰子结果
     */
    @GetMapping(value = ["dice"]) @DiscordParam(name = "d", description = "扔骰子") @Throws(TipsRuntimeException::class)
    fun getDice(
        @DiscordParam(name = "range", description = "范围") @RequestParam("range") @Nullable range: Long?,
        @DiscordParam(name = "compare", description = "需要比较的文本") @RequestParam("compare") @Nullable compare: String?
    ): String {
        var message: String

        try {
            if (range == null) {
                if (compare.isNullOrBlank()) {
                    message = String.format("%.0f", DiceService.getRandom(100))
                } else {
                    val text = compare.trim()
                    val isOnlyNumbers = text.matches(REGEX_NUMBER)

                    if (isOnlyNumbers) {
                        val r = DiceService.getRandom(text.toIntOrNull() ?: 100)

                        message = if (r <= 1) {
                            String.format("%.2f", r)
                        } else {
                            String.format("%.0f", r)
                        }
                    } else {
                        message = diceService.compare(text)
                    }
                }
            } else {
                val r = DiceService.getRandom(range)

                message = if (r <= 1) {
                    String.format("%.2f", r)
                } else {
                    String.format("%.0f", r)
                }
            }

            return message
        } catch (_: DiceException) {
            return String.format("%.0f", DiceService.getRandom(100))
        } catch (e: Exception) {
            log.error("扔骰子：API 异常", e)
            throw TipsRuntimeException("扔骰子：API 异常")
        }
    }

    /**
     * 获取谱面信息 (M)
     * @param bid 谱面编号
     * @param modeStr 游戏模式
     * @param accuracy acc, 0-1的浮点数，或1-100，或101-10000
     * @param combo 最大连击
     * @param miss 失误数量
     * @param modStr 模组的字符串, 比如 HDHR 等
     * @return 谱面信息图片
     * @throws TipsRuntimeException API 出错
     */
    @GetMapping(value = ["map"]) @DiscordParam(name = "m", description = "获取谱面信息") @Throws(TipsRuntimeException::class) fun getMapInfo(
        @DiscordParam(name = "bid", description = "谱面编号") @RequestParam("bid") bid: Long,
        @DiscordParam(name = "mode", description = "游戏模式") @RequestParam("mode") @Nullable modeStr: String?,
        @DiscordParam(
            name = "accuracy", description = "准确率，允许输入 0-10000"
        ) @RequestParam("accuracy") @Nullable accuracy: Double?,
        @DiscordParam(name = "combo", description = "连击数") @RequestParam("combo") @Nullable combo: Long?,
        @DiscordParam(name = "miss", description = "失误数") @RequestParam("miss") @Nullable miss: Long?,
        @DiscordParam(
            name = "mods", description = "模组，允许按成对的双字母输入"
        ) @RequestParam("mods") @Nullable modStr: String?
    ): ResponseEntity<ByteArray> {
        return getImageOrThrow(
            bid, "map", "谱面信息"
        ) {
            val mode = modeStr.toOsuMode(OsuMode.OSU)
            val beatmap = beatmapApiService.getBeatmap(bid)
            val beatmapset = beatmapApiService.getBeatmapset(beatmap.beatmapsetID)
            val mods = modStr.toLazerMods()

            val expected = MapStatisticsService.Expected(
                mode, accuracy ?: 1.0, combo?.toInt() ?: 0, miss?.toInt() ?: 0, mods, false
            )

            val ppList = MapStatisticsService.getPPList(beatmap, expected, calculateApiService)
            val ppDist = MapStatisticsService.getPPDistribution(beatmap, expected, calculateApiService)

            // 谱面集卡直接传 beatmapset，没有成绩可以带别名
            beatmapApiService.applyAlias(beatmapset)

            val panel = PanelRParam(beatmapset, beatmap, expected, ppList, ppDist, beatmap.originalDetails.toMap())

            imageService.getPanel(panel, "R")
        }
    }

    /**
     * 获取排行榜 (L)
     * @param bid 谱面编号
     * @param modeStr 游戏模式
     * @param modStr 模组的字符串, 比如 HDHR 等
     * @return 谱面信息图片
     * @throws TipsRuntimeException API 出错
     */
    @GetMapping(value = ["map/leaderboard"]) @DiscordParam(name = "l", description = "获取排行榜") @Throws(TipsRuntimeException::class) fun getLeaderboard(
        @DiscordParam(name = "bid", description = "谱面编号", required = true) @RequestParam("bid") bid: Long,
        @DiscordParam(name = "mode", description = "游戏模式") @RequestParam("mode") @Nullable modeStr: String?,
        @DiscordParam(name = "mods", description = "模组，允许按成对的双字母输入") @RequestParam("mods") @Nullable modStr: String?,
        @DiscordParam(name = "stable", description = "看稳定版榜单") @RequestParam("stable") @Nullable stable: Boolean?
    ): ResponseEntity<ByteArray> {
        return getImageOrThrow(bid, "leaderboard", "谱面榜单") {
            val beatmap = beatmapApiService.getBeatmapFromAnyID(IDType.BeatmapID, bid)

            if (! beatmap.hasLeaderBoard) {
                throw TipsRuntimeException(NoSuchElementException.Leaderboard())
            }

            val mode = modeStr.toOsuMode(OsuMode.OSU).takeIfConvertable(beatmap)

            val mods = modStr.toLazerMods()

            val legacy = stable == true

            calculateApiService.applyStarToBeatmap(beatmap, mode, mods)

            val scores = scoreApiService.getLeaderBoardScore(
                bindUser = null,
                bid = bid,
                mode = mode,
                mods = mods,
                type = LeaderBoardType.GLOBAL,
                legacy = legacy
            )

            beatmapApiService.applyBeatmapExtendForSameScore(scores, beatmap)
            calculateApiService.applyPPToScoresWithSameBeatmap(scores)

            scores.forEachIndexed { i, score ->
                score.ranking = i + 1
            }

            // 谱面卡直接传 beatmap，这里给它所属的谱面集挂上别名
            beatmapApiService.applyAlias(beatmap)

            val body = mapOf(
                "beatmap" to beatmap,
                "scores" to scores,
                "start" to (scores.firstOrNull()?.ranking ?: 1),
                "is_legacy" to legacy
            )

            imageService.getPanel(body, "A3")
        }
    }
    /**
     * 获取玩家信息 (I)
     *
     * @param uid     玩家编号
     * @param name    玩家名称
     * @param modeStr 游戏模式
     * @return 玩家信息图片
     */
    @GetMapping(value = ["info"]) @DiscordParam(name = "i", description = "获取玩家信息") fun getPlayerInfo(
        @DiscordParam(name = "uid", description = "玩家编号") @RequestParam("uid") @Nullable uid: Long?,
        @DiscordParam(name = "name", description = "玩家名称") @RequestParam("name") @Nullable name: String?,
        @DiscordParam(name = "mode", description = "游戏模式") @RequestParam("mode") @Nullable modeStr: String?,
        @DiscordParam(name = "day", description = "回溯天数") @RequestParam("day") @Nullable day: Long?
    ): ResponseEntity<ByteArray> {
        val user = getPlayerInfoJson(uid, name, modeStr)
        val mode = modeStr.toOsuMode(user.mode)

        val bests = scoreApiService.getBestScores(user, mode)

        val historyUser = infoDao.getHistoryUser(user, (day ?: 1L).days)

        val param = InfoService.InfoParam(user, bests, mode, historyUser, false, 3)

        val image = imageService.getPanel(param.toMap(), "D3")

        val extension = image.getImageExtension()

        return ResponseEntity(
            image, getImageHeader(
                "${user.userID}-info$extension", image.size
            ), HttpStatus.OK
        )
    }

    /**
     * 获取谱师信息 (IM)
     *
     * @param id 玩家编号
     * @param name 玩家名称
     * @return 谱师信息图片
     */
    @GetMapping(value = ["info/mapper"]) @DiscordParam(name = "im", description = "获取谱师信息") fun getMapperInfo(
        @DiscordParam(name = "uid", description = "玩家编号") @RequestParam("uid") @Nullable id: Long?,
        @DiscordParam(name = "name", description = "玩家名称") @RequestParam("name") @Nullable name: String?
    ): ResponseEntity<ByteArray> {
        val user = if (id == null && name.isNullOrBlank()) {
            throw TipsRuntimeException(NoSuchElementException.Player())
        } else if (id != null) {
            userApiService.getOsuUser(id)
        } else {
            userApiService.getOsuUser(name ?: throw TipsRuntimeException(NoSuchElementException.Player()))
        }

        val userID = user.userID

        return getImageOrThrow(userID, "mapper", "获取谱师信息") {

            val query = mapOf(
                "q" to "creator=${userID}", "sort" to "ranked_desc", "s" to "any", "page" to 1
            )

            val async = AsyncMethodExecutor.awaitPair(
                { beatmapApiService.searchBeatmapsetParallel(query) },
                { userApiService.getUserRecentActivity(userID).filterIsMapping().squash() },
            )

            val sets = async.first.beatmapsets

            beatmapApiService.applyBeatmapsetExtend(sets)

            val relatedSets = sets.asSequence()

            val activity = async.second

            val param = IMapperService.IMapperParam(
                user, relatedSets, activity
            )

            return@getImageOrThrow imageService.getPanel(IMapperService.getIMapperV2(param), "M2")
        }
    }

    /**
     * 查询提名信息 (N)
     *
     * @param sid 谱面集编号
     * @param bid 谱面编号
     * @return 提名信息图片
     */
    @GetMapping(value = ["map/nomination"]) @DiscordParam(name = "n", description = "查询提名信息")
    @Throws(TipsRuntimeException::class) fun getNomination(
        @DiscordParam(name = "sid", description = "谱面集编号") @RequestParam("sid") @Nullable sid: Long?,
        @DiscordParam(name = "bid", description = "谱面编号") @RequestParam("bid") @Nullable bid: Long?
    ): ResponseEntity<ByteArray> {
        val (beatmapset, discussion) = runCatching {
            val beatmapset = if (sid == null) {
                if (bid == null) {
                    throw IllegalArgumentException.WrongException.BeatmapID()
                } else {
                    beatmapApiService.getBeatmapsetAndTopBeatmapFromAnyID(IDType.BeatmapID, bid).first
                }
            } else {
                beatmapApiService.getBeatmapsetAndTopBeatmapFromAnyID(IDType.BeatmapID, bid).first
            }
            val discussion = discussionApiService.getBeatmapsetDiscussion(beatmapset.beatmapsetID)
            beatmapset to discussion
        }.onFailure { e ->
            throw TipsRuntimeException(e.message)
        }.getOrThrow()

        return getImageOrThrow(beatmapset.beatmapsetID, "nomination", "查询提名信息") {
            beatmapset.creatorData?.let {
                try {
                    beatmapset.creatorData = userApiService.getOsuUser(it.userID, it.mode)
                } catch (_: Exception) {

                }
            }

            beatmapset.beatmaps!!.forEach { beatmapApiService.extendBeatmapTag(it) }

            val diffs = beatmapset.beatmaps!!.associate { it.beatmapID to it.difficultyName }
            discussion.addDifficulty4DiscussionDetails(diffs)

            val param = NominationService.getParam(beatmapset, discussion)

            // 谱面集卡直接传 beatmapset，没有成绩可以带别名
            beatmapApiService.applyAlias(beatmapset)

            return@getImageOrThrow imageService.getPanel(param.toMap(), "N")
        }
    }

    /**
     * 获取比赛结果文件 (CA)
     *
     * @return 比赛结果文件
     */
    @GetMapping(value = ["match/rating/csv"]) @DiscordParam(name = "ca", description = "获取比赛结果")
    @Throws(TipsRuntimeException::class) fun getCsvRating(
        @DiscordParam(name = "match", description = "比赛编号（逗号分隔）") @RequestParam("match") @Nullable matchIDs: String?
    ): ResponseEntity<ByteArray> {
        try {
            val sb = StringBuilder()
            val ids = CsvMatchService.parseDataString(matchIDs)

            if (ids == null) {
                throw TipsRuntimeException("请输入对局！")
            } else if (ids.size == 1) {
                CsvMatchService.parseCRA(
                    sb, ids.first(), matchApiService, beatmapApiService, calculateApiService
                )
            } else {
                CsvMatchService.parseCRAs(
                    sb, ids, matchApiService, beatmapApiService, calculateApiService
                )
            }

            val data = sb.toString().toByteArray()

            return ResponseEntity(
                data, getByteHeader(ids.first().toString() + "-csvrating.csv", data.size), HttpStatus.OK
            )
        } catch (e: Exception) {
            log.error("比赛结果：API 异常", e)
            throw TipsRuntimeException("比赛结果：API 异常")
        }
    }


    //======================  以下是跨域调用 osu!API 的部分，可获取到各种原始 JSON  ===================================
    /**
     * 获取玩家信息的 OsuUser JSON，即原 uui
     *
     * @param uid     玩家编号
     * @param name    玩家名称
     * @param modeStr 玩家模组
     * @return OsuUser JSON
     */
    @GetMapping(value = ["info/json"]) fun getPlayerInfoJson(
        @RequestParam("uid") @Nullable uid: Long?,
        @RequestParam("name") @Nullable name: String?,
        @RequestParam("mode") @Nullable modeStr: String?
    ): OsuUser {
        val mode = modeStr.toOsuMode()
        return if (uid != null) {
            userApiService.getOsuUser(uid, mode)
        } else if (name.isNullOrBlank().not()) {
            userApiService.getOsuUser(name, mode)
        } else {
            userApiService.getOsuUser(17064371L, mode)
        }
    }

    /**
     * 获取谱面信息的 BeatMap JSON
     *
     * @param bid 谱面编号
     * @return BeatMap JSON
     */
    @GetMapping(value = ["map/json"]) fun getBeatmapInfoJson(
        @RequestParam("bid") @Nullable bid: Long?
    ): Beatmap {
        return if (bid != null) {
            beatmapApiService.getBeatmap(bid)
        } else {
            Beatmap()
        }
    }

    /**
     * 获取谱面的附加信息 Attribute JSON
     *
     * @param bid  谱面编号
     * @param mods 模组字符串，通过逗号分隔
     * @param mode 游戏模式，默认为谱面自己的
     * @return BeatMap JSON
     */
    @GetMapping(value = ["attr/json"]) fun getDifficultyAttributes(
        @RequestParam("bid") @Nullable bid: Long?,
        @RequestParam("mods") @Nullable mods: String?,
        @RequestParam("mode") @Nullable mode: String?
    ): BeatmapDifficultyAttributes {
        return if (bid != null) {
            beatmapApiService.getAttributes(
                bid, mode.toOsuMode(), mods.toLazerMods()
            )
        } else {
            BeatmapDifficultyAttributes()
        }
    }

    /**
     * 获取 BP 信息的 JSON
     *
     * @param uid     玩家编号
     * @param name    玩家名称
     * @param modeStr 玩家模组
     * @param start   !bp 45-55 或 !bp 45 里的 45
     * @param end     !bp 45-55 里的 55
     * @return OsuUser JSON
     */
    @GetMapping(value = ["bp/json"]) fun getBPJson(
        @RequestParam("uid") @Nullable uid: Long?,
        @RequestParam("name") @Nullable name: String?,
        @RequestParam("mode") @Nullable modeStr: String?,
        @RequestParam("start") @Nullable start: Long?,
        @RequestParam("end") @Nullable end: Long?
    ): List<LazerScore> {
        val mode = modeStr.toOsuMode()

        val offset = parseRange2Offset(start?.toInt(), end?.toInt())
        val limit = parseRange2Limit(start?.toInt(), end?.toInt())

        if (uid != null) {
            return scoreApiService.getBestScores(uid, mode, offset, limit)
        } else if (name.isNullOrBlank().not()) {
            val user = userApiService.getOsuUser(name, mode)
            return scoreApiService.getBestScores(user, offset, limit)
        } else {
            return scoreApiService.getBestScores(7003013L, OsuMode.DEFAULT, offset, limit)
        }
    }

    /**
     * 获取成绩信息的 JSON
     *
     * @param uid      玩家编号
     * @param name     玩家名称
     * @param modeStr  游戏模式
     * @param start    !bp 45-55 或 !bp 45 里的 45
     * @param end      !bp 45-55 里的 55
     * @param isPass 是否通过，默认通过（真）
     * @return List<Score> JSON
    </Score> */
    @GetMapping(value = ["score/json"]) fun getScoreJson(
        @RequestParam("uid") @Nullable uid: Long?,
        @RequestParam("name") @Nullable name: String?,
        @RequestParam("mode") @Nullable modeStr: String?,
        @RequestParam("start") @Nullable start: Long?,
        @RequestParam("end") @Nullable end: Long?,
        @RequestParam("isPassed") @Nullable isPass: Boolean? = true
    ): List<LazerScore> {
        val mode = modeStr.toOsuMode()

        val offset = parseRange2Offset(start?.toInt(), end?.toInt())
        val limit = parseRange2Limit(start?.toInt(), end?.toInt())

        if (uid != null) {
            return scoreApiService.getScore(uid, mode, offset, limit, isPass)
        } else if (name.isNullOrBlank().not()) {
            val user = userApiService.getOsuUser(name, mode)
            return scoreApiService.getScore(user.userID, mode, offset, limit, isPass)
        } else {
            return scoreApiService.getScore(7003013L, OsuMode.DEFAULT, offset, limit, isPass)
        }
    }

    /**
     * 登录, 向 bot 发送 !login 获得验证码, 验证码不区分大小写, 1分钟过期
     *
     * @param code 验证码
     */
    @GetMapping(value = ["login"]) fun doLogin(@RequestParam("code") code: String): OsuUser {
        val u = LoginService.LOGIN_USER_MAP.getOrDefault(code.uppercase(Locale.getDefault()), null)
        if (u != null) {
            LoginService.LOGIN_USER_MAP.remove(code.uppercase(Locale.getDefault()))
            return userApiService.getOsuUser(u.uid)
        }
        throw TipsRuntimeException("已过期或者不存在")
    }

    /**
     * 用于使用 go-cq http 发送文件的下载接口
     *
     * @param key file key
     * @return file
     */
    @GetMapping("file/{key}") fun downloadFile(@PathVariable("key") key: String?): ResponseEntity<ByteArray> {
        if (key.isNullOrBlank()) throw TipsRuntimeException("链接不存在")
        val data = QQMsgUtil.getFileData(key) ?: throw TipsRuntimeException("文件不存在")

        val headers = HttpHeaders()
        headers.contentDisposition = ContentDisposition.inline().filename(data.name).build()
        headers.contentType = MediaType.APPLICATION_OCTET_STREAM
        headers.contentLength = data.bytes.capacity().toLong()
        return ResponseEntity(data.bytes.array(), headers, HttpStatus.OK)
    }

    @GetMapping("log-level") fun setLoggerLever(
        @RequestParam("l") level: String?, @RequestParam("package") @Nullable packageName: String?
    ): String {
        val l = Level.toLevel(level, Level.INFO)
        if (packageName == null) {
            (LoggerFactory.getILoggerFactory() as LoggerContext).getLogger("com.now.nowbot").level = l
        } else {
            (LoggerFactory.getILoggerFactory() as LoggerContext).getLogger(packageName).level = l
        }
        log.trace("trace")
        log.debug("debug")
        log.info("info")
        log.warn("warn")
        log.error("error")

        return "ok - " + l.levelStr
    }

    @GetMapping(value = ["skill4"]) fun getSkill4(
        @RequestParam("beatmap_id") beatmapID: Long
    ): String {

        val file = beatmapApiService.getBeatmapFileString(beatmapID)

        val f = OsuFile(file!!).getMania()

        val skill = SkillMania(f)

        return JacksonUtil.toJson(skill)
    }

    @GetMapping(value = ["skill6"]) fun getSkill6(
        @RequestParam("beatmap_id") beatmapID: Long
    ): String {

        val file = beatmapApiService.getBeatmapFileString(beatmapID)

        val f = OsuFile(file!!).getMania()

        val skill = SkillMania6(f)

        return JacksonUtil.toJson(skill)
    }

    companion object {
        private val log: Logger = LoggerFactory.getLogger(BotWebApi::class.java)

        private fun getImageHeader(name: String, length: Int): HttpHeaders {
            return getImageHeader(name, length.toLong())
        }

        private fun getByteHeader(name: String, length: Int): HttpHeaders {
            return getByteHeader(name, length.toLong())
        }

        private fun getImageHeader(name: String, length: Long): HttpHeaders {
            val headers = HttpHeaders()
            headers.contentDisposition = ContentDisposition.inline().filename(name).build()
            headers.contentLength = length
            headers.contentType = MediaType.IMAGE_JPEG
            return headers
        }

        private fun getByteHeader(name: String, length: Long): HttpHeaders {
            val headers = HttpHeaders()
            headers.contentDisposition = ContentDisposition.inline().filename(name).build()
            headers.contentLength = length
            headers.contentType = MediaType.APPLICATION_OCTET_STREAM
            return headers
        }

        /**
         * 包装错误
         */
        fun getImageOrThrow(
            identifier: Any = "id",
            name: String = "name",
            chinese: String = "功能",
            getImageFn: () -> ByteArray = {
                byteArrayOf()
            },
        ): ResponseEntity<ByteArray> {
            try {
                val image = getImageFn()

                val extension = image.getImageExtension()

                return ResponseEntity(
                    image, getImageHeader("${identifier}-${name}$extension", image.size), HttpStatus.OK
                )
            } catch (e: RuntimeException) {
                log.error("${chinese}：运行时异常", e.message)
                throw e
            } catch (e: Exception) {
                log.error("${chinese}：异常", e)
                throw TipsRuntimeException("${chinese}：异常\n${e.message}")
            }
        }

    }
}

