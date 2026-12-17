package com.now.nowbot.service.messageServiceImpl

import com.now.nowbot.dao.ServiceCallStatisticsDao
import com.now.nowbot.entity.ServiceCallStatistic
import com.now.nowbot.model.osu.Beatmap
import com.now.nowbot.model.match.Match
import com.now.nowbot.model.match.Match.MatchRound
import com.now.nowbot.model.match.MatchRating
import com.now.nowbot.model.match.MatchRating.RatingParam
import com.now.nowbot.model.osu.LazerMod.Companion.toLazerMods
import com.now.nowbot.qq.event.MessageEvent
import com.now.nowbot.service.ImageService
import com.now.nowbot.service.MessageService
import com.now.nowbot.service.MessageService.DataValue
import com.now.nowbot.service.osuApiService.OsuBeatmapApiService
import com.now.nowbot.service.osuApiService.OsuCalculateApiService
import com.now.nowbot.service.osuApiService.OsuMatchApiService
import com.now.nowbot.throwable.botException.MatchRoundException
import com.now.nowbot.throwable.botRuntimeException.IllegalArgumentException
import com.now.nowbot.throwable.botRuntimeException.IllegalStateException
import com.now.nowbot.throwable.botRuntimeException.NetworkException
import com.now.nowbot.util.BeatmapUtil
import com.now.nowbot.util.Instruction
import com.now.nowbot.util.MatchUtil.toMatch
import com.now.nowbot.util.command.ExtractType
import com.now.nowbot.util.command.FLAG_ANY
import com.now.nowbot.util.command.MatchIDExtractor
import com.now.nowbot.util.command.RoomIDExtractor
import com.now.nowbot.util.command.StripPipeline
import org.slf4j.Logger
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import java.time.LocalDateTime
import java.util.regex.Matcher

