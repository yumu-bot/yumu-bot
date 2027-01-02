package com.now.nowbot.service.messageServiceImpl

import com.fasterxml.jackson.annotation.JsonProperty
import com.now.nowbot.dao.ServiceCallStatisticsDao
import com.now.nowbot.entity.ServiceCallStatistic
import com.now.nowbot.model.calculate.CalculatePerformance
import com.now.nowbot.model.enums.OsuMode
import com.now.nowbot.model.enums.OsuMode.Companion.takeIfConvertable
import com.now.nowbot.model.enums.OsuMode.Companion.toOsuMode
import com.now.nowbot.model.osu.*
import com.now.nowbot.model.osu.LazerMod.Companion.toLazerMods
import com.now.nowbot.qq.event.MessageEvent
import com.now.nowbot.qq.message.MessageChain
import com.now.nowbot.qq.tencent.TencentMessageService
import com.now.nowbot.service.ImageService
import com.now.nowbot.service.MessageService
import com.now.nowbot.service.MessageService.DataValue
import com.now.nowbot.service.messageServiceImpl.MapStatisticsService.MapFilter.*
import com.now.nowbot.service.osuApiService.OsuBeatmapApiService
import com.now.nowbot.service.osuApiService.OsuCalculateApiService
import com.now.nowbot.util.AsyncMethodExecutor
import com.now.nowbot.util.BeatmapUtil
import com.now.nowbot.util.Instruction
import com.now.nowbot.util.OfficialInstruction
import com.now.nowbot.util.StringUtil.asConditions
import com.now.nowbot.util.command.FLAG_ANY
import com.now.nowbot.util.command.FLAG_MOD
import com.now.nowbot.util.command.FLAG_MODE
import com.now.nowbot.util.command.PATTERN_EQUAL
import com.now.nowbot.util.command.PATTERN_NUMBER_DECIMAL
import com.now.nowbot.util.command.PATTERN_OPERATOR_WITH_SPACE
import com.now.nowbot.util.command.REGEX_OPERATOR_WITH_SPACE
import com.now.nowbot.util.command.REGEX_SPACE_MORE
import org.intellij.lang.annotations.Language
import org.springframework.stereotype.Service
import java.util.concurrent.Callable
import java.util.regex.Matcher
import kotlin.collections.lastOrNull

