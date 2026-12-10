package com.now.nowbot.model.skill

import kotlin.math.abs

/**
 * SkillMania7 的「数值 → 段位」映射。
 *
 * 每个段位给一个**预测值**（不是分段阈值），取距离最近的一档：
 * - Reform / Jinjin Regular：输入是 [SkillMania7.ratedStar]；
 * - underjoy LN / Jinjin LN：输入是 `(LN + CO + PR) / 3`。
 *
 * 等级 [DanResult.level] 沿用原段位刻度（Reform 的 `S` 是 18、Jinjin 的 `S` 是 14、
 * underjoy 的 `13 Yoru` 是 13），与 [Dan] 表一致。
 * 非 4K/7K 的键数没有预测表，[SkillMania7.dan] 会回退到六维的 [getDanFromBeatmap]。
 */
object SkillMania7Dan {

    enum class Metric {
        /** 额定星数。 */
        STAR,

        /** LN / CO / PR 三个维度的平均值。 */
        LN_MEAN,
    }

    enum class Type(
        val danName: String,
        val metric: Metric,
        val grades: List<String>,
        val levels: List<Double>,
        val values: List<Double>,
    ) {
        REFORM(
            danName = "reform",
            metric = Metric.STAR,
            grades = listOf(
                "-1", "-2", "-3", "1", "2", "3", "4", "5", "6", "7",
                "8", "9", "10", "A", "B", "G", "D", "E", "Z", "H", "S",
            ),
            levels = listOf(-1.0, -2.0, -3.0) + (1..18).map { it.toDouble() },
            values = listOf(
                1.20, 2.00, 2.20, 2.50, 3.00, 3.40, 4.00, 4.40, 4.70, 5.00,
                5.40, 5.80, 6.20, 6.60, 7.00, 7.40, 8.00, 8.80, 9.60, 10.40, 11.20,
            ),
        ),
        JINJIN_REGULAR(
            danName = "regular",
            metric = Metric.STAR,
            grades = listOf(
                "0", "1", "2", "3", "4", "5", "6", "7", "8", "9",
                "10", "G", "A", "Z", "S",
            ),
            levels = (0..14).map { it.toDouble() },
            values = listOf(
                3.50, 4.00, 4.50, 5.00, 5.50, 6.00, 6.50, 7.00, 7.50, 8.00,
                8.50, 9.00, 9.50, 10.40, 11.30,
            ),
        ),
        UNDERJOY_LN(
            danName = "underjoy",
            metric = Metric.LN_MEAN,
            grades = listOf(
                "1", "2", "3", "4", "5", "6", "7", "8", "9", "10",
                "11 Yoake", "12 Yuugure", "13 Yoru",
            ),
            levels = (1..13).map { it.toDouble() },
            values = listOf(
                3.50, 4.00, 4.50, 5.00, 5.50, 6.00, 6.40, 6.80, 7.20, 7.60,
                8.00, 8.20, 8.40,
            ),
        ),
        JINJIN_LN(
            danName = "ln",
            metric = Metric.LN_MEAN,
            grades = listOf(
                "0", "1", "2", "3", "4", "5", "6", "7", "8", "9",
                "10", "G", "A", "Z", "S",
            ),
            levels = (0..14).map { it.toDouble() },
            values = listOf(
                4.40, 5.20, 6.00, 6.30, 7.00, 7.60, 8.20, 8.40, 8.80, 9.00,
                9.60, 10.20, 10.40, 10.80, 11.40,
            ),
        ),
        ;

        init {
            require(grades.size == values.size) { "$name: grades / values 长度不一致" }
            require(levels.size == values.size) { "$name: levels / values 长度不一致" }
        }

        /** 取预测值距离最近的一档；超出两端时落到最近端。 */
        fun from(value: Double): DanResult {
            var best = 0
            var bestDistance = Double.MAX_VALUE

            for (i in values.indices) {
                val distance = abs(values[i] - value)
                if (distance < bestDistance) {
                    bestDistance = distance
                    best = i
                }
            }

            return DanResult(danName, levels[best], grades[best])
        }
    }

    /** 计算某一档的输入值：rice 用额定星数，LN 用 (LN + CO + PR) / 3。 */
    fun input(type: Type, skills: List<Double>, star: Double): Double = when (type.metric) {
        Metric.STAR -> star
        Metric.LN_MEAN -> (skills[3] + skills[4] + skills[5]) / 3.0
    }

    fun from(type: Type?, skills: List<Double>, star: Double): DanResult? =
        type?.from(input(type, skills, star))

    /** 4K 用 Reform，7K 用 Jinjin Regular。 */
    fun riceType(keys: Int): Type? = when (keys) {
        4 -> Type.REFORM
        7 -> Type.JINJIN_REGULAR
        else -> null
    }

    /** 4K 用 underjoy，7K 用 Jinjin LN。 */
    fun lnType(keys: Int): Type? = when (keys) {
        4 -> Type.UNDERJOY_LN
        7 -> Type.JINJIN_LN
        else -> null
    }
}
