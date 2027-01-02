package com.now.nowbot.service.messageServiceImpl

import com.now.nowbot.dao.BindDao
import com.now.nowbot.dao.ScoreDao
import com.now.nowbot.dao.ServiceCallStatisticsDao
import com.now.nowbot.entity.ScoreVSProjection
import com.now.nowbot.entity.ServiceCallStatistic
import com.now.nowbot.model.calculate.FullCalculatePerformance
import com.now.nowbot.model.enums.OsuMode
import com.now.nowbot.model.enums.OsuMode.Companion.takeIfConvertable
import com.now.nowbot.model.enums.OsuMode.Companion.toOsuMode
import com.now.nowbot.model.osu.Beatmap
import com.now.nowbot.model.osu.Covers.Companion.CoverType
import com.now.nowbot.model.osu.LazerMod
import com.now.nowbot.model.osu.LazerMod.Companion.filterMod
import com.now.nowbot.model.osu.LazerMod.Companion.toAcronyms
import com.now.nowbot.model.osu.LazerScore
import com.now.nowbot.model.osu.OsuUser
import com.now.nowbot.qq.event.MessageEvent
import com.now.nowbot.qq.interactions.ButtonActionType
import com.now.nowbot.qq.interactions.ButtonStyle
import com.now.nowbot.qq.interactions.keyboardMessage
import com.now.nowbot.qq.message.MessageChain
import com.now.nowbot.qq.message.TextMessage
import com.now.nowbot.qq.tencent.TencentMessageService
import com.now.nowbot.service.ImageService
import com.now.nowbot.service.MessageService
import com.now.nowbot.service.messageServiceImpl.UUPRService.Companion.getUUScore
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
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import java.time.LocalDateTime
import java.util.regex.Matcher

