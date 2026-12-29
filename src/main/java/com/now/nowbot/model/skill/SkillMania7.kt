package com.now.nowbot.model.skill

import com.now.nowbot.model.beatmapParse.HitObject
import com.now.nowbot.model.beatmapParse.hitObject.HitObjectType
import com.now.nowbot.model.beatmapParse.parse.ManiaBeatmapAttributes
import com.now.nowbot.model.skill.SkillMania7.Finger.*
import com.now.nowbot.model.skill.SkillMania7.Hand.*
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sqrt

/**
 * SkillMania7 —— 以“手指操作”而不是“键型”为起点的 mania 技能模型。
 *
 * 设计来源见 `docs/skill7.md`：
 *
 * 1. 每个手指只有三种操作：按下（PRESS）、保持（HOLD，仅 LN 的 body）、松开（RELEASE，仅 LN 的尾）。
 *    rice 的松开与按下在同一瞬间，不单独建 RELEASE action；否则每个 rice 都会被算成 Short-LN。
 * 2. 相邻手指之间的操作按时间关系分成三类：
 *    - 同时刻：指数核 `(1/s)e^(-x/s)`，对应 Chord / Alternating / Hand Lock / Wrist-Release / Coordinate。
 *    - 相近时刻：对数正态核，峰值在 180 BPM 的 1/4 拍（333.33 ms），对应 Stream / Alt-Release / Finger-Release。
 *    - 同轨道：半正态核，均值 0、定义域从 35 ms 起（0~35 ms 取 35 ms 的值），对应 Jack / Shield / Short-LN / Reverse-Shield。
 * 3. 只有同一只手内、指序相邻的两根手指参与计算；非相邻手指、跨手手指不计算。
 * 4. 每个物件只找相邻手指上的最近物件，且同一对 action 只计一次，避免 A→B 与 B→A 重复。
 *    LN 的头/尾瞬间优先归入 PRESS/RELEASE 组合，HOLD 只在 (head, tail) 内部参与，避免同一个 LN 被同时算两次。
 * 5. 12 种操作按 6 个技能分组（见 [subDimensionGroups]；按 2026-12 的 28 张标定谱面修订）：
 *    - Rice = Chord + Stream
 *    - Stamina = Fatigue
 *    - Speed = Jack + Shield
 *    - LN = Wrist-Release + Finger-Release + Reverse-Shield
 *    - Coordination = Hand Lock + Alternating
 *    - Precision = Short-LN + Alt-Release
 *    Coordinate（松开+保持）在目标里是噪声，权重 0，不进入任何维度。
 * 6. 每个 NoteType 都用“滑窗峰值”取代表值（漏积分后取全图最大值），不封顶、也不随总时长增长。
 *    不能用 `0.95^n` 的降序加权和：它在权重 < 0.001 时截断，等于给每一项都加了 19.98·max 的硬上限。
 *
 * 与 SkillMania6 的差别：
 * - SkillMania6 先按 41.67 ms 链式分组得到“和弦”，再在 action 之间找键型；
 *   SkillMania7 不再做 chord 分组，而是直接对相邻手指的 action 求值。
 * - SkillMania7 的“最近物件”是按 action 的时间距离找的，不是按“下一个 action”找的。
 * - 指数核/对数正态核/半正态核的常数是设计初值，后续可用 TestService 导出的 CSV 重新拟合。
 */
