package com.now.nowbot.service.messageServiceImpl

import com.now.nowbot.entity.ServiceCallStatistic
import com.now.nowbot.model.osu.LazerMod
import com.now.nowbot.model.enums.OsuMode
import com.now.nowbot.model.enums.OsuMode.Companion.takeIfConvertable
import com.now.nowbot.model.osu.Beatmap
import com.now.nowbot.model.osu.MicroUser
import com.now.nowbot.model.match.Match
import com.now.nowbot.model.match.MatchRating
import com.now.nowbot.model.osu.LazerMod.Companion.toLazerMods
import com.now.nowbot.qq.event.MessageEvent
import com.now.nowbot.qq.message.MessageChain
import com.now.nowbot.qq.tencent.TencentMessageService
import com.now.nowbot.restrict.RestrictUtils.isNotSuperAdmin
import com.now.nowbot.service.ImageService
import com.now.nowbot.service.MessageService
import com.now.nowbot.service.MessageService.DataValue
import com.now.nowbot.service.messageServiceImpl.MatchMapService.MatchMapParam
import com.now.nowbot.service.osuApiService.OsuBeatmapApiService
import com.now.nowbot.service.osuApiService.OsuCalculateApiService
import com.now.nowbot.service.osuApiService.OsuMatchApiService

import com.now.nowbot.throwable.botRuntimeException.IllegalStateException
import com.now.nowbot.throwable.botRuntimeException.NoSuchElementException
import com.now.nowbot.throwable.botRuntimeException.PermissionException
import com.now.nowbot.util.BeatmapUtil
import com.now.nowbot.util.Instruction
import org.slf4j.Logger
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import java.util.HashSet

@Service("MATCH_MAP")
class MatchMapService(
    private val imageService: ImageService,
    private val beatmapApiService: OsuBeatmapApiService,
    private val matchApiService: OsuMatchApiService,
    private val calculateApiService: OsuCalculateApiService
) : MessageService<MatchMapParam>, TencentMessageService<MatchMapParam> {

    data class MatchMapParam(val match: Match, val position: Int)

    data class PanelE7Param(
        val match: MatchRating,
        val mode: OsuMode,
        val mods: List<LazerMod>,
        val players: List<MicroUser>,
        val beatmap: Beatmap,
        val density: IntArray,
        val original: Map<String, Any>,
    ) {
        override fun equals(other: Any?): Boolean {
            if (this === other) return true
            if (javaClass != other?.javaClass) return false

            other as PanelE7Param

            if (match.match.latestEventID != other.match.match.latestEventID) return false
            if (beatmap.beatmapID != other.beatmap.beatmapID) return false
            if (mods !== other.mods) return false

            return true
        }

        override fun hashCode(): Int {
            var result = match.match.latestEventID.hashCode()
            result = 31 * result + beatmap.beatmapID.hashCode()
            result = 31 * result + mods.hashCode()
            return result
        }
    }

    override fun isHandle(event: MessageEvent, messageText: String): Boolean {
        return Instruction.TEST_MATCH_START.matcher(messageText).find()
    }

    override fun beforeHandle(
        event: MessageEvent,
        messageText: String,
        data: DataValue<MatchMapParam>,
    ): Boolean {
        // 这个只能通过父服务 MatchListenerService 调用得到
        // return false

        val matcher = Instruction.TEST_MATCH_START.matcher(messageText)
        if (!matcher.find()) return false

        if (event.isNotSuperAdmin()) {
            throw PermissionException.DeniedException.BelowSuperAdministrator()
        }

        val matchID =
            matcher.group("id").let {
                if (it.isNullOrEmpty()) {
                    0
                } else {
                    it.toLong()
                }
            }
        val match = matchApiService.getMatch(matchID, 10)
        val position =
            matcher.group("round").let {
                if (it.isNullOrEmpty()) {
                    1
                } else {
                    it.toInt()
                }
            }

        data.value = MatchMapParam(match, position)

        return true
    }

    override fun handleMessage(event: MessageEvent, param: MatchMapParam): ServiceCallStatistic? {
        val e7Param = getPanelE7Param(param, beatmapApiService, calculateApiService)

        // 谱面卡直接传 beatmap，这里给它所属的谱面集挂上别名
        beatmapApiService.applyAlias(e7Param.beatmap)

        val image = imageService.getPanel(e7Param, "E7")

        try {
            event.replyAsync(image)
        } catch (e: Exception) {
            log.error("比赛谱面信息：发送失败: ", e)
            event.replyAsync(IllegalStateException.Send("比赛谱面信息"))
        }

        return ServiceCallStatistic.build(
            event,
            beatmapID = e7Param.beatmap.beatmapID,
            beatmapsetID = e7Param.beatmap.beatmapsetID,
            mode = e7Param.beatmap.mode
        )
    }

    override fun accept(event: MessageEvent, messageText: String): MatchMapParam? {
        return null
    }

    override fun reply(event: MessageEvent, param: MatchMapParam): MessageChain? {
        return null
    }

    companion object {
        private val log: Logger = LoggerFactory.getLogger(MatchMapService::class.java)

        @Throws(Throwable::class)
        @JvmStatic
        fun getPanelE7Param(
            param: MatchMapParam,
            beatmapApiService: OsuBeatmapApiService,
            calculateApiService: OsuCalculateApiService,
        ): PanelE7Param {
            val mr = MatchRating(
                param.match,
                MatchRating.RatingParam(),
                beatmapApiService,
                calculateApiService
            )
            mr.calculate()

            if (mr.rounds.isEmpty() || param.position > mr.rounds.size)
                throw NoSuchElementException.MatchRound()

            val round = mr.rounds[param.position - 1]

            var eventID = 0L
            for (e in param.match.events) {
                if (e.round != null && e.round.roundID == round.roundID) {
                    eventID = e.eventID
                }
            }

            val beatmap = beatmapApiService.getBeatmap(round.beatmapID)

            val mode = round.mode.takeIfConvertable(beatmap)

            val original = BeatmapUtil.getDetailMap(beatmap)

            val mods = round.mods.toLazerMods()

            calculateApiService.applyStarToBeatmap(
                beatmap,
                mode,
                mods
            )

            val density = beatmapApiService.getBeatmapObjectGrouping26(beatmap)

            val players = getPlayersBeforeRoundStart(param.match, eventID)

            return PanelE7Param(mr, mode, mods, players, beatmap, density, original)
        }


        // 获取比赛的某个 event 之前所有玩家
        private fun getPlayersBeforeRoundStart(match: Match, eventID: Long): List<MicroUser> {
            val ids = getPlayerListBeforeRoundStart(match, eventID)

            return match.players.filter { ids.contains(it.userID) }
        }

        // 获取比赛的某个 event 之前所有玩家
        private fun getPlayerListBeforeRoundStart(match: Match, eventID: Long): List<Long> {
            val playerSet: MutableSet<Long> = HashSet()

            for (e in match.events) {
                if (e.eventID == eventID) {
                    // 跳出
                    return playerSet.toList()
                } else if (e.userID != null) {
                    when (e.detail.type) {
                        "player-joined" -> {
                            try {
                                playerSet.add(e.userID)
                            } catch (_: Exception) {}
                        }

                        "player-left" -> {
                            try {
                                playerSet.remove(e.userID)
                            } catch (_: Exception) {}
                        }
                    }
                }
            }

            // 如果遍历完了还没跳出，则返回空
            return listOf()
        }
    }
}