@Service("SCORE_VS")
class ScoreVSService(
    private val scoreApiService: OsuScoreApiService,
    private val userApiService: OsuUserApiService,
    private val beatmapApiService: OsuBeatmapApiService,
    private val calculateApiService: OsuCalculateApiService,
    private val scoreDao: ScoreDao,
    private val imageService: ImageService,
    private val commandUtil: CommandUtil,
    private val bindDao: BindDao,
    private val serviceCallStatisticsDao: ServiceCallStatisticsDao,
) : MessageService<ScoreVSService.ScoreVSParam>, TencentMessageService<ScoreVSService.ScoreVSParam> {

    data class ScoreVSParam(
        val me: OsuUser,
        val my: LazerScore,
        val other: OsuUser?,
        val others: LazerScore?,
        val beatmap: Beatmap,
        val mode: OsuMode,
        val mods: List<LazerMod>,
        val isRecordCallStatistics: Boolean = true,
    )

    /**
     * 传给 panel_W（两人成绩对比）的数据。
     *
     * [myAttributes] / [othersAttributes] 对应 panel_W 的
     * `my_attributes` / `others_attributes`，与 panel_E5 的 `attributes` 相同。
     */
    internal data class ScoreVSData(
        val me: OsuUser,
        val my: LazerScore,
        val other: OsuUser,
        val others: LazerScore,
        val beatmap: Beatmap,
        val myProgress: Double = 1.0,
        val othersProgress: Double = 1.0,
        val myAttributes: FullCalculatePerformance? = null,
        val othersAttributes: FullCalculatePerformance? = null,
    ) {
        fun toMap(): Map<String, Any?> {
            return mapOf(
                "me" to me,
                "my" to my,
                "other" to other,
                "others" to others,
                "beatmap" to beatmap,
                "my_progress" to myProgress,
                "others_progress" to othersProgress,
                "my_attributes" to myAttributes,
                "others_attributes" to othersAttributes,
            )
        }
    }

    private data class VSScore(
        val score: LazerScore,
        val beatmap: Beatmap,
        val mode: OsuMode,
        val mods: List<LazerMod>,
    )

    private data class VSSide(
        val user: OsuUser,
        val score: LazerScore,
    )

    override fun isHandle(event: MessageEvent, messageText: String): Boolean {
        return Instruction.SCORE_VS.matcher(messageText).find()
    }

    override fun beforeHandle(
        event: MessageEvent,
        messageText: String,
        data: MessageService.DataValue<ScoreVSParam>
    ): Boolean {
        val m = Instruction.SCORE_VS.matcher(messageText)

        if (!m.find()) {
            return false
        }

        data.value = getParam(event, m)

        return true
    }

    override fun accept(event: MessageEvent, messageText: String): ScoreVSParam? {
        val m = OfficialInstruction.SCORE_VS.matcher(messageText)

        if (!m.find()) {
            return null
        }

        return getParam(event, m)
    }

    private fun ScoreVSParam.rebuildQuery(): String {
        val sb = StringBuilder()

        sb.append(":${this.mode.safeModeValue}")
        sb.append(' ').append(this.beatmap.beatmapID)

        if (this.mods.isNotEmpty()) {
            sb.append(' ').append("+${this.mods.toAcronyms()}")
        }

        return sb.toString()
    }

    override fun reply(event: MessageEvent, param: ScoreVSParam): MessageChain? {
        val result = param.getMessageChain()

        val query = param.rebuildQuery()

        result.addMessage(keyboardMessage {
            row {
                button("\u2139\uFE0F谱面信息", "/m $query", style = ButtonStyle.GREY, enter = true)
                button("\uD83C\uDFC6谱面排行", "/l $query", style = ButtonStyle.GREY, enter = true)
            }

            row {
                button("\uD83C\uDFE0谱面主页",
                    data = "https://osu.ppy.sh/b/${param.beatmap.beatmapID}",
                    actionType = ButtonActionType.LINK,
                    tips = "当前客户端不支持打开链接"
                )
            }

            row {
                button("\uD83D\uDD16我的成绩", "/s $query", enter = true)
                button("\uD83C\uDD9A对比成绩", "/vs e=${param.others?.scoreID ?: param.my.scoreID}", enter = true)
            }
        })

        return result
    }

    override fun handleMessage(
        event: MessageEvent,
        param: ScoreVSParam
    ): ServiceCallStatistic? {
        val message = param.getMessageChain()

        try {
            event.replyAsync(message)
        } catch (e: Exception) {
            log.error("成绩对比：发送失败", e)
            throw IllegalStateException.Send("成绩对比")
        }

        return ServiceCallStatistic.builds(
            event,
            beatmapIDs = if (param.isRecordCallStatistics) listOf(param.beatmap.beatmapID) else null,
            userIDs = listOfNotNull(param.me.userID, param.other?.userID).distinct(),
            modes = listOf(param.mode),
        )
    }

    private fun ScoreVSParam.getMessageChain(): MessageChain {
        if (other == null || others == null) {
            return try {
                val e5Param = ScorePRService.getE5Param(
                    me,
                    null,
                    my,
                    "VS",
                    beatmapApiService,
                    calculateApiService,
                )
                MessageChain(imageService.getPanel(e5Param.toMap(), "E5"))
            } catch (e: NetworkException) {
                log.info("成绩比较：单成绩渲染失败，回退到文字成绩（{}）", e.code)
                getUUSingleMessageChain()
            } catch (e: Exception) {
                log.error("成绩比较：单成绩渲染失败，回退到文字成绩：", e)
                getUUSingleMessageChain()
            }
        }

        return try {
            MessageChain(imageService.getPanel(toScoreVSData().toMap(), "W"))
        } catch (e: NetworkException) {
            log.info("成绩比较：渲染失败，回退到文字成绩（{}）", e.code)
            getUUMessageChain()
        } catch (e: Exception) {
            log.error("成绩比较：渲染失败，回退到文字成绩：", e)
            getUUMessageChain()
        }
    }

    private fun ScoreVSParam.toScoreVSData(): ScoreVSData {
        val otherUser = requireNotNull(other)
        val otherScore = requireNotNull(others)
        val scores = if (my === otherScore) listOf(my) else listOf(my, otherScore)

        // 与 ScoreService 一致：先补谱面，再按 Mod 调整谱面参数、星数和 PP。
        beatmapApiService.applyBeatmapExtendForSameScore(scores, beatmap)
        beatmapApiService.applyAlias(scores)

        val myAttributes = prepareScoreForPanel(my)
        val othersAttributes = if (otherScore === my) myAttributes else prepareScoreForPanel(otherScore)
        val myProgress = beatmapApiService.getPlayPercentage(my)
        val othersProgress = beatmapApiService.getPlayPercentage(otherScore)

        return ScoreVSData(
            me = me,
            my = my,
            other = otherUser,
            others = otherScore,
            beatmap = my.beatmap,
            myProgress = myProgress,
            othersProgress = othersProgress,
            myAttributes = myAttributes,
            othersAttributes = othersAttributes,
        )
    }

    private fun prepareScoreForPanel(score: LazerScore): FullCalculatePerformance? {
        BeatmapUtil.applyBeatmapChanges(score)
        calculateApiService.applyStarToScore(score)
        calculateApiService.applyPPToScore(score)
        return calculateApiService.getScoreStatisticsWithFullAndPerfectPP(score)
    }

    private fun ScoreVSParam.getUUMessageChain(): MessageChain {
        val otherUser = other ?: return getUUSingleMessageChain()
        val otherScore = others ?: return getUUSingleMessageChain()
        val myChain = getUUScore(me, my, scoreApiService.getCover(my, CoverType.COVER))
        val otherChain = getUUScore(otherUser, otherScore, scoreApiService.getCover(otherScore, CoverType.COVER))

        return MessageChain(
            buildList {
                addAll(myChain.messageList)
                add(TextMessage("\n\n"))
                addAll(otherChain.messageList)
            }
        )
    }

    private fun ScoreVSParam.getUUSingleMessageChain(): MessageChain {
        return getUUScore(me, my, scoreApiService.getCover(my, CoverType.COVER))
    }

    private fun getParam(event: MessageEvent, matcher: Matcher): ScoreVSParam {
        val any: String = matcher.group(FLAG_ANY) ?: ""

        val pipeline = StripPipeline(any)
            .apply(ScoreQueryExtractor)
            .apply(OsuModeExtractor)
            .apply(LazerModExtractor)
            .apply(BeatmapIDExtractor)
            .apply(BeatmapsetIDExtractor)
            .apply(UserIDExtractor)
            .apply(QQExtractor)
            .apply(ScoreClassifierExtractor)
            .trim()

        val context = pipeline.context
        val query = context.scoreQuery

        restoreColonSeparatedNames(context)

        val senderUserID = getSelfUserID(event)
        val contextMods = commandUtil.getMods(context)

        // 显式给出了谱面时，优先按显式谱面查询；没有对手时再用单成绩兜底确定对手。
        // 必须在解析玩家之前处理：成绩编号本身就带有所属玩家，发送者未绑定时也应该能用。
        val explicit = try {
            commandUtil.getExplicitBeatmap(context)
        } catch (e: Exception) {
            log.warn("成绩比较：显式谱面获取失败，尝试使用单成绩兜底：{}", e.message)
            null
        }

        if (explicit != null) {
            val (beatmap, selectedScore) = explicit
            // 只给了成绩编号、没有指定任何玩家，且发送者未绑定时，
            // 用成绩所属玩家作为唯一玩家渲染单成绩，不再要求发送者先绑定。
            val scoreOwner = selectedScore?.userID
            val scoreOwnerAsMe = scoreOwner != null && senderUserID == null && !hasExplicitUserArgument(event, context)
            val meID: Long
            val otherID: Long?

            if (scoreOwnerAsMe) {
                meID = scoreOwner
                otherID = null
            } else {
                val users = resolveUserIDs(event, context)
                meID = users.first
                otherID = users.second
            }
            val mode = if (selectedScore != null && !context.exists(ExtractType.MODE)) {
                selectedScore.mode.takeIfConvertable(beatmap)
            } else {
                commandUtil.getMode(context, event, meID).takeIfConvertable(beatmap)
            }
            val mods =
                if (query == null && selectedScore != null && contextMods.isEmpty()) selectedScore.mods else contextMods
            // 本次指令显式指定了 Mod 时，即使有 scoreID 对应的成绩，也要按 Mod 重新取一遍。
            val knownScore = selectedScore?.takeIf {
                contextMods.isEmpty() && it.mode == mode && it.mods == mods
            }
            val opponentID = otherID
                ?: if (scoreOwnerAsMe) {
                    null
                } else {
                    selectedScore?.userID
                        ?: getLastVSScoreFallback(event)?.score?.userID
                        ?: getLastProjection(event)?.uid
                }

            return if (opponentID != null) {
                buildParam(
                    meID,
                    opponentID,
                    beatmap,
                    mode,
                    mods,
                    knownScore,
                    senderUserID,
                    allowSingleFallback = contextMods.isEmpty(),
                    query = query,
                )
            } else {
                buildSingleParam(meID, beatmap, mode, mods, knownScore, senderUserID, query)
            }
        }

        val (meID, otherID) = resolveUserIDs(event, context)

        // 没有显式谱面：优先使用上一次单成绩的 scoreID；没有时再使用上一次可用的单成绩 view。
        val fallback = getLastVSScoreFallback(event)

        if (fallback != null) {
            val mode = if (context.exists(ExtractType.MODE)) {
                commandUtil.getMode(context, event, meID).takeIfConvertable(fallback.beatmap)
            } else {
                fallback.mode
            }
            // 只有本次 VS 指令显式指定的 Mod 才参与筛选；不要继承上一次单成绩的 Mod，
            // 否则很容易因为对方用了一个自己没有打过的 Mod 而匹配不到自己的成绩。
            val mods = contextMods
            // 本次指令显式指定了 Mod 时，即使对手来自 scoreID，也要按该 Mod 重新获取成绩。
            val knownScore = fallback.score.takeIf {
                contextMods.isEmpty() && it.mode == mode && it.mods == mods
            }
            val opponentID = otherID ?: fallback.score.userID.takeIf { it > 0 }

            return if (opponentID != null) {
                buildParam(
                    meID,
                    opponentID,
                    fallback.beatmap,
                    mode,
                    mods,
                    knownScore,
                    senderUserID,
                    allowSingleFallback = contextMods.isEmpty(),
                    query = query,
                )
            } else {
                buildSingleParam(meID, fallback.beatmap, mode, mods, knownScore, senderUserID, query)
            }
        }

        // 最后保留旧兜底：DAO 记录的上一次谱面，或者玩家的最近成绩。
        // 这里已经解析过玩家，把结果写回 USER_ID，避免 getBeatmap 再按残留文本查一次名字。
        context.extracted[ExtractType.USER_ID.name] = mutableListOf(meID.toString())

        val beatmap = getBeatmap(event, context)
        val mode = commandUtil.getMode(context, event, meID).takeIfConvertable(beatmap)
        val opponentID = otherID

        return if (opponentID != null) {
            buildParam(
                meID,
                opponentID,
                beatmap,
                mode,
                contextMods,
                senderUserID = senderUserID,
                allowSingleFallback = contextMods.isEmpty(),
                query = query,
            )
        } else {
            buildSingleParam(meID, beatmap, mode, contextMods, senderUserID = senderUserID, query = query)
        }
    }

    private fun buildParam(
        meID: Long,
        otherID: Long,
        beatmap: Beatmap,
        mode: OsuMode,
        mods: List<LazerMod>,
        knownScore: LazerScore? = null,
        senderUserID: Long? = null,
        allowSingleFallback: Boolean,
        query: ScoreQuery?,
    ): ScoreVSParam {
        val (meResult, otherResult) = AsyncMethodExecutor.awaitPair(
            { runCatching { fetchVSSide(meID, beatmap, mode, mods, knownScore, senderUserID, query) } },
            { runCatching { fetchVSSide(otherID, beatmap, mode, mods, knownScore, senderUserID, query) } },
        )

        val meSide = meResult.getOrNull()
        val otherSide = otherResult.getOrNull()

        if (meSide != null && otherSide != null) {
            return ScoreVSParam(
                meSide.user,
                meSide.score,
                otherSide.user,
                otherSide.score,
                beatmap,
                mode,
                mods,
            )
        }

        // 我方（第一个玩家）没有成绩时直接抛出找不到成绩的错误，不能拿对方的成绩退回单成绩模式。
        if (meSide == null) {
            throw (meResult.exceptionOrNull() ?: NoSuchElementException.BeatmapScore(beatmap.previewName))
        }

        if (query != null || !allowSingleFallback) {
            throw (otherResult.exceptionOrNull() ?: NoSuchElementException.BeatmapScore(beatmap.previewName))
        }

//        log.warn(
//            "成绩比较：无法获取双方成绩，尝试退回单成绩。我方={}，对方={}",
//            meResult.exceptionOrNull()?.message,
//            otherResult.exceptionOrNull()?.message,
//        )

        return ScoreVSParam(
            meSide.user,
            meSide.score,
            null,
            null,
            beatmap,
            mode,
            mods,
        )
    }

    private fun buildSingleParam(
        userID: Long,
        beatmap: Beatmap,
        mode: OsuMode,
        mods: List<LazerMod>,
        knownScore: LazerScore? = null,
        senderUserID: Long? = null,
        query: ScoreQuery?,
    ): ScoreVSParam {
        val side = try {
            fetchVSSide(userID, beatmap, mode, mods, knownScore, senderUserID, query)
        } catch (e: Exception) {
            log.warn("成绩比较：无法获取单成绩：{}", e.message)
            throw e
        }

        return ScoreVSParam(side.user, side.score, null, null, beatmap, mode, mods)
    }

    private fun fetchVSSide(
        userID: Long,
        beatmap: Beatmap,
        mode: OsuMode,
        mods: List<LazerMod>,
        knownScore: LazerScore?,
        senderUserID: Long?,
        query: ScoreQuery?,
    ): VSSide {
        val user = userApiService.getOsuUser(userID, mode)
        val score = if (query == null && knownScore?.userID == userID) {
            knownScore
        } else {
            getScore(userID, beatmap, mode, mods, user.username, senderUserID, query)
        }
        return VSSide(user, score)
    }

    /**
     * 解析指令中的谱面。没有可用的 bid，或者谱面无法获取时，
     * 回退到 DAO 记录的上一次查询谱面。
     */
    private fun getBeatmap(event: MessageEvent, context: StripContext): Beatmap {
        val original: Exception

        try {
            return commandUtil.getBeatmap(context, event).first
        } catch (e: Exception) {
            original = e
            // log.warn("成绩比较：获取谱面失败，尝试回退到上一次查询的谱面：{}", e.message)
        }

        val lastBeatmapID = getLastBeatmapID(event) ?: throw original

        return try {
            beatmapApiService.getBeatmap(lastBeatmapID)
        } catch (e: Exception) {
            log.warn("成绩比较：回退谱面 {} 获取失败", lastBeatmapID, e)
            throw NoSuchElementException.Beatmap(lastBeatmapID)
        }
    }

    private fun getLastProjection(event: MessageEvent): ScoreVSProjection? {
        return serviceCallStatisticsDao.getLastProjection(
            event,
            name = "SCORE",
            from = LocalDateTime.now().minusMinutes(2L)
        ) ?: serviceCallStatisticsDao.getLastProjection(event)
    }

    private fun getLastBeatmapID(event: MessageEvent): Long? {
        return getLastProjection(event)?.bid
    }

    private fun getLastScoreID(event: MessageEvent): Long? {
        return serviceCallStatisticsDao.getLastScoreID(
            event,
            name = "SCORE",
            from = LocalDateTime.now().minusMinutes(2L)
        ) ?: serviceCallStatisticsDao.getLastScoreID(event)
    }

    private fun getScoreFromScoreID(scoreID: Long): LazerScore {
        return scoreApiService.getScore(scoreID)
    }

    /**
     * 单成绩兜底按顺序尝试两个分支：
     * 1. 优先使用上一次单成绩记录的 scoreID，通过 [getScoreFromScoreID] 直接取成绩；
     * 2. scoreID 不存在或不可用时，再使用上一次可用的单成绩投影（bid / uid / mode）取成绩。
     */
    private fun getLastVSScoreFallback(event: MessageEvent): VSScore? {
        return getVSScoreByScoreID(event) ?: getVSScoreByProjection(event)
    }

    private fun getVSScoreByScoreID(event: MessageEvent): VSScore? {
        val scoreID = getLastScoreID(event) ?: return null

        return try {
            val score = getScoreFromScoreID(scoreID)
            val beatmap = beatmapApiService.getBeatmap(score.beatmapID)
            VSScore(
                score = score,
                beatmap = beatmap,
                mode = score.mode.takeIfConvertable(beatmap),
                mods = score.mods,
            )
        } catch (e: Exception) {
            log.warn("成绩比较：通过 scoreID {} 获取单成绩失败，尝试 view 记录：{}", scoreID, e.message)
            null
        }
    }

    private fun getVSScoreByProjection(event: MessageEvent): VSScore? {
        val record = getLastProjection(event) ?: return null

        return try {
            val beatmap = beatmapApiService.getBeatmap(record.bid)
            val mode = record.mode.toOsuMode().takeIfConvertable(beatmap)
            val score = getScore(record.uid, beatmap, mode, emptyList())

            VSScore(
                score = score,
                beatmap = beatmap,
                mode = mode,
                mods = score.mods,
            )
        } catch (e: Exception) {
            log.warn("成绩比较：通过 view 记录获取单成绩失败：{}", e.message)
            null
        }
    }

    private fun getScore(
        userID: Long,
        beatmap: Beatmap,
        mode: OsuMode,
        mods: List<LazerMod>,
        username: String? = null,
        senderUserID: Long? = null,
        query: ScoreQuery? = null,
    ): LazerScore {
        fun select(scores: List<LazerScore>): LazerScore? {
            if (query == null) return scores.filterMod(mods).maxByOrNull { it.pp }
            if (scores.isEmpty()) return null
            beatmapApiService.applyBeatmapExtendForSameScore(scores, beatmap)
            calculateApiService.applyStarToScores(scores)
            calculateApiService.applyPPToScores(scores)
            return scores.filter(query::matches).maxByOrNull { it.pp }
        }

        if (beatmap.hasLeaderBoard) {
            // 与 ScoreService 一致：用成绩列表接口获取线上成绩。
            // 单成绩接口在玩家没有对应 Mod 的成绩时会直接返回 404，无法进入本地兜底。
            val online = try {
                scoreApiService.getBeatmapScores(beatmap.beatmapID, userID, mode)
            } catch (e: Exception) {
                log.warn("成绩比较：在线成绩获取失败，尝试回退本地：{}", e.message)
                emptyList()
            }

            select(online)?.let { return it }
        }

        // 无榜，或者有榜但在线没有成绩时，从数据库获取本地成绩。
        val local = scoreDao.getBeatmapScores(userID, beatmap, mode)
        val score = select(local)
            ?: throw when {
                query != null -> NoSuchElementException.PlayerBeatmapScoreFiltered(
                    beatmap.previewName,
                    username ?: userID.toString()
                )
                !beatmap.hasLeaderBoard -> NoSuchElementException.DatabaseBeatmapScore(beatmap.previewName)
                mods.isNotEmpty() && userID == senderUserID ->
                    NoSuchElementException.BeatmapScoreFiltered(beatmap.previewName)

                mods.isNotEmpty() ->
                    NoSuchElementException.PlayerBeatmapScoreFiltered(
                        beatmap.previewName,
                        username ?: userID.toString(),
                    )

                else -> NoSuchElementException.BeatmapScore(beatmap.previewName)
            }

        // 与 ScoreService 的本地成绩回退保持一致
        beatmapApiService.applyBeatmapExtendForSameScore(listOf(score), beatmap)
        beatmapApiService.applyVersion(listOf(score))

        return score
    }

    /**
     * 新版入参的玩家解析，行为与 PV（[PPMinusService]）一致。
     *
     * 只要给出两个玩家，无论是通过分隔符 / `vs` / 双 at，都取这两位玩家：
     * - 同时 at 两位玩家时，直接取这两位玩家；
     * - `玩家A, 玩家B` / `玩家A vs 玩家B` / `玩家A:玩家B` 等分隔符写法取两位玩家。
     *
     * 只给出一个玩家时，发送者自己和这个玩家比较；没有指定玩家时取发送者自己。
     */
    private fun resolveUserIDs(event: MessageEvent, context: StripContext): Pair<Long, Long?> {
        if (event.targets.size > 1) {
            return resolveQQ(event.targets[0], event) to resolveQQ(event.targets[1], event)
        }

        if (context.exists(ExtractType.USER_ID) || context.exists(ExtractType.QQ) || event.hasAt()) {
            val target = commandUtil.getUserID(context, event, onNull = { isMyself -> throwIfNotBound(isMyself) })
                ?: throw NoSuchElementException.Player()

            val self = getSelfUserID(event)
            return if (self != null) self to target else target to null
        }

        val text = context.separatedText.trim()

        if (text.isEmpty()) {
            val self = getSelfUserID(event) ?: throwIfNotBound(true)
            return self to null
        }

        val names = splitNames(text)

        if (names.size >= 2) {
            val first = resolveName(event, names[0])
            val second = resolveName(event, names[1])

            // 两个名字已经消费掉，剩下的残留内容不再参与解析
            context.reset("")
            return first to second
        }

        val target = commandUtil.getUserID(context, event, onNull = { isMyself -> throwIfNotBound(isMyself) })
            ?: throw NoSuchElementException.Player()

        val self = getSelfUserID(event)
        return if (self != null) self to target else target to null
    }

    /**
     * 指令里是否显式给出了玩家（@、userid、qq 或玩家名）。
     * 仅给出了谱面 / 成绩编号时返回 false。
     */
    private fun hasExplicitUserArgument(event: MessageEvent, context: StripContext): Boolean {
        return event.targets.isNotEmpty() ||
            context.exists(ExtractType.USER_ID) ||
            context.exists(ExtractType.QQ) ||
            context.separatedText.isNotBlank()
    }

    /**
     * `REGEX_SEPARATOR_NO_SPACE` 里的 `:` / `：` 也是双人分隔符，但 OsuModeExtractor 会先把
     * `Alice:Bob` 里的 `:Bob` 当成模式。这里把「紧贴玩家名、且值不是合法模式」的冒号参数还原
     * 成名字分隔符，这样 `!scvs Alice:Bob 12345` 仍然可以按两位玩家处理。
     */
    private fun restoreColonSeparatedNames(context: StripContext) {
        val modes = context[ExtractType.MODE]
        if (modes.size != 1) return

        val value = modes.single()
        if (value.toOsuMode() != OsuMode.DEFAULT) return

        val pattern = Regex("(\\S)[:：]\\s*${Regex.escape(value)}(?=\\s|$)")
        if (!pattern.containsMatchIn(context.rawText)) return

        context.extracted.remove(ExtractType.MODE.name)
        context.reset(context.text.trimEnd() + ": " + value)
    }

    private fun splitNames(text: String): List<String> {
        val vs = text.split(Regex("\\s+vs\\.?\\s+", RegexOption.IGNORE_CASE), limit = 2)
            .map { it.trim() }
            .filter { it.isNotEmpty() }

        if (vs.size == 2) return vs

        return text.split(REGEX_SEPARATOR_NO_SPACE)
            .map { it.trim() }
            .filter { it.isNotEmpty() }
    }

    private fun resolveName(event: MessageEvent, name: String): Long {
        val ctx = StripContext(name)
        return commandUtil.getUserID(ctx, event, onNull = { isMyself -> throwIfNotBound(isMyself) })
            ?: throw NoSuchElementException.Player()
    }

    private fun getSelfUserID(event: MessageEvent): Long? {
        return bindDao.getBindFromQQOrNull(event.sender.contactID)?.userID
    }

    private fun resolveQQ(qq: Long, event: MessageEvent): Long {
        if (qq < 0) return -qq
        return bindDao.getBindFromQQOrNull(qq)?.userID ?: throwIfNotBound(qq == event.sender.contactID)
    }

    private fun throwIfNotBound(isMyself: Boolean): Nothing {
        if (isMyself) throw BindException.NotBindException.YouNotBind()
        throw BindException.NotBindException.UserNotBind()
    }

    companion object {
        private val log = LoggerFactory.getLogger(ScoreVSService::class.java)
    }
}
