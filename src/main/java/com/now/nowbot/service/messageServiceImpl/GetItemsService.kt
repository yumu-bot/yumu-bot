package com.now.nowbot.service.messageServiceImpl

import com.now.nowbot.dao.OsuUserInfoDao
import com.now.nowbot.entity.ServiceCallStatistic
import com.now.nowbot.model.enums.OsuMode
import com.now.nowbot.model.enums.OsuMode.Companion.orElse
import com.now.nowbot.model.enums.OsuMode.Companion.takeIfConvertable
import com.now.nowbot.model.osu.Beatmap
import com.now.nowbot.model.osu.Beatmapset
import com.now.nowbot.model.osu.LazerMod
import com.now.nowbot.model.osu.LazerMod.Companion.toAcronyms
import com.now.nowbot.model.osu.LazerMod.Companion.toLazerMods
import com.now.nowbot.model.osu.LazerScore
import com.now.nowbot.model.osu.OsuUser
import com.now.nowbot.qq.event.MessageEvent
import com.now.nowbot.service.MessageService
import com.now.nowbot.service.MessageService.DataValue
import com.now.nowbot.service.osuApiService.OsuBeatmapApiService
import com.now.nowbot.service.osuApiService.OsuCalculateApiService
import com.now.nowbot.service.osuApiService.OsuScoreApiService
import com.now.nowbot.throwable.botRuntimeException.IllegalArgumentException
import com.now.nowbot.throwable.botRuntimeException.NetworkException
import com.now.nowbot.util.BeatmapUtil
import com.now.nowbot.util.Instruction
import com.now.nowbot.util.InstructionUtil
import com.now.nowbot.util.StringUtil.compareSimilarity
import com.now.nowbot.util.StringUtil.formatted
import com.now.nowbot.util.StringUtil.removeSongSuffix
import com.now.nowbot.util.StringUtil.standardised
import com.now.nowbot.util.TimeParser
import com.now.nowbot.util.command.FLAG_DATA
import com.now.nowbot.util.command.FLAG_ID
import com.now.nowbot.util.command.FLAG_MOD
import com.now.nowbot.util.command.FLAG_RANGE
import com.now.nowbot.util.command.FLAG_TIME
import com.now.nowbot.util.command.REGEX_SEPARATOR
import org.springframework.stereotype.Service
import java.time.Instant
import java.time.ZonedDateTime
import java.util.regex.Matcher
import kotlin.math.floor
import kotlin.math.roundToInt
import kotlin.text.ifEmpty
import kotlin.text.lowercase
import kotlin.text.split
import kotlin.text.trim