class SkillMania7(
    attr: ManiaBeatmapAttributes,
    val isIIDXStyle: Boolean = true,
    private val spaceStyle: Byte = 2,
    private val pinkyStyle: Byte = 2,
) : Skill6() {

    private val totalKey: Int = attr.cs.toInt()

    private val sortedNotes: List<HitObject> = attr.hitObjects
        .sortedWith(compareBy({ it.startTime }, { it.column }))

    private enum class Hand {
        LEFT, RIGHT, BOTH
    }

    private enum class Finger {
        THUMB, INDEX, MIDDLE, RING, PINKY
    }

    private enum class Operation {
        PRESS, HOLD, RELEASE
    }

    /**
     * 13 个 NoteType 与 SkillMania6 一样用 `a * x^b` 做单类拟合。
     * 目前 a/b 都是 1.0，等 CSV 基准出来后再替换；这样不会把未标定的常数伪装成“调好的参数”。
     */
    private enum class NoteType(
        val index: Int,
        val abbr: String,
        val evalA: Double,
        val evalB: Double,
    ) {
        CHORD(0, "CH", 1.0, 1.0),
        ALTERNATING(1, "ALT", 1.0, 1.0),
        STREAM(2, "STR", 1.0, 1.0),

        FATIGUE(3, "FAT", 1.0, 1.0),

        JACK(4, "JCK", 1.0, 1.0),
        SHIELD(5, "SHD", 1.0, 1.0),

        WRIST_RELEASE(6, "WRL", 1.0, 1.0),
        ALT_RELEASE(7, "ALR", 1.0, 1.0),
        FINGER_RELEASE(8, "FGR", 1.0, 1.0),

        HAND_LOCK(9, "HL", 1.0, 1.0),
        COORDINATE(10, "CRD", 1.0, 1.0),

        SHORT_LN(11, "SLN", 1.0, 1.0),
        REVERSE_SHIELD(12, "RS", 1.0, 1.0),
    }

    private class NoteData(
        private val values: DoubleArray = DoubleArray(NoteType.entries.size),
    ) {
        var time: Int = 0

        operator fun get(type: NoteType): Double = values[type.index]

        operator fun set(type: NoteType, value: Double) {
            values[type.index] = value
        }

        fun add(type: NoteType, value: Double) {
            values[type.index] += value
        }

        fun add(other: NoteData) {
            for (i in values.indices) {
                values[i] += other.values[i]
            }
        }

        fun divide(divisor: Double) {
            if (divisor == 0.0) return
            for (i in values.indices) {
                values[i] /= divisor
            }
        }

        fun flatten(): List<Double> = values.toList()
    }

    /** 一根手指上的一次操作。HOLD 的 [time, endTime] 表示按住区间。 */
    private data class FingerAction(
        val id: Int,
        val column: Int,
        val hand: Hand,
        val finger: Finger,
        val operation: Operation,
        val time: Int,
        val endTime: Int,
        val isLong: Boolean,
    )

    /** 疲劳曲线上的一个采样点：某个时刻按下若干键之后的瞬时疲劳原始值。 */
    private data class FatigueSample(val time: Int, val value: Double)

    /**
     * 一个操作对的代表事件。
     *
     * `primaryType` 用于同时刻/同轨道，`secondaryType` 用于相近时刻；
     * 同一个操作对可能同时产生两者（例如 dt=0 的按下+按下是 Chord，dt≈333ms 的同一组合是 Stream）。
     */
    private data class PairEvent(
        val time: Int,
        val hand: Hand?,
        val primaryType: NoteType? = null,
        val primaryWeight: Double = 0.0,
        val secondaryType: NoteType? = null,
        val secondaryWeight: Double = 0.0,
    )

    private fun space(): Pair<Hand, Finger> = when (spaceStyle) {
        1.toByte() -> LEFT to THUMB
        2.toByte() -> RIGHT to THUMB
        else -> BOTH to THUMB
    }

    /**
     * 键数 -> 每一列的 (手, 指)。
     *
     * 8K IIDX 的 7+1K 布局额外用 `pinkyStyle` 选择最外侧小指属于左手还是右手：
     * 1 = 左手小指，2 = 右手小指（默认）。
     */
    private val playStyle: List<Pair<Hand, Finger>> = buildPlayStyle(totalKey)

    private fun buildPlayStyle(totalKey: Int): List<Pair<Hand, Finger>> {
        val space = space()
        return when (totalKey) {
            1 -> listOf(BOTH to THUMB)
            2 -> listOf(
                LEFT to INDEX,
                RIGHT to INDEX,
            )

            3 -> listOf(
                LEFT to INDEX,
                space,
                RIGHT to INDEX,
            )

            4 -> listOf(
                LEFT to MIDDLE,
                LEFT to INDEX,
                RIGHT to INDEX,
                RIGHT to MIDDLE,
            )

            5 -> listOf(
                LEFT to MIDDLE,
                LEFT to INDEX,
                space,
                RIGHT to INDEX,
                RIGHT to MIDDLE,
            )

            6 -> listOf(
                LEFT to RING,
                LEFT to MIDDLE,
                LEFT to INDEX,
                RIGHT to INDEX,
                RIGHT to MIDDLE,
                RIGHT to RING,
            )

            7 -> listOf(
                LEFT to RING,
                LEFT to MIDDLE,
                LEFT to INDEX,
                space,
                RIGHT to INDEX,
                RIGHT to MIDDLE,
                RIGHT to RING,
            )

            8 -> if (isIIDXStyle) {
                val scratch = if (pinkyStyle == 1.toByte()) LEFT to PINKY else RIGHT to PINKY
                listOf(
                    scratch,
                    LEFT to RING,
                    LEFT to MIDDLE,
                    LEFT to INDEX,
                    space,
                    RIGHT to INDEX,
                    RIGHT to MIDDLE,
                    RIGHT to RING,
                )
            } else {
                listOf(
                    LEFT to PINKY,
                    LEFT to RING,
                    LEFT to MIDDLE,
                    LEFT to INDEX,
                    RIGHT to INDEX,
                    RIGHT to MIDDLE,
                    RIGHT to RING,
                    RIGHT to PINKY,
                )
            }

            9 -> listOf(
                LEFT to PINKY,
                LEFT to RING,
                LEFT to MIDDLE,
                LEFT to INDEX,
                space,
                RIGHT to INDEX,
                RIGHT to MIDDLE,
                RIGHT to RING,
                RIGHT to PINKY,
            )

            10 -> listOf(
                LEFT to PINKY,
                LEFT to RING,
                LEFT to MIDDLE,
                LEFT to INDEX,
                LEFT to THUMB,
                RIGHT to THUMB,
                RIGHT to INDEX,
                RIGHT to MIDDLE,
                RIGHT to RING,
                RIGHT to PINKY,
            )

            // 10K2S
            12 -> listOf(
                LEFT to PINKY,
                LEFT to PINKY,
                LEFT to RING,
                LEFT to MIDDLE,
                LEFT to INDEX,
                LEFT to THUMB,
                RIGHT to THUMB,
                RIGHT to INDEX,
                RIGHT to MIDDLE,
                RIGHT to RING,
                RIGHT to PINKY,
                RIGHT to PINKY,
            )

            14 -> if (spaceStyle == 1.toByte()) {
                // DP 14
                listOf(
                    LEFT to PINKY,
                    LEFT to RING,
                    LEFT to PINKY,
                    LEFT to MIDDLE,
                    LEFT to THUMB,
                    LEFT to INDEX,
                    LEFT to THUMB,
                    RIGHT to THUMB,
                    RIGHT to INDEX,
                    RIGHT to THUMB,
                    RIGHT to MIDDLE,
                    RIGHT to PINKY,
                    RIGHT to RING,
                    RIGHT to PINKY,
                )
            } else {
                // EZ2AC 14
                listOf(
                    LEFT to PINKY,
                    LEFT to RING,
                    LEFT to MIDDLE,
                    LEFT to INDEX,
                    LEFT to THUMB,
                    BOTH to INDEX,
                    BOTH to INDEX,
                    BOTH to INDEX,
                    BOTH to INDEX,
                    RIGHT to THUMB,
                    RIGHT to INDEX,
                    RIGHT to MIDDLE,
                    RIGHT to RING,
                    RIGHT to PINKY,
                )
            }

            16 -> if (spaceStyle == 1.toByte()) {
                // DP 16
                listOf(
                    LEFT to PINKY,
                    LEFT to PINKY,
                    LEFT to RING,
                    LEFT to PINKY,
                    LEFT to MIDDLE,
                    LEFT to THUMB,
                    LEFT to INDEX,
                    LEFT to THUMB,
                    RIGHT to THUMB,
                    RIGHT to INDEX,
                    RIGHT to THUMB,
                    RIGHT to MIDDLE,
                    RIGHT to PINKY,
                    RIGHT to RING,
                    RIGHT to PINKY,
                    RIGHT to PINKY,
                )
            } else {
                // EZ2AC 16
                listOf(
                    LEFT to PINKY,
                    LEFT to PINKY,
                    LEFT to RING,
                    LEFT to MIDDLE,
                    LEFT to INDEX,
                    LEFT to THUMB,
                    BOTH to INDEX,
                    BOTH to INDEX,
                    BOTH to INDEX,
                    BOTH to INDEX,
                    RIGHT to THUMB,
                    RIGHT to INDEX,
                    RIGHT to MIDDLE,
                    RIGHT to RING,
                    RIGHT to PINKY,
                    RIGHT to PINKY,
                )
            }

            18 -> if (spaceStyle == 1.toByte()) {
                // 10K8K
                listOf(
                    LEFT to PINKY,
                    LEFT to RING,
                    LEFT to MIDDLE,
                    LEFT to INDEX,
                    LEFT to PINKY,
                    LEFT to RING,
                    LEFT to MIDDLE,
                    LEFT to INDEX,
                    LEFT to THUMB,
                    RIGHT to THUMB,
                    RIGHT to INDEX,
                    RIGHT to MIDDLE,
                    RIGHT to RING,
                    RIGHT to PINKY,
                    RIGHT to INDEX,
                    RIGHT to MIDDLE,
                    RIGHT to RING,
                    RIGHT to PINKY,
                )
            } else {
                // 9K9K
                listOf(
                    LEFT to PINKY,
                    LEFT to PINKY,
                    LEFT to RING,
                    LEFT to RING,
                    LEFT to MIDDLE,
                    LEFT to MIDDLE,
                    LEFT to INDEX,
                    LEFT to INDEX,
                    LEFT to THUMB,
                    RIGHT to THUMB,
                    RIGHT to INDEX,
                    RIGHT to INDEX,
                    RIGHT to MIDDLE,
                    RIGHT to MIDDLE,
                    RIGHT to RING,
                    RIGHT to RING,
                    RIGHT to PINKY,
                    RIGHT to PINKY,
                )
            }

            else -> List(totalKey) { BOTH to INDEX }
        }
    }

    /** 同轨道连续音符，用于 Jack / Shield / Short-LN / Reverse-Shield。 */
    private val notesByColumn: List<List<HitObject>> = List(totalKey) { column ->
        sortedNotes.filter { it.column == column }
    }

    private val actionsByColumn: List<List<FingerAction>> = buildActions()

    /**
     * 同一只手内、指序相邻的列对。
     *
     * 例如 4K 是 (0,1) 与 (2,3)，不会把左食指 1 和右食指 2 当成相邻；
     * 8K IIDX 的右小指在 0 列，仍会和右无名指 7 列相邻。
     */
    private val adjacentPairs: List<Pair<Int, Int>> = buildAdjacentPairs()

    private fun isLong(note: HitObject): Boolean =
        note.type != HitObjectType.CIRCLE && (note.endTime - note.startTime) > MIN_LONG_MS

    private fun buildActions(): List<List<FingerAction>> {
        val result = List(totalKey) { mutableListOf<FingerAction>() }
        var id = 0

        for (note in sortedNotes) {
            val column = note.column
            if (column !in 0 until totalKey) continue

            val position = playStyle.getOrNull(column) ?: continue
            val long = isLong(note)
            val start = note.startTime
            val end = if (long) note.endTime else start

            result[column].add(
                FingerAction(
                    id = id++,
                    column = column,
                    hand = position.first,
                    finger = position.second,
                    operation = Operation.PRESS,
                    time = start,
                    endTime = start,
                    isLong = long,
                )
            )

            if (long) {
                result[column].add(
                    FingerAction(
                        id = id++,
                        column = column,
                        hand = position.first,
                        finger = position.second,
                        operation = Operation.HOLD,
                        time = start,
                        endTime = end,
                        isLong = true,
                    )
                )
                result[column].add(
                    FingerAction(
                        id = id++,
                        column = column,
                        hand = position.first,
                        finger = position.second,
                        operation = Operation.RELEASE,
                        time = end,
                        endTime = end,
                        isLong = true,
                    )
                )
            }
        }

        return result
    }

    private fun buildAdjacentPairs(): List<Pair<Int, Int>> {
        val result = mutableListOf<Pair<Int, Int>>()

        for (hand in listOf(Hand.LEFT, Hand.RIGHT)) {
            val columns = playStyle.indices.filter { playStyle[it].first == hand }
            if (columns.size < 2) continue

            // 按手指顺序排，而不是按列顺序排，才能处理 8K IIDX 的 0 列右小指。
            val sorted = columns.sortedWith(
                compareBy<Int> { playStyle[it].second.ordinal }.thenBy { it }
            )

            for (i in 0 until sorted.lastIndex) {
                val a = sorted[i]
                val b = sorted[i + 1]

                // 同一根手指在 10K2S 等布局里可能占两列，这不是“相邻手指”。
                if (playStyle[a].second == playStyle[b].second) continue
                result.add(a to b)
            }
        }

        return result
    }

    // 注意：Kotlin 的属性初始化按声明顺序执行。[fatigueTimeline] 必须早于 [dataList]，
    // 因为 dataList 的初始化会调用 buildData，而 buildData 要读 fatigueTimeline。
    /**
     * 疲劳（Stamina）曲线。
     *
     * 用**漏积分器** `f ← f·0.5^(dt/τ) + load`，而不是凸组合 EMA `f ← f·(1-α) + load·α`：
     * 凸组合的不动点恒为 `load`，与 dt 无关，任何足够长的谱面都会收敛到同一个常数；
     * 漏积分器的不动点是 `load / (1 - 0.5^(dt/τ)) ∝ 1/dt`，才真正反映密度。
     *
     * 这里**不设上界**：耐力就是“峰值持续负荷”，量级由 τ 和 load 决定，
     * 后续用 [NoteType.evalA]/[NoteType.evalB] 的 `a·x^b` 标定，而不是 clamp。
     * 长图偏置由下面的“取全图峰值”消除，和封顶无关。
     */
    private val fatigueTimeline: List<FatigueSample> = buildFatigueTimeline()

    /** 全图疲劳峰值：既不受时长影响，也不需要人为截断。 */
    private val fatiguePeak: Double = fatigueTimeline.maxOfOrNull { it.value } ?: 0.0

    private val dataList: List<NoteData> = buildData(
        (buildAdjacentEvents() + buildSameTrackEvents()).sortedBy { it.time }
    )

    /**
     * 黄金分割归一化用的时间窗：333.33 ms。
     *
     * 每个窗内按子维度求和；FATIGUE 是状态量，取窗口内最大值而不是求和。
     */
    private val starWindows: List<NoteData> = buildStarWindows()

    private fun buildStarWindows(): List<NoteData> {
        if (dataList.isEmpty()) return emptyList()

        return dataList
            .groupBy { (it.time / STAR_WINDOW_MS).toInt() }
            .values
            .map { items ->
                val sum = NoteData()
                for (item in items) {
                    for (type in NoteType.entries) {
                        val value = item[type]
                        if (type == NoteType.FATIGUE) {
                            if (value > sum[type]) sum[type] = value
                        } else {
                            sum.add(type, value)
                        }
                    }
                }
                sum
            }
    }

    /** 每个子维度最难的 20 个窗口的平均值（61.8% 分量）。 */
    private val top20Values: List<Double> = NoteType.entries.map { type ->
        val values = starWindows.map { it[type] }.sortedDescending()
        val take = min(TOP_SECTIONS, values.size)
        if (take == 0) 0.0 else values.take(take).average()
    }

    /** 每个子维度从第 21 名起再取 100 个窗口，直接求和（38.2% 分量，不开根号）。 */
    private val tailSumValues: List<Double> = NoteType.entries.map { type ->
        val sorted = starWindows.map { it[type] }.sortedDescending()
        val from = min(TOP_SECTIONS, sorted.size)
        val to = min(from + TAIL_SECTIONS, sorted.size)
        if (to <= from) 0.0 else sorted.subList(from, to).sum()
    }

    private fun buildAdjacentEvents(): List<PairEvent> {
        val events = mutableListOf<PairEvent>()
        val seen = HashSet<Long>()

        for ((columnA, columnB) in adjacentPairs) {
            val actionsA = actionsByColumn[columnA]
            val actionsB = actionsByColumn[columnB]

            for (a in actionsA) {
                val b = nearest(a, actionsB) ?: continue
                addPair(events, seen, a, b)
            }

            // 反向再找一次，保证两侧的“最近物件”都参与；重复的 action 对由 seen 去重。
            for (b in actionsB) {
                val a = nearest(b, actionsA) ?: continue
                addPair(events, seen, a, b)
            }
        }

        return events
    }

    private fun addPair(
        out: MutableList<PairEvent>,
        seen: MutableSet<Long>,
        a: FingerAction,
        b: FingerAction,
    ) {
        val low = min(a.id, b.id).toLong()
        val high = max(a.id, b.id).toLong()
        val key = (low shl 32) or high
        if (!seen.add(key)) return

        val distance = distance(a, b)
        if (distance == Int.MAX_VALUE) return

        val primary = sameMomentType(a.operation, b.operation, distance)
        val secondary = nearMomentType(a.operation, b.operation)
        if (primary == null && secondary == null) return

        val primaryWeight = if (primary != null) exponentialWeight(distance) else 0.0
        val secondaryPeak = if (secondary == NoteType.ALT_RELEASE) ALT_RELEASE_PEAK_MS else LOG_NORMAL_PEAK_MS
        val secondaryWeight = if (secondary != null) logNormalWeight(distance, secondaryPeak) else 0.0
        if (primaryWeight < MIN_WEIGHT && secondaryWeight < MIN_WEIGHT) return

        val time = when {
            a.operation == Operation.HOLD -> b.time
            b.operation == Operation.HOLD -> a.time
            else -> max(a.time, b.time)
        }

        val hand = if (a.hand == b.hand) a.hand else null
        out.add(
            PairEvent(
                time = time,
                hand = hand,
                primaryType = primary,
                primaryWeight = primaryWeight,
                secondaryType = secondary,
                secondaryWeight = secondaryWeight,
            )
        )
    }

    private fun nearest(source: FingerAction, candidates: List<FingerAction>): FingerAction? {
        var best: FingerAction? = null
        var bestDistance = Int.MAX_VALUE

        for (candidate in candidates) {
            // HOLD 与 HOLD 是无效组合，不参与最近物件比较。
            if (source.operation == Operation.HOLD && candidate.operation == Operation.HOLD) continue

            val d = distance(source, candidate)
            if (d < bestDistance) {
                best = candidate
                bestDistance = d
            } else if (d == bestDistance && preferred(candidate, best)) {
                best = candidate
            }
        }

        return best
    }

    /** 距离相同时，优先按下、其次松开、最后保持；避免同一时刻的按下+保持抢掉按下+按下。 */
    private fun preferred(candidate: FingerAction, current: FingerAction?): Boolean {
        if (current == null) return true

        val candidatePriority = operationPriority(candidate.operation)
        val currentPriority = operationPriority(current.operation)
        if (candidatePriority != currentPriority) return candidatePriority < currentPriority

        return candidate.time < current.time
    }

    private fun operationPriority(operation: Operation): Int = when (operation) {
        Operation.PRESS -> 0
        Operation.RELEASE -> 1
        Operation.HOLD -> 2
    }

    /**
     * 两个 action 的时间距离。
     *
     * HOLD 是区间而不是点：如果另一个 action 落在 (start, end) 内，距离为 0；
     * 否则取到两个端点的最小距离再加 1，保证“按下+保持”不会在 LN 头这一瞬间
     * 和“按下+按下”抢同一个时刻（头瞬间优先给 Chord）。
     */
    private fun distance(a: FingerAction, b: FingerAction): Int {
        if (a.operation == Operation.HOLD && b.operation == Operation.HOLD) return Int.MAX_VALUE
        if (a.operation == Operation.HOLD) return distanceToHold(b, a)
        if (b.operation == Operation.HOLD) return distanceToHold(a, b)
        return abs(a.time - b.time)
    }

    private fun distanceToHold(event: FingerAction, hold: FingerAction): Int {
        val t = event.time
        if (t > hold.time && t < hold.endTime) return 0

        // LN 头和尾这一瞬间不把 HOLD 当成“正在按住”，否则同一个 LN 会被同时算成
        // 按下+按下（Chord）和 按下+保持（Hand Lock），或者松开+松开与松开+保持。
        if (t == hold.time || t == hold.endTime) return Int.MAX_VALUE

        return min(abs(t - hold.time), abs(t - hold.endTime)) + 1
    }

    /**
     * 同一时刻的操作对。
     *
     * 指数核在 1/2 拍（180 BPM ≈ 167 ms）处仍有 `4·e^(-167/50) ≈ 0.14` 的残值，
     * 如果只靠核衰减，相邻轨道的 1/2 交替会被算成“同时刻”。因此这一类统一要求
     * `|Δt| ≤ [SAME_MOMENT_MAX_DT_MS]`，超出后交给 [nearMomentType]：
     * - 按下+按下、按下+松开、松开+按下、松开+松开 会落到 STREAM / ALT_RELEASE / FINGER_RELEASE；
     * - 涉及 HOLD 的（锁手、协调）在“同时刻”之外没有相近时刻的对应物，直接不计。
     */
    private fun sameMomentType(a: Operation, b: Operation, distanceMs: Int): NoteType? {
        if (distanceMs > SAME_MOMENT_MAX_DT_MS) return null

        return when {
            a == Operation.PRESS && b == Operation.PRESS -> NoteType.CHORD
            a == Operation.PRESS && b == Operation.RELEASE -> NoteType.ALTERNATING
            a == Operation.RELEASE && b == Operation.PRESS -> NoteType.ALTERNATING
            a == Operation.PRESS && b == Operation.HOLD -> NoteType.HAND_LOCK
            a == Operation.HOLD && b == Operation.PRESS -> NoteType.HAND_LOCK
            a == Operation.RELEASE && b == Operation.RELEASE -> NoteType.WRIST_RELEASE
            a == Operation.RELEASE && b == Operation.HOLD -> NoteType.COORDINATE
            a == Operation.HOLD && b == Operation.RELEASE -> NoteType.COORDINATE
            else -> null
        }
    }

    private fun nearMomentType(a: Operation, b: Operation): NoteType? = when {
        a == Operation.PRESS && b == Operation.PRESS -> NoteType.STREAM
        a == Operation.PRESS && b == Operation.RELEASE -> NoteType.ALT_RELEASE
        a == Operation.RELEASE && b == Operation.PRESS -> NoteType.ALT_RELEASE
        a == Operation.RELEASE && b == Operation.RELEASE -> NoteType.FINGER_RELEASE
        else -> null
    }

    /**
     * 同轨道连续音符。
     *
     * 关键约束：前一个物件 A 对后一个物件 B 只能贡献“A 的 rice 单点”或“A 的 LN 尾巴”，
     * **LN 的 head 不能拿来和后一个物件计算**。因此：
     * - A 是 rice：A 的单点 + B 的按下 -> Jack（B 短）或 Shield（B 长）。
     * - A 是 LN：只允许 A 的尾巴 + B 的按下 -> Reverse-Shield；不再产生 Jack/Shield。
     * - A 的 LN 尾巴在 B 的按下之后（同轨重叠）时，A 不能当作“前一个物件”，跳过这组。
     * - 长键自己的按下+松开 -> Short-LN；这是同一个物件内部的操作，不属于 A→B。
     */
    private fun buildSameTrackEvents(): List<PairEvent> {
        val events = mutableListOf<PairEvent>()

        for (column in 0 until totalKey) {
            val notes = notesByColumn[column]
            if (notes.isEmpty()) continue

            val hand = playStyle.getOrNull(column)?.first

            for (i in 0 until notes.lastIndex) {
                val previous = notes[i]
                val current = notes[i + 1]

                if (!isLong(previous)) {
                    // A 是 rice：用 A 的单点（startTime）和 B 的按下比较。
                    val pressInterval = current.startTime - previous.startTime
                    val pressType = if (isLong(current)) NoteType.SHIELD else NoteType.JACK
                    events.add(
                        PairEvent(
                            time = current.startTime,
                            hand = hand,
                            primaryType = pressType,
                            primaryWeight = halfNormalWeight(pressInterval),
                        )
                    )
                } else if (current.startTime >= previous.endTime) {
                    // A 是 LN：只把 A 的尾巴（endTime）和 B 的按下比较，LN 头不参与。
                    val releaseInterval = current.startTime - previous.endTime
                    events.add(
                        PairEvent(
                            time = current.startTime,
                            hand = hand,
                            primaryType = NoteType.REVERSE_SHIELD,
                            primaryWeight = halfNormalWeight(releaseInterval),
                        )
                    )
                }
                // A 是 LN 且 B 在 A 的尾巴之前按下：A 不构成“前一个物件”，跳过。
            }

            // 每个长键的按下+松开，代表“短面”的持续时间（同一个物件内部）。
            for (note in notes) {
                if (!isLong(note)) continue

                events.add(
                    PairEvent(
                        time = note.startTime,
                        hand = hand,
                        primaryType = NoteType.SHORT_LN,
                        primaryWeight = halfNormalWeight(note.endTime - note.startTime),
                    )
                )
            }
        }

        return events
    }

    private fun buildData(events: List<PairEvent>): List<NoteData> {
        val result = ArrayList<NoteData>(events.size)

        // 疲劳曲线是独立于键型事件的状态量，这里只按时间取“当前值”喂给图表/窗口聚合。
        var fatigueIndex = 0
        var fatigueNow = 0.0

        for (event in events) {
            while (fatigueIndex < fatigueTimeline.size && fatigueTimeline[fatigueIndex].time <= event.time) {
                fatigueNow = fatigueTimeline[fatigueIndex].value
                fatigueIndex++
            }

            val data = NoteData()
            data.time = event.time

            event.primaryType?.let { data.add(it, event.primaryWeight) }
            event.secondaryType?.let { data.add(it, event.secondaryWeight) }

            data[NoteType.FATIGUE] = fatigueNow
            result.add(data)
        }

        return result
    }

    private fun buildFatigueTimeline(): List<FatigueSample> {
        // 每只手一个漏积分器。BOTH 单独成道：1K 和 DP 的中置列没有归到 LEFT/RIGHT，
        // 只合并左右手会让这些谱面的疲劳恒为 0。
        val hands = Hand.entries
        val raw = DoubleArray(hands.size)
        val lastTime = IntArray(hands.size) { -1 }

        val presses = sortedNotes
            .filter { playStyle.getOrNull(it.column) != null }
            .groupBy { it.startTime }
            .toSortedMap()

        val result = ArrayList<FatigueSample>(presses.size)

        for ((time, notes) in presses) {
            // 先把每只手衰减到当前时刻，[raw] 始终表示“此刻的疲劳”。
            for (h in hands.indices) {
                if (lastTime[h] < 0) continue
                val dt = (time - lastTime[h]).coerceAtLeast(0).toDouble()
                raw[h] *= 0.5.pow(dt / FATIGUE_HALF_LIFE_MS)
                lastTime[h] = time
            }

            // 同一时刻同一只手的多个键合并成一个 chord，按键数加权。
            for ((hand, chord) in notes.groupBy { playStyle[it.column].first }) {
                val h = hand.ordinal
                lastTime[h] = time
                raw[h] += fatigueLoad(chord.size)
            }

            result.add(FatigueSample(time, raw.max()))
        }

        return result
    }

    /** 单次按下的负荷：1 键 = 1.0，同一只手上每多压 1 键 +0.2。 */
    private fun fatigueLoad(chord: Int): Double =
        1.0 + CHORD_FATIGUE_BONUS * (chord - 1).coerceAtLeast(0)

    /**
     * 指数核：f(x) = (1/s)e^(-x/s)，x 以 ms 计。
     * 乘 1000 是为了让 1/ms 的量纲和另外两个核在同一个数量级。
     */
    private fun exponentialWeight(distanceMs: Int): Double {
        val x = distanceMs.toDouble().coerceAtLeast(0.0)
        return KERNEL_SCALE / EXPONENTIAL_SCALE_MS * exp(-x / EXPONENTIAL_SCALE_MS)
    }

    /**
     * 对数正态核：
     * f(x) = 1/(x σ √(2π)) · exp(-(ln x - μ)^2 / (2σ^2))。
     *
     * 注意对数正态的峰值在 exp(μ - σ^2)，所以 μ 要写成 ln(peak) + σ^2，
     * 这样峰值才落在 180 BPM 的 1/4 拍（333.33 ms）上。
     */
    private fun logNormalWeight(distanceMs: Int, peakMs: Double = LOG_NORMAL_PEAK_MS): Double {
        if (distanceMs <= 0) return 0.0

        val x = distanceMs.toDouble()
        val mu = ln(peakMs) + LOG_NORMAL_SIGMA * LOG_NORMAL_SIGMA
        val z = (ln(x) - mu) / LOG_NORMAL_SIGMA
        val density = 1.0 / (x * LOG_NORMAL_SIGMA * sqrt(2.0 * PI)) * exp(-0.5 * z * z)
        return KERNEL_SCALE * density
    }

    /**
     * 半正态核：f(x) = √(2/π)(1/s)e^(-x²/(2s²))，x >= 35 ms；0~35 ms 取 35 ms 的值。
     * 用于同轨道的连续按下/释放。
     */
    private fun halfNormalWeight(distanceMs: Int): Double {
        val x = max(distanceMs.toDouble(), MIN_HALF_NORMAL_MS)
        val coefficient = sqrt(2.0 / PI) / HALF_NORMAL_SIGMA_MS
        return KERNEL_SCALE * coefficient * exp(-x * x / (2.0 * HALF_NORMAL_SIGMA_MS * HALF_NORMAL_SIGMA_MS))
    }

    /** 5 s 窗口的平均值，只用于图表；技能值用下面的滑窗峰值 [peakByType]。 */
    private val graphWindows: List<NoteData> = buildWindows(dataList)

    private fun buildWindows(data: List<NoteData>): List<NoteData> {
        if (data.isEmpty()) return emptyList()

        val windowSize = calculateUnit
        val startWindow = data.first().time / windowSize
        val endWindow = data.last().time / windowSize
        val grouped = data.groupBy { it.time / windowSize }
        val result = ArrayList<NoteData>()

        for (window in startWindow..endWindow) {
            val value = NoteData()
            value.time = window * windowSize
            val items = grouped[window]

            if (items != null) {
                items.forEach { value.add(it) }
                value.divide(items.size.toDouble())
            }

            result.add(value)
        }

        return result
    }

    /**
     * 每一类（除 Fatigue 外）的“滑窗峰值”：对时间做漏积分，然后取全图最大值。
     *
     * 取代原来的 `aggregate(0.95)`。那个写法的衰减项在 `weight < 0.001` 时 break，
     * 最多只累加 135 项，因此**结构性封顶**在 `19.98034 · max(weight)`：
     * 指数核的 `max(weight)` 恒为 `KERNEL_SCALE / EXPONENTIAL_SCALE_MS = 4.0`，
     * 所以只要谱面里有 135 个同时刻事件，CHORD / ALTERNATING / HAND_LOCK /
     * WRIST_RELEASE / COORDINATE 就全部读出 79.9213——效果和 clamp 完全一样。
     *
     * 这里换成峰值强度：结果 ∝ 单位时间内该类事件的权重之和，
     * 没有上限（不会因为 135 项截断而饱和），也不会随总时长增长（取峰值而不是求和）。
     */
    private val peakByType: DoubleArray = buildPeaks()

    private fun buildPeaks(): DoubleArray {
        val peaks = DoubleArray(NoteType.entries.size)
        val state = DoubleArray(NoteType.entries.size)
        var lastTime = 0
        var hasLast = false

        for (data in dataList) {
            val dt = if (hasLast) (data.time - lastTime).coerceAtLeast(0).toDouble() else 0.0
            val decay = 0.5.pow(dt / PEAK_WINDOW_HALF_LIFE_MS)

            for (type in NoteType.entries) {
                if (type == NoteType.FATIGUE) continue

                val next = state[type.index] * decay + data[type]
                state[type.index] = next
                if (next > peaks[type.index]) peaks[type.index] = next
            }

            lastTime = data.time
            hasLast = true
        }

        return peaks
    }

    override val bases: List<Double> = NoteType.entries.map { type ->
        val raw = when (type) {
            // 疲劳是状态量，取全图峰值而不是求和：长图不会因为累计更多而更大，也不需要封顶。
            NoteType.FATIGUE -> fatiguePeak
            else -> peakByType[type.index]
        }

        raw.square(type.evalA, type.evalB)
    }

    /**
     * 6 维之前的所有子维度（12 个操作 + Fatigue），顺序与 [NoteType] 一致。
     * CSV 里按 [subDimensionGroups] 分组挂在各自的维度后面导出；不属于任何维度的
     * `COORDINATE` 只在这里保留，不导出。
     */
    val subDimensions: List<Double>
        get() = bases

    /**
     * 6 维的“原始组和”（等权，不做 0.6/0.3/0.1 之类的未标定加权）。
     *
     * 分组见 [subDimensionGroups]；带权重的标定值见 docs/skill7-calibration.md。
     */
    val groupSums: List<Double>
        get() = subDimensionGroups.map { group -> group.sumOf { bases[it] } }

    /**
     * 兼容 Skill6 的 6 维输出：使用标定后的六维（RC / ST / SP / LN / CO / PR），
     * 量级与 SkillMania6 的面板、段位换算一致。
     */
    override val skills: List<Double>
        get() = calibratedSkills

    /** 按 docs/skill7-calibration.md 标定后的六维（RC / ST / SP / LN / CO / PR）。 */
    val calibratedSkills: List<Double>
        get() = SkillMania7Calibration.skills(subDimensions)

    /** 「最难 20 个窗口」分量的六维。 */
    val top20Skills: List<Double>
        get() = SkillMania7Calibration.skills(top20Values)

    /** 「第 21 名起再取 100 个窗口求和」分量的六维。 */
    val sumSkills: List<Double>
        get() = SkillMania7Calibration.skills(tailSumValues)

    /** 黄金分割额定星数：0.618 × top20 星数 + 0.382 × 尾部 100 点求和星数。 */
    val ratedStar: Double
        get() = SkillMania7Calibration.mixedStar(
            SkillMania7Calibration.ratingOf(top20Skills),
            SkillMania7Calibration.ratingOf(sumSkills),
        )

    override val graphs: List<List<Double>>
        get() = graphWindows.map { it.flatten() }

    override val names: List<String>
        get() = arrayListOf("rice", "stamina", "speed", "long note", "coordination", "precision")

    override val abbreviates: List<String>
        get() = abbr

    override val rating: Double
        get() = ratedStar

    /**
     * rice 段位：4K 用 Reform、7K 用 Jinjin Regular 的 (RC+ST+SP)/3 锚定表。
     * 其他键数返回 null，[dan] 会回退到六维的 [getDanFromBeatmap]。
     */
    val riceDan: DanResult?
        get() = SkillMania7Dan.from(SkillMania7Dan.riceType(totalKey), calibratedSkills)

    /**
     * LN 段位：4K 用 underjoy、7K 用 Jinjin LN 的 (LN + CO + PR)/3 锚定表。
     */
    val lnDan: DanResult?
        get() = SkillMania7Dan.from(SkillMania7Dan.lnType(totalKey), calibratedSkills)

    /**
     * 段位输出：rice 与 LN 都直接由数值查表得到（星数 / LNCOPR 均值）。
     * 没有预测表的键数保持原来的 [getDanFromBeatmap] 行为。
     */
    override val dan: Map<String, Any> = buildDan()

    private fun buildDan(): Map<String, Any> {
        val rice = riceDan ?: return getDanFromBeatmap(calibratedSkills, totalKey)
        val ln = lnDan ?: return mapOf(rice.name to rice)

        return mapOf(rice.name to rice, ln.name to ln)
    }

    companion object {
        val abbr: List<String>
            get() = arrayListOf("RC", "ST", "SP", "LN", "CO", "PR")

        /** CSV/调试用：13 个原始 NoteType 的顺序与缩写。 */
        val baseAbbr: List<String>
            get() = NoteType.entries.map { it.abbr }

        val baseNames: List<String>
            get() = NoteType.entries.map { it.name }

        /** 子维度的全名，直接作为 CSV 表头。 */
        val subNames: List<String>
            get() = NoteType.entries.map { it.name }

        /** 6 维的等权组和列名；与 [groupSums] 的顺序一致。 */
        val groupLabels: List<String>
            get() = listOf("RC_SUM", "ST_SUM", "SP_SUM", "LN_SUM", "CO_SUM", "PR_SUM")

        /**
         * 6 维（顺序同 [abbr]）各自包含的子维度下标，指向 [subDimensions] / [subNames]。
         *
         * 分组按 28 张标定谱面的数据建议（不是最初 skill7.md 的 13→6）：
         * - 换指（ALTERNATING）只属于 Coordination，不计入 Rice；
         * - 切换-释放（ALT_RELEASE）归 Precision，不归 LN；
         * - 反盾（REVERSE_SHIELD）归 LN，不归 Precision；
         * - 协调（COORDINATE）在现有目标里是噪声，权重 0，不进入任何组。
         */
        val subDimensionGroups: List<List<Int>>
            get() = listOf(
                group(NoteType.CHORD, NoteType.STREAM),                     // RC：多押 + 楼梯
                group(NoteType.FATIGUE),                                    // ST：疲劳
                group(NoteType.JACK, NoteType.SHIELD),                      // SP：叠键 + 盾
                group(NoteType.WRIST_RELEASE, NoteType.FINGER_RELEASE,
                    NoteType.REVERSE_SHIELD),                               // LN：手腕-释放 + 手指-释放 + 反盾
                group(NoteType.HAND_LOCK, NoteType.ALTERNATING),            // CO：锁手 + 换指
                group(NoteType.SHORT_LN, NoteType.ALT_RELEASE),             // PR：短面 + 切换-释放
            )

        /**
         * 按维度分组后的子维度列名（`RC_CHORD`、`RC_STREAM`、`ST_FATIGUE` …），
         * 与 [subDimensionGroups] 一一对应，CSV 表头可以直接摊平使用。
         */
        val groupedSubNames: List<List<String>>
            get() = subDimensionGroups.mapIndexed { i, group ->
                group.map { "${abbr[i]}_${NoteType.entries[it].name}" }
            }

        private fun group(vararg types: NoteType): List<Int> = types.map { it.index }

        private const val MIN_LONG_MS = 1000.0 / 36.0

        // 指数核的尺度：50 ms 内衰减到 1/e。
        private const val EXPONENTIAL_SCALE_MS = 50.0

        /**
         * “同时刻”类操作（多押/换指/锁手/手腕-释放/协调）的统一容差。
         * 超过该间隔就不算“同时刻”，交给相近时刻的 STREAM / ALT_RELEASE / FINGER_RELEASE。
         * 35 ms 与半分正态核的下限同量级：真和弦在谱面里就是同一 ms，
         * 而 1/8 拍（180 BPM ≈ 42 ms）、1/4（83 ms）、1/2（167 ms）都在门外。
         */
        private const val SAME_MOMENT_MAX_DT_MS = 35.0

        // 对数正态核的峰值。180 BPM 下一拍是 333.33 ms：
        // - STREAM / FINGER_RELEASE 是“相邻两指先后落下/抬起”，实测集中在 1/16 音符（= 1/4 拍，≈83 ms），
        //   用 333 ms 会把真正有信号的错位事件压到 5~10% 权重；
        // - ALT_RELEASE 是“按下+松开”，实测中位数约 78 ms、75 分位约 150 ms，取 1/8 音符（= 1/2 拍，≈167 ms）。
        private const val LOG_NORMAL_PEAK_MS = 1000.0 / 12.0
        private const val ALT_RELEASE_PEAK_MS = 1000.0 / 6.0
        private const val LOG_NORMAL_SIGMA = 0.6

        // 半正态核：35 ms 以下按 35 ms 算，160 ms 作为尺度。
        private const val MIN_HALF_NORMAL_MS = 35.0
        private const val HALF_NORMAL_SIGMA_MS = 160.0

        // 三个核的原始量纲是 1/ms；乘 200 把密度换到与难度值同一数量级。
        // 这是设计初值，不是标定值；CSV 的 expected 列可用于后续重标定。
        private const val KERNEL_SCALE = 200.0

        private const val MIN_WEIGHT = 1e-6

        /** 黄金分割归一化的窗口长度与 top 数。 */
        private const val STAR_WINDOW_MS = 1000.0 / 3.0
        private const val TOP_SECTIONS = 20

        /** 38.2% 分量：top20 之后继续取的窗口数。 */
        private const val TAIL_SECTIONS = 100

        // 疲劳：漏积分器，τ = 8 s。峰值 = “最难的那只手在 8 s 尺度上的持续负荷”。
        // 没有 FATIGUE_SCALE / 上限：耐力不做截断，量级留给 evalA/evalB 的 a·x^b 去标定。
        private const val FATIGUE_HALF_LIFE_MS = 8_000.0

        /** 同一只手上每多压 1 键的额外负荷（1 键 = 1.0）。 */
        private const val CHORD_FATIGUE_BONUS = 0.2

        /** 输入间隔下限：只防退化输入把 1/dt 拉到不真实的量级，不是输出上限。 */
        private const val MIN_PRESS_GAP_MS = 16.0

        /** 各类代表值的滑窗半衰期，和图表窗口 [calculateUnit] 对齐。 */
        private const val PEAK_WINDOW_HALF_LIFE_MS = 5_000.0
    }
}