@Service("MATCH_ROUND") class MatchRoundService(
    private val matchApiService: OsuMatchApiService,
    private val beatmapApiService: OsuBeatmapApiService,
    private val calculateApiService: OsuCalculateApiService,
    private val imageService: ImageService,
    private val dao: ServiceCallStatisticsDao,
) : MessageService<Matcher> {

    override fun isHandle(event: MessageEvent, messageText: String, data: DataValue<Matcher>): Boolean {
        val m = Instruction.MATCH_ROUND.matcher(messageText)
        if (m.find()) {
            data.value = m
            return true
        } else return false
    }

    @Throws(Throwable::class) override fun handleMessage(event: MessageEvent, param: Matcher): ServiceCallStatistic? {
        val parsed = parseCommand(param.group(FLAG_ANY).orEmpty())

        // 与 RA 对齐：没有显式编号时，从当前群最近 24 小时的记录里取比赛编号
        var target = parsed.target

        val matchID: Long = parsed.matchID ?: dao.getLastMatchID(
            groupID = event.subject.contactID,
            from = LocalDateTime.now().minusHours(24L)
        ) ?: run {
            // 最近 24 小时没有旧版比赛记录时，再按房间记录兜底
            target = MatchTarget.ROOM
            dao.getLastRoomID(
                groupID = event.subject.contactID,
                from = LocalDateTime.now().minusHours(24L)
            )
        } ?: throw MatchRoundException(MatchRoundException.Type.MR_MatchID_NotFound)

        val mrParam = getParam(matchID, parsed.round, parsed.keyword, target)

        // 对局面板直接传 round.beatmap，这里给它所属的谱面集挂上别名
        mrParam.round.beatmap?.let { beatmapApiService.applyAlias(it) }

        val image = try {
            imageService.getPanel(mrParam.toMap(), "F4")
        } catch (e: Exception) {
            log.error("对局信息图片渲染失败：", e)
            throw IllegalStateException.Render("对局信息")
        }

        try {
            event.replyAsync(image)
        } catch (e: Exception) {
            log.error("对局信息数据请求失败", e)
            throw IllegalStateException.Send("对局信息")
        }

        return ServiceCallStatistic.building(event) {
            setParam(mapOf(
                // 按房间查到的结果记录房间编号，避免和真正的比赛编号混在同一个字段里
                (if (mrParam.isRoom) "rids" else "mids") to listOf(mrParam.matchRating.match.id),
                "uids" to mrParam.round.scores.map { it.userID },
                "bids" to listOf(mrParam.round.beatmapID),
                "sids" to mrParam.round.beatmap?.beatmapsetID?.let { listOf(it) },
                "modes" to listOf(mrParam.round.mode.modeValue)
            ))
        }
    }

    data class MatchRoundParam(
        val matchRating: MatchRating,
        val round: MatchRound,
        val index: Int,
        /** 比赛数据是不是通过新版房间接口（getRoom）拿到的。 */
        val isRoom: Boolean = false,
    ) {
        fun toMap(): Map<String, Any> {

            return mapOf(
                "match" to matchRating,
                "round" to round,
                "index" to index,
                "panel" to "MR"
            )
        }
    }

    @Throws(MatchRoundException::class) fun getParam(
        matchID: Long,
        index: Int,
        keyword: String?,
        target: MatchTarget? = null,
    ): MatchRoundParam {
        var i = index
        val hasKeyword = !keyword.isNullOrBlank()

        val (match, actualTarget) = fetchMatch(matchID, target)

        //获取所有轮的游戏
        val mr = MatchRating(
            match, RatingParam(0, 0, null, 1.0, delete = true, rematch = true), beatmapApiService, calculateApiService
        )
        mr.calculate()
        mr.insertMicroUserToScores()

        val rounds = mr.rounds

        if (rounds.isEmpty()) {
            throw MatchRoundException(MatchRoundException.Type.MR_Round_Empty)
        }

        if (i < 0 || i >= rounds.size) {
            i = if (hasKeyword) {
                getRoundIndexFromKeyWord(rounds, keyword)
            } else if (i < 0) {
                // 没有指定轮次时默认取最后一场
                rounds.lastIndex
            } else {
                throw MatchRoundException(MatchRoundException.Type.MR_Round_NotFound)
            }
        }

        if (i == -1 && hasKeyword) {
            throw MatchRoundException(MatchRoundException.Type.MR_KeyWord_NotFound)
        }

        val round = rounds[i]

        val mods = round.mods.toLazerMods()

        BeatmapUtil.applyBeatmapChanges(round.beatmap, mods)
        calculateApiService.applyStarToBeatmap(round.beatmap, round.mode, mods)

        if (round.scores.size > 2) {
            round.scores = round.scores.sortedByDescending { it.score }
        }

        return MatchRoundParam(mr, round, i, actualTarget == MatchTarget.ROOM)
    }

    /** 编号的归属：旧版比赛，还是新版房间。 */
    enum class MatchTarget { MATCH, ROOM }

    /**
     * 解析 `!ro` 之后的参数，语法参考 RA：
     * - `m123` / `mid=123` / `match=123` 是旧版比赛，`r123` / `rid=123` / `room=123` 是新版房间；
     * - 纯数字按位置解释：没有显式编号时第一个是比赛编号，之后是轮次，剩下的都是关键字；
     * - 没有数字轮次时整段都是关键字（例如 `21st`），关键字或编号都不写时走群记录 / 默认最后一场。
     */
    internal data class ParsedRoundCommand(
        val matchID: Long?,
        val target: MatchTarget?,
        /** 已经转成下标（输入的轮次 - 1），没写时为 -1。 */
        val round: Int,
        val keyword: String?,
    )

    internal fun parseCommand(any: String): ParsedRoundCommand {
        val context = StripPipeline(any)
            .apply(MatchIDExtractor)
            .apply(RoomIDExtractor)
            .trim()
            .context

        val explicitMatchID = context[ExtractType.MATCH_ID].lastOrNull()
        val explicitRoomID = context[ExtractType.ROOM_ID].lastOrNull()

        if (explicitMatchID != null && explicitRoomID != null) {
            throw IllegalArgumentException.WrongException.MatchAndRoom()
        }

        var target: MatchTarget? = null
        var matchID: Long? = null

        val explicit = explicitMatchID ?: explicitRoomID
        if (explicit != null) {
            target = if (explicitMatchID != null) MatchTarget.MATCH else MatchTarget.ROOM
            matchID = explicit.toLongOrNull()
                ?: throw MatchRoundException(MatchRoundException.Type.MR_MatchID_RangeError)
        }

        var rest = context.text.trim()

        // 没有 m / r 前缀时，第一个纯数字仍然按旧版语法当作比赛编号
        if (matchID == null && rest.isNotEmpty()) {
            val (first, after) = splitFirst(rest)
            if (first.all { it.isDigit() }) {
                matchID = first.toLongOrNull()
                    ?: throw MatchRoundException(MatchRoundException.Type.MR_MatchID_RangeError)
                rest = after.orEmpty()
            }
        }

        var round = -1
        var keyword: String? = null

        if (rest.isNotEmpty()) {
            val (first, after) = splitFirst(rest)
            if (first.all { it.isDigit() }) {
                round = first.toIntOrNull()?.minus(1)
                    ?: throw MatchRoundException(MatchRoundException.Type.MR_Round_RangeError)
                keyword = after
            } else {
                keyword = rest
            }
        }

        return ParsedRoundCommand(matchID, target, round, keyword)
    }

    /** 从文本里拆出第一个空白分隔的词，剩下的部分去掉首尾空白（没有时为 null）。 */
    private fun splitFirst(text: String): Pair<String, String?> {
        val trimmed = text.trim()
        val split = trimmed.indexOfFirst { it.isWhitespace() }
        if (split < 0) return trimmed to null
        return trimmed.substring(0, split) to trimmed.substring(split).trim().takeIf { it.isNotEmpty() }
    }

    /**
     * 按编号取比赛。
     * 显式写了 m / r 时只请求对应的接口；只写纯数字（或来自群记录）时先查旧版比赛，
     * 找不到再按新版房间查询。
     */
    private fun fetchMatch(id: Long, target: MatchTarget?): Pair<Match, MatchTarget> {
        when (target) {
            MatchTarget.MATCH -> return try {
                matchApiService.getMatch(id, 10) to MatchTarget.MATCH
            } catch (_: NetworkException.MatchException.NotFound) {
                throw MatchRoundException(MatchRoundException.Type.MR_MatchID_NotFound)
            }

            MatchTarget.ROOM -> return try {
                matchApiService.getRoom(id, fetchAllEvents = true).toMatch() to MatchTarget.ROOM
            } catch (_: NetworkException.MatchException.NotFound) {
                throw MatchRoundException(MatchRoundException.Type.MR_MatchID_NotFound)
            }

            null -> {}
        }

        return try {
            matchApiService.getMatch(id, 10) to MatchTarget.MATCH
        } catch (_: NetworkException.MatchException.NotFound) {
            try {
                matchApiService.getRoom(id, fetchAllEvents = true).toMatch() to MatchTarget.ROOM
            } catch (_: NetworkException.MatchException.NotFound) {
                throw MatchRoundException(MatchRoundException.Type.MR_MatchID_NotFound)
            }
        }
    }

    companion object {
        private val log: Logger = LoggerFactory.getLogger(MatchRoundService::class.java)

        private fun getRoundIndexFromKeyWord(infoList: List<MatchRound>, keyword: String?): Int {
            val size = infoList.size
            val word: String

            if (keyword.isNullOrBlank().not()) {
                word = keyword.trim { it <= ' ' }.lowercase()
            } else {
                return -1
            }

            for (i in 0..<size) {
                val beatmap: Beatmap?

                try {
                    beatmap = infoList[i].beatmap
                    if (beatmap == null) continue
                } catch (_: NullPointerException) {
                    continue
                }

                try {
                    if (beatmap.beatmapset != null && (beatmap.beatmapset!!.title.lowercase()
                            .contains(word) || beatmap.beatmapset!!.artist.lowercase()
                            .contains(word) || beatmap.beatmapset!!.titleUnicode.lowercase()
                            .contains(word) || beatmap.beatmapset!!.artistUnicode.lowercase()
                            .contains(word) || beatmap.beatmapset!!.creator.lowercase()
                            .contains(word) || beatmap.difficultyName.lowercase().contains(word))) {
                        return i
                    }
                } catch (_: Exception) { //continue;
                }
            }

            return -1
        }
    }
}