@Service("GET_ITEMS")
class GetItemsService(
    private val beatmapApiService: OsuBeatmapApiService,
    private val calculateApiService: OsuCalculateApiService,
    private val scoreApiService: OsuScoreApiService,
    private val userInfoDao: OsuUserInfoDao
) : MessageService<GetItemsService.GetItemsParam> {

    abstract class GetItemsParam

    data class PoolParam(
        val beatmapID: Long,
        val mod: String?
    ): GetItemsParam()

    data class NewbieBeatmapParam(
        val beatmapIDs: List<Long>,
        val mode: OsuMode,
        val mods: List<LazerMod>
    ): GetItemsParam()

    data class NewbieBeatmapsetParam(
        val beatmapsetIDs: List<Long>,
        val mode: OsuMode,
        val mods: List<LazerMod>
    ): GetItemsParam()

    data class NewbieScoreParam(
        val beatmapID: Long,
        val mode: OsuMode,
        val mods: List<LazerMod>,
        val accuracy: String,
        val combo: String,
        val pp: String,
        val rank: String,
    ): GetItemsParam()

    data class NewbiePlayerParam(
        val user: OsuUser,
        val mode: OsuMode,
    ): GetItemsParam()

    data class NewbieBestParam(
        val user: OsuUser,
        val mode: OsuMode,
        val bests: List<LazerScore>
    ): GetItemsParam()

    private fun getPoolParam(matcher: Matcher): PoolParam {
        val bid = matcher.group(FLAG_ID).toLongOrNull() ?: throw IllegalArgumentException.WrongException.BeatmapID()
        val mod = matcher.group(FLAG_MOD)

        return PoolParam(bid, mod)
    }

    private fun getNewbieBeatmapParam(matcher: Matcher): NewbieBeatmapParam {
        val mode = InstructionUtil.getMode(matcher)
        val bids = matcher.group(FLAG_ID).parseToLongList()
        val mod = InstructionUtil.getMod(matcher)

        return NewbieBeatmapParam(bids, mode.data!!, mod)
    }

    private fun getNewbieBeatmapsetParam(matcher: Matcher): NewbieBeatmapsetParam {
        val mode = InstructionUtil.getMode(matcher)
        val sids = matcher.group(FLAG_ID).parseToLongList()
        val mod = InstructionUtil.getMod(matcher)

        return NewbieBeatmapsetParam(sids, mode.data!!, mod)
    }

    private fun getNewbieScoreParam(matcher: Matcher): NewbieScoreParam {
        val mode = InstructionUtil.getMode(matcher)
        val bid = matcher.group(FLAG_ID).toLongOrNull() ?: throw IllegalArgumentException.WrongException.BeatmapID()
        val mod = InstructionUtil.getMod(matcher)

        val combo = matcher.group("combo") ?: ""
        val pp = matcher.group("pp") ?: ""
        val rank = matcher.group("rank") ?: ""

        val rawAccuracy = matcher.group("accuracy")?.toDoubleOrNull() ?: 0.0

        // 标准化逻辑
        val normalizedAccuracy = when (rawAccuracy) {
            in 0.0.. 1.0 -> rawAccuracy * 100
            in 1.0 .. 100.0 -> rawAccuracy
            in 100.0 .. 1000.0 -> rawAccuracy / 10.0
            in 1000.0.. 10000.0 -> rawAccuracy / 100.0
            else -> rawAccuracy // 其他情况保持原样，或根据需要设置默认值
        }

        // 格式化为：0~100内的小数，保留两位，转为String
        val accuracy = "%.2f".format(normalizedAccuracy.coerceIn(0.0, 100.0))

        return NewbieScoreParam(bid, mode.data!!, mod, accuracy, combo, pp, rank)
    }

    private fun getNewbiePlayerParam(event: MessageEvent, matcher: Matcher): NewbiePlayerParam {

        val mode = InstructionUtil.getMode(matcher)
        val user = InstructionUtil.getUserWithoutRange(event, matcher, mode)
        val target = matcher.group(FLAG_DATA)?.toDoubleOrNull()

        val m = mode.data.orElse(user.mode)

        if (target != null) {
            val u = userInfoDao.getClosestFromTarget(user.userID, m, target)

            if (u != null) {
                return NewbiePlayerParam(u.apply {
                    u.username = user.username
                    u.country = user.country
                    u.countryCode = user.countryCode
                }, m)
            }
        }

        if (user.pp <= 0.0 && user.globalRank == 0L) {
            val bests = scoreApiService.getBestScores(user)

            user.updateEstimatedPP(bests)
        }

        return NewbiePlayerParam(user, mode.data!!)
    }

    private fun getNewbieBestParam(event: MessageEvent, matcher: Matcher): NewbieBestParam {
        val mode = InstructionUtil.getMode(matcher)
        val user = InstructionUtil.getUserWithoutRange(event, matcher, mode)

        val time: Instant = runCatching {
            TimeParser.process(matcher.group(FLAG_TIME))
        }.getOrElse {
            ZonedDateTime.now()
        }.toInstant()

        val count = matcher.group(FLAG_RANGE)?.toIntOrNull() ?: 5

        val m = mode.data.orElse(user.mode)

        val bests = scoreApiService.getBestScores(user, m)

        val filtered = bests.filter {
            it.endedTime.toInstant().isBefore(time)
        }.take(count)

        return NewbieBestParam(user, m, filtered)
    }

    private fun NewbiePlayerParam.getNewbiePlayerComponent(): String {
        val pp = if (user.ppEstimate > 0.0) {
            user.ppEstimate.roundToInt()
        } else {
            user.pp.roundToInt()
        }

        val globalRank = if (user.globalRank == 0L) {
            user.highestRank?.rank ?: user.globalRank
        } else {
            user.globalRank
        }

        return buildString {
            appendLine("<Player")
            appendLine("  id=${user.userID}")
            appendLine("  name=\"${user.username}\"")
            appendLine("  country=${user.countryRank}")
            appendLine("  global=$globalRank")
            appendLine("  from=\"${user.countryCode}\"")
            appendLine("  accuracy=${"%.2f".format(user.accuracy).toDouble()}")
            appendLine("  level=${user.levelCurrent}")
            appendLine("  progress=${user.levelProgress}")
            appendLine("  performance=$pp")
            append("/>")
        }
    }

    private fun NewbieBeatmapParam.getNewbieBeatmapComponent(): String {
        return beatmapIDs.map { beatmapID ->
            val b = try {
                beatmapApiService.getBeatmap(beatmapID)
            } catch (_: NetworkException.BeatmapException.NotFound) {
                try {
                    val s = beatmapApiService.getBeatmapset(beatmapID)

                    s.getTopDiff()
                } catch (_: NetworkException.BeatmapException) {
                    throw NetworkException.BeatmapException("找不到谱面 $beatmapID")
                }
            }

            val s = b.beatmapset
            val displayUnicode = s.shouldDisplayUnicode()

            val m = mode.takeIfConvertable(b)

            calculateApiService.applyStarToBeatmap(b, m, mods)

            return@map buildString {
                appendLine("<Beatmap")
                appendLine("  bid=${b.beatmapID}")
                appendLine("  sid=${b.beatmapsetID}")
                appendLine("  preview=\"${b.previewName}\"")
                appendLine("  star=${"%.2f".format(b.starRating)}")
                appendLine("  max=${b.maxCombo}")
                if (displayUnicode) appendLine("  unicode=\"${s?.titleUnicode}\"")
                if (mods.isNotEmpty()) appendLine("  mods=\"${mods.toAcronyms()}\"")
                if (m.safeModeValue > 0) appendLine("  mode=\"${m.charName}\"")
                append("/>")
            }
        }.joinToString("\n\n")
    }

    private fun NewbieBeatmapsetParam.getNewbieBeatmapsetComponent(): String {
        return beatmapsetIDs.map { beatmapsetID ->
            val s = try {
                beatmapApiService.getBeatmapset(beatmapsetID)
            } catch (_: NetworkException.BeatmapException.NotFound) {
                try {
                    beatmapApiService.getBeatmapset(beatmapApiService.getBeatmap(beatmapsetID).beatmapsetID)
                } catch (e: NetworkException.BeatmapException) {
                    throw e
                }
            }

            val bs = s.beatmaps.orEmpty().onEach {
                calculateApiService.applyStarToBeatmap(it, mode.takeIfConvertable(it), mods)
            }.sortedBy { it.starRating }

            val t = bs.lastOrNull()
            val displayUnicode = s.shouldDisplayUnicode()

            val m = s.beatmaps.orEmpty()
                .groupBy { it.mode }
                .entries
                .sortedWith(
                    compareByDescending<Map.Entry<OsuMode, List<Beatmap>>> { it.value.size }
                        .thenBy { it.key.modeValue }
                )
                .map { it.key }

            val first = m.firstOrNull()

            return@map buildString {
                appendLine("<Beatmap")
                appendLine("  sid=${s.beatmapsetID}")
                appendLine("  preview=\"${s.previewName}\"")
                appendLine("  star=${"%.2f".format(t?.starRating ?: 0.0)}")
                appendLine("  difficulties=[${bs.sortedBy { it.mode.modeValue }.joinToString(",") { "%.2f".format(it.starRating) }}]")
                if (displayUnicode) appendLine("  unicode=\"${s.titleUnicode}\"")
                if (s.availability.downloadDisabled) appendLine("  disabled=true")
                if (mods.isNotEmpty()) appendLine("  mods=\"${mods.toAcronyms()}\"")
                if ((first?.modeValue ?: 0) > 0) appendLine("  mode=\"${first?.charName ?: "o"}\"")
                append("/>")
            }
        }.joinToString("\n\n")
    }

    private fun NewbieScoreParam.getNewbieScoreComponent(): String {
        val b = try {
            beatmapApiService.getBeatmap(beatmapID)
        } catch (_: NetworkException.BeatmapException.NotFound) {
            try {
                val s = beatmapApiService.getBeatmapset(beatmapID)

                s.getTopDiff()
            } catch (e: NetworkException.BeatmapException) {
                throw e
            }
        }

        val s = b.beatmapset

        calculateApiService.applyStarToBeatmap(b, mode.takeIfConvertable(b), mods)

        val displayCombos = this.combo.isNotEmpty() && this.accuracy.isNotEmpty()
        val displayUnicode = s.shouldDisplayUnicode()

        return buildString {
            appendLine("<Score")
            appendLine("  bid=${b.beatmapID}")
            appendLine("  sid=${b.beatmapsetID}")
            appendLine("  preview=\"${b.previewName}\"")
            appendLine("  star=${"%.2f".format(b.starRating)}")
            appendLine("  max=${b.maxCombo}")
            appendLine("  mode=\"${b.mode.charName}\"")
            if (displayCombos) appendLine("  accuracy=$accuracy")
            if (displayCombos) appendLine("  combo=$combo")
            if (displayUnicode) appendLine("  unicode=\"${s?.titleUnicode}\"")
            appendLine("  rank=\"${rank.ifEmpty { "F" }.lowercase()}\"")
            appendLine("  performance=${pp.ifEmpty { "0" }}")
            if (mods.isNotEmpty()) appendLine("  mods=\"${mods.toAcronyms()}\"")
            append("/>")
        }
    }

    private fun NewbieBestParam.getNewbieBestsComponent(): String {
        // 顺序固定：extend 会整体替换 beatmap，必须最先；模组最后叠，且只会叠一次
        beatmapApiService.applyBeatmapExtend(this.bests)
        calculateApiService.applyStarToScores(this.bests)
        calculateApiService.applyPPToScores(this.bests)
        BeatmapUtil.applyBeatmapChanges(this.bests)

        return this.bests.joinToString("\n\n") { it.getNewbieScore() }
    }

    private fun LazerScore.getNewbieScore(): String {

        val b = this.beatmap
        b.beatmapset = this.beatmapset

        return buildString {
            appendLine("<Score")
            appendLine("  bid=${b.beatmapID}")
            appendLine("  sid=${b.beatmapsetID}")
            appendLine("  preview=\"${previewName}\"")
            appendLine("  star=${"%.2f".format(b.starRating)}")
            appendLine("  max=${b.maxCombo}")
            appendLine("  mode=\"${b.mode.charName}\"")
            appendLine("  accuracy=$accuracy")
            appendLine("  combo=$maxCombo")
            appendLine("  rank=\"${rank.ifEmpty { "F" }.lowercase()}\"")
            appendLine("  performance=${pp.roundToInt()}")
            if (mods.isNotEmpty()) appendLine("  mods=\"${mods.toAcronyms()}\"")
            append("/>")
        }
    }

    private fun PoolParam.getMapPoolText(): String {
        val b = beatmapApiService.getBeatmap(beatmapID)

        return buildString {
            append(beatmapID).append(',')
            if (b.beatmapset != null) {
                append(b.beatmapset!!.artistUnicode).append(' ').append('-').append(' ')
                append(b.beatmapset!!.titleUnicode).append(' ')
                append('(').append(b.beatmapset!!.creator).append(')').append(' ')
            }
            append('[').append(b.difficultyName).append(']').append(',')

            if (mod == null || mod.trim { it <= ' ' }.isEmpty()) {
                append(String.format("%.2f", b.starRating)).append(',')
                    .append(String.format("%d", b.bpm.roundToInt())).append(',')
                    .append(String.format("%d", floor((b.totalLength / 60.0)).roundToInt()))
                    .append(':')
                    .append(String.format("%02d", (b.totalLength % 60f).roundToInt()))
                    .append(',')
                append(b.maxCombo).append(',')
                    .append(b.cs).append(',')
                    .append(b.ar).append(',')
                    .append(b.od)

                return@buildString
            }

            val mods = mod.toLazerMods()

            val a = beatmapApiService.getAttributes(beatmapID, b.mode, mods)
            val newTotalLength = BeatmapUtil.applyLength(b.totalLength, mods).toFloat()

            append(String.format("%.2f", a.starRating)).append(',')
                .append(String.format("%d", BeatmapUtil.applyBPM(b.bpm, mods).roundToInt())).append(',')
                .append(String.format("%d", floor((newTotalLength / 60.0)).roundToInt()))
                .append(':')
                .append(String.format("%02d", (newTotalLength % 60.0).roundToInt()))
                .append(',')
            append(a.maxCombo).append(',')
                .append(String.format("%.2f", BeatmapUtil.applyCS(b.cs!!, mods, b.mode))).append(',')
                .append(String.format("%.2f", BeatmapUtil.applyAR(b.ar!!, mods))).append(',')
                .append(String.format("%.2f", BeatmapUtil.applyOD(b.od!!, mods, b.mode)))
        }
    }

    override fun isHandle(event: MessageEvent, messageText: String): Boolean {
        return Instruction.GET_MAP.matcher(messageText).find() || Instruction.GET_NEWBIE_MAP.matcher(messageText).find() || Instruction.GET_NEWBIE_SET.matcher(messageText).find() || Instruction.GET_NEWBIE_PLAYER.matcher(messageText).find() || Instruction.GET_NEWBIE_SCORE.matcher(messageText).find() || Instruction.GET_NEWBIE_BEST.matcher(messageText).find()
    }

    override fun beforeHandle(event: MessageEvent, messageText: String, data: DataValue<GetItemsParam>): Boolean {
        val m = Instruction.GET_MAP.matcher(messageText)
        val m2 = Instruction.GET_NEWBIE_MAP.matcher(messageText)
        val m3 = Instruction.GET_NEWBIE_SET.matcher(messageText)
        val m4 = Instruction.GET_NEWBIE_PLAYER.matcher(messageText)
        val m5 = Instruction.GET_NEWBIE_SCORE.matcher(messageText)
        val m6 = Instruction.GET_NEWBIE_BEST.matcher(messageText)

        if (m.find()) {
            data.value = getPoolParam(m)
            return true
        } else if (m2.find()) {
            data.value = getNewbieBeatmapParam(m2)
            return true
        } else if (m3.find()) {
            data.value = getNewbieBeatmapsetParam(m3)
            return true
        } else if (m4.find()) {
            data.value = getNewbiePlayerParam(event, m4)
            return true
        } else if (m5.find()) {
            data.value = getNewbieScoreParam(m5)
            return true
        } else if (m6.find()) {
            data.value = getNewbieBestParam(event, m6)
            return true
        }

        return false
    }

    override fun handleMessage(event: MessageEvent, param: GetItemsParam): ServiceCallStatistic? {
        when(param) {
            is PoolParam -> event.replyAsync(param.getMapPoolText())
            is NewbieBeatmapParam -> {
                if (param.beatmapIDs.size <= 5) {
                    event.replyAsync(param.getNewbieBeatmapComponent())
                } else {
                    event.replyFileInGroupAsync(param.getNewbieBeatmapComponent().toByteArray(Charsets.UTF_8), "beatmaps.md")
                }
            }
            is NewbieBeatmapsetParam -> {
                if (param.beatmapsetIDs.size <= 5) {
                    event.replyAsync(param.getNewbieBeatmapsetComponent())
                } else {
                    event.replyFileInGroupAsync(param.getNewbieBeatmapsetComponent().toByteArray(Charsets.UTF_8), "beatmapsets.md")
                }
            }
            is NewbiePlayerParam -> event.replyAsync(param.getNewbiePlayerComponent())
            is NewbieScoreParam -> event.replyAsync(param.getNewbieScoreComponent())
            is NewbieBestParam -> {
                if (param.bests.size <= 10) {
                    event.replyAsync(param.getNewbieBestsComponent())
                } else {
                    event.replyFileInGroupAsync(param.getNewbieBestsComponent().toByteArray(Charsets.UTF_8), "${param.user.username}(${param.bests.size}).md")
                }
            }
        }

        return null
    }

    /**
     * 判断是否需要额外展示 unicode 标题。
     *
     * title 和 titleUnicode 都先经过 [removeSongSuffix]、[formatted]、[standardised] 处理后，
     * 只有相似度仍然低于 [UNICODE_SIMILARITY_THRESHOLD] 时才有展示 unicode 的必要。
     */
    private fun Beatmapset?.shouldDisplayUnicode(): Boolean {
        val beatmapset = this ?: return false
        val unicode = beatmapset.titleUnicode

        if (unicode.isBlank()) return false

        val title = beatmapset.title.removeSongSuffix().formatted().standardised()
        val unicodeStandardised = unicode.removeSongSuffix().formatted().standardised()

        if (unicodeStandardised.isBlank()) return false

        return title.compareSimilarity(
            unicodeStandardised,
            standardised = false,
            standardisedTo = false
        ) < UNICODE_SIMILARITY_THRESHOLD
    }

    companion object {
        private const val UNICODE_SIMILARITY_THRESHOLD = 0.75

        fun String?.parseToLongList(): List<Long> {
            return this.orEmpty().split(REGEX_SEPARATOR)
                .filter { it.isNotEmpty() }
                .map {
                    it.trim().toLongOrNull() ?: throw IllegalArgumentException.WrongException.BeatmapID()
                }
        }
    }
}