@Service("MAP")
class MapStatisticsService(
    private val beatmapApiService: OsuBeatmapApiService,
    private val calculateApiService: OsuCalculateApiService,
    private val imageService: ImageService,
    private val dao: ServiceCallStatisticsDao,
    // private val bindDao: BindDao
) : MessageService<MapStatisticsService.MapStatisticsParam>, TencentMessageService<MapStatisticsService.MapStatisticsParam> {
    override fun isHandle(event: MessageEvent, messageText: String): Boolean {
        return Instruction.MAP.matcher(messageText).find() || Instruction.MAP_LAZER.matcher(messageText).find()
    }

    override fun beforeHandle(
        event: MessageEvent,
        messageText: String,
        data: DataValue<MapStatisticsParam>
    ): Boolean {
        val matcher = Instruction.MAP.matcher(messageText)
        val matcher2 = Instruction.MAP_LAZER.matcher(messageText)
        if (matcher.find()) {
            data.value = getParam(event, matcher, isLazer = false)
            return true
        } else if (matcher2.find()) {
            data.value = getParam(event, matcher2, isLazer = true)
            return true
        }

        return false
    }

    override fun handleMessage(
        event: MessageEvent,
        param: MapStatisticsParam
    ): ServiceCallStatistic? {
        val panel = param.getPanelRParam()

        val image = imageService.getPanel(panel, "R")

        event.replyAsync(image)

        return ServiceCallStatistic.build(
            event,
            beatmapID = param.beatmap.beatmapID,
            beatmapsetID = param.beatmapset.beatmapsetID,
            userID = null,
            mode = param.expected.mode
        )
    }

    override fun accept(
        event: MessageEvent,
        messageText: String
    ): MapStatisticsParam? {

        val matcher = OfficialInstruction.MAP.matcher(messageText)
        val matcher2 = OfficialInstruction.MAP_LAZER.matcher(messageText)
        return if (matcher.find()) {
            getParam(event, matcher, isLazer = false)
        } else if (matcher2.find()) {
            getParam(event, matcher2, isLazer = true)
        } else null
    }

    override fun reply(
        event: MessageEvent,
        param: MapStatisticsParam
    ): MessageChain? {
        val panel = param.getPanelRParam()

        val image = imageService.getPanel(panel, "R")

        return MessageChain(image)
    }

    private fun getParam(event: MessageEvent, matcher: Matcher, isLazer: Boolean = false): MapStatisticsParam {
        // val groupMode = bindDao.getGroupModeConfig(event)

        val (beatmapset, beatmap) = beatmapApiService.getBeatmapsetAndTopBeatmapFromAnyID(matcher) { dao.getLastBeatmapID(event) }

        val any: String? = matcher.group(FLAG_ANY)

        val (accuracy, combo, misses) = parseAccuracyAndCombo(any)

        val bc = beatmap.maxCombo ?: 0

        val c = if (combo in 0.0..1.0) {
            (bc * combo).toInt()
        } else {
            if (bc > 0) {
                combo.toInt().coerceIn(0..bc)
            } else {
                combo.toInt()
            }
        }

        val mods = matcher.group(FLAG_MOD).toLazerMods()
        val mode = matcher.group(FLAG_MODE).toOsuMode()
            .takeIfConvertable(beatmap)

        val expected = Expected(mode, accuracy, c, misses, mods, beatmap.lazerOnly || isLazer)

        return MapStatisticsParam(beatmapset, beatmap, expected)
    }

    enum class MapFilter(@param:Language("RegExp") val regex: Regex) {
        ACCURACY("(accuracy|精[确准][率度]?|准确?[率度]|ac?c?)(?<n>$PATTERN_OPERATOR_WITH_SPACE$PATTERN_NUMBER_DECIMAL)[%％]?".toRegex()),
        COMBO("(combo|连击|cb?)(?<n>$PATTERN_OPERATOR_WITH_SPACE$PATTERN_NUMBER_DECIMAL[xX]?)".toRegex()),
        MISS("(m(is)?s|[msx0]|不可|红|失误|漏击)(?<n>$PATTERN_OPERATOR_WITH_SPACE$PATTERN_NUMBER_DECIMAL)".toRegex());

        companion object {
            val regexes: List<Regex> by lazy { entries.map { it.regex } }
        }
    }

    private fun parseAccuracyAndCombo(input: String?, before: String? = null): Triple<Double, Double, Int> {
        val conditions = input.asConditions(MapFilter.regexes)

        var accuracy: Double? = null
        var combo: Double? = null
        var misses: Int? = null

        if (conditions.isNotEmpty()) {
            conditions.forEachIndexed { index, cond ->
                val type = MapFilter.entries[index]
                val value = cond.firstOrNull()?.split(REGEX_OPERATOR_WITH_SPACE)?.lastOrNull() ?: ""

                when(type) {
                    ACCURACY -> accuracy = when(val rd = value.toDoubleOrNull()) {
                        null -> null
                        in 0.0..1.0 -> rd
                        in 1.0..100.0 -> rd / 100.0
                        in 100.0..1000.0 -> rd / 1000.0
                        in 1000.0..10000.0 -> rd / 10000.0
                        else -> ((rd % 10) / 10).coerceIn(0.0, 1.0)
                    }
                    COMBO -> combo = value.toDoubleOrNull()
                    MISS -> misses = value.toIntOrNull()
                }
            }
        }

        val reconstruct = if (!before.isNullOrBlank() && (before.toIntOrNull() ?: 100) < 100) {
            before + " " + (input ?: "")
        } else {
            input ?: ""
        }

        val remain = reconstruct.replace(kvRegex, "")
            .trim()
            .split(REGEX_SPACE_MORE)
            .map { it.trim() }
            .filter { it.isNotEmpty() }

        remain.forEach { r ->
            if (accuracy == null) {
                when(val rd = r.toDoubleOrNull()) {
                    null -> {}
                    in 0.0..1.0 -> accuracy = rd
                    in 1.0..100.0 -> accuracy = rd / 100.0
                    in 100.0..1000.0 -> accuracy = rd / 1000.0
                    in 1000.0..10000.0 -> accuracy = rd / 10000.0
                    else -> accuracy = ((rd % 10) / 10).coerceIn(0.0, 1.0)
                }

                return@forEach
            }

            if (combo == null) {
                val rd = r.toDoubleOrNull()

                combo = when (rd) {
                    null -> combo
                    in 0.0..1.0 -> rd
                    else -> rd
                }

                return@forEach
            }

            if (misses == null) {
                val rd = r.toIntOrNull()

                misses = rd
                return@forEach
            }
        }

        return Triple(accuracy ?: 1.0, combo ?: 1.0, misses ?: 0)
    }

    fun MapStatisticsParam.getPanelRParam(): PanelRParam {
        // 谱面集卡直接传 beatmapset，别名要提前挂上
        beatmapApiService.applyAlias(beatmapset)

        val ppList = getPPList(beatmap, expected, calculateApiService)
        val ppDistribution = getPPDistribution(beatmap, expected, calculateApiService)

        beatmapset.beatmaps = beatmapset.beatmaps?.let { fullList ->
            val sortedList = fullList.sortedWith(
                compareBy<Beatmap> { it.mode.modeValue }.thenBy { it.starRating }
            )

            val centerIndex = sortedList.indexOfFirst { it.beatmapID == beatmap.beatmapID }

            if (centerIndex == -1) {
                sortedList
            } else {
                // 最多展示 9 个难度，但目标难度必须落在 1-7 号位：
                // 目标不能出现在第 8、9 位，否则渲染时会贴到面板底部（甚至被裁掉）。
                var start = (centerIndex - 4).coerceAtLeast(0)

                // 2. 敲定终点：从起点往后取8个跨度（保证总数为9），最大不能超过列表尾部
                var end = (start + 8).coerceAtMost(sortedList.lastIndex)

                // 3. 最终修正起点：从终点往前倒推8个跨度（处理“后面不足向前面借”的情况）
                start = (end - 8).coerceAtLeast(0)

                // 4. 如果目标被挤到第 8/9 位，把窗口再往左挪，最多只取到目标之后 2 个难度，
                //    保证目标最多位于第 7 位；目标本身就在列表尾部时窗口会相应缩短。
                if (centerIndex - start > 6) {
                    start = (centerIndex - 6).coerceAtLeast(0)
                    end = (start + 8).coerceAtMost(sortedList.lastIndex)
                }

                val views = sortedList.subList(start, end + 1)

                views.forEach { view ->
                    BeatmapUtil.applyBeatmapChanges(view, expected.mods)
                }

                AsyncMethodExecutor.awaitList(
                    views.map { v ->
                        Callable { calculateApiService.applyStarToBeatmap(v,
                            expected.mode.takeIfConvertable(v), expected.mods
                        ) }
                    }
                )

                // 插入标签 beatmapApiService.extendBeatmapTag(view)

                // 只把窗口内的难度交给渲染器，避免渲染器按完整列表重新计算窗口后
                // 又把目标放回第 8/9 位。
                views.toList()
            }
        }

        // BeatmapUtil.applyBeatmapChanges(beatmap, expected.mods)

        return PanelRParam(beatmapset, beatmap, expected, ppList, ppDistribution, beatmap.originalDetails.toMap())
    }

    data class MapStatisticsParam(val beatmapset: Beatmapset, val beatmap: Beatmap, val expected: Expected)

    data class PanelRParam(
        val beatmapset: Beatmapset,
        val beatmap: Beatmap,
        val expected: Expected,

        @field:JsonProperty("pp_list")
        val ppList: List<Double>,

        @field:JsonProperty("pp_distribution")
        val ppDistribution: CalculatePerformance,

        val original: Map<String, Any>,
    )

    data class Expected(
        val mode: OsuMode,
        val accuracy: Double,
        val combo: Int,
        val misses: Int,
        val mods: List<LazerMod>,

        @field:JsonProperty("is_lazer")
        val isLazer: Boolean = false,

        @field:JsonProperty("clock_rate")
        val clockRate: Double? = null,
    )

    companion object {
        private val kvRegex = "\\w+${PATTERN_EQUAL}\\S+".toRegex()

        fun getPPDistribution(
            beatmap: Beatmap,
            expected: Expected,
            calculateApiService: OsuCalculateApiService
        ): CalculatePerformance {
            val combo = expected.combo
            val mode = expected.mode
            val mods = expected.mods
            val isLazer = expected.isLazer

            return calculateApiService.getPerformanceFromAccuracy(
                beatmapID = beatmap.beatmapID,
                mode = mode,
                mods = mods,
                combo = combo,
                misses = expected.misses.takeIf { it > 0 },
                isLazer = isLazer,
                accuracy = expected.accuracy,
                clockRate = expected.clockRate,
            )
        }

        // 等于绘图模块的 calcMap
        // 注意，0 是 if fc，1-6是 fc，7-12是 nc，acc 分别是100 99 98 96 94 92
        fun getPPList(
            beatmap: Beatmap,
            expected: Expected,
            calculateApiService: OsuCalculateApiService
        ): List<Double> {
            val result = mutableListOf<Double>()
            val accArray: DoubleArray = doubleArrayOf(1.0, 0.99, 0.98, 0.96, 0.94, 0.92)

            val combo = expected.combo
            val mode = expected.mode
            val mods = expected.mods
            val isLazer = expected.isLazer

            result.add(
                calculateApiService.getPPFromAccuracy(
                    beatmapID = beatmap.beatmapID,
                    mode = mode,
                    mods = mods,
                    combo = combo,
                    misses = null,
                    isLazer = isLazer,
                    accuracy = expected.accuracy,
                    clockRate = expected.clockRate,
                )
            )

            val fcPP = calculateApiService.getPPFromAccuracies(
                beatmapID = beatmap.beatmapID,
                mode = mode,
                mods = mods,
                combo = combo,
                misses = null,
                isLazer = isLazer,
                accuracy = accArray,
                clockRate = expected.clockRate,
            )
            result.addAll(fcPP)
            if (expected.misses > 0) {
                result.addAll(
                    calculateApiService.getPPFromAccuracies(
                        beatmapID = beatmap.beatmapID,
                        mode = mode,
                        mods = mods,
                        combo = combo,
                        misses = expected.misses,
                        isLazer = isLazer,
                        accuracy = accArray,
                    )
                )
            } else {
                result.addAll(fcPP)
            }
            return result
        }
    }
}
