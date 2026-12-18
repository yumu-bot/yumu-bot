package com.now.nowbot.model.skill


/**
 * SkillMania7 的「数值 → 段位」映射。
 *
 * 每个段位给一个**锚定值**（不是分段阈值），取距离最近的一档：
 * - Reform / Jinjin Regular：输入是 `(RC + ST + SP) / 3`；
 * - underjoy LN / Jinjin LN：输入是 `(LN + CO + PR) / 3`。
 *
 * 等级 [DanResult.level] 沿用原段位刻度（Reform 的 `S` 是 18、Jinjin 的 `S` 是 14、
 * underjoy 的 `13 Yoru` 是 13），与 [Dan] 表一致。
 * 非 4K/7K 的键数没有锚定表，[SkillMania7.dan] 会回退到六维的 [getDanFromBeatmap]。
 *
 * 2026-12 锚定值更新：米图改用前三项均值，LN 图用后三项均值。
 */
object SkillMania7Dan {

    enum class Metric {
        /** RC / ST / SP 三个维度的平均值。 */
        RICE_MEAN,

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
            metric = Metric.RICE_MEAN,
            grades = listOf(
                "0", "-1", "-2", "-3", "1", "2", "3", "4", "5", "6", "7",
                "8", "9", "10", "A", "B", "G", "D", "E", "Z", "H", "S",
            ),
            levels = listOf(0.0, -1.0, -2.0, -3.0) + (1..18).map { it.toDouble() },
            values = listOf(
                0.0, 1.2, 2.0, 3.0, 3.4, 4.0, 4.4, 4.7, 5.1, 5.3, 5.5,
                5.8, 6.1, 6.3, 6.6, 6.9, 7.2, 7.6, 8.4, 8.8, 9.4, 10.8,
            ),
        ),
        JINJIN_REGULAR(
            danName = "regular",
            metric = Metric.RICE_MEAN,
            grades = listOf(
                "0", "1", "2", "3", "4", "5", "6", "7", "8", "9",
                "10", "G", "A", "Z", "S",
            ),
            levels = (0..14).map { it.toDouble() },
            values = listOf(
                4.2, 4.6, 5.2, 5.6, 5.8, 6.4, 6.8, 7.2, 7.6, 8.0,
                8.5, 9.0, 9.5, 10.0, 10.5,
            ),
        ),
        UNDERJOY_LN(
            danName = "underjoy",
            metric = Metric.LN_MEAN,
            grades = listOf(
                "0", "1", "2", "3", "4", "5", "6", "7", "8", "9", "10",
                "11 Yoake", "12 Yuugure", "13 Yoru",
            ),
            levels = (0..13).map { it.toDouble() },
            values = listOf(
                0.0, 3.5, 4.5, 5.5, 5.8, 6.2, 6.4, 6.7, 7.0, 7.3, 7.6,
                8.0, 8.2, 8.4,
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
                4.2, 5.2, 6.0, 6.3, 7.0, 7.5, 8.0, 8.4, 8.8, 9.1,
                9.6, 10.2, 10.6, 11.0, 11.5,
            ),
        ),
        ;

        init {
            require(grades.size == values.size) { "$name: grades / values 长度不一致" }
            require(levels.size == values.size) { "$name: levels / values 长度不一致" }
        }

        /**
         * 按锚定值把每一段等分成 4 份：`x`、`x+`、`x++`、`(x+1)-`，到下一个锚点回到 `x+1`。
         *
         * 最后一档没有上界，按「它和前一档的间隔」分 2 份：`x`、`x+`，再往上全部是 `x++`。
         * 低于第一档时直接取第一档。
         */
        fun from(value: Double): DanResult {
            val n = values.size
            require(n > 0) { "$name: 锚定值不能为空" }
            if (n == 1) return DanResult(danName, levels[0], grades[0])

            if (value < values[0]) return DanResult(danName, levels[0], grades[0])

            if (value >= values[n - 1]) {
                val delta = values[n - 1] - values[n - 2]
                val q = if (delta <= 0.0) 2.0 else (value - values[n - 1]) / delta
                return when {
                    q < 0.5 -> DanResult(danName, levels[n - 1] + q, grades[n - 1])
                    q < 1.0 -> DanResult(danName, levels[n - 1] + q, grades[n - 1] + "+")
                    else -> DanResult(danName, levels[n - 1] + q, grades[n - 1] + "++")
                }
            }

            var i = 0
            while (i < n - 2 && value >= values[i + 1]) i++

            val delta = values[i + 1] - values[i]
            val q = if (delta <= 0.0) 0.0 else (value - values[i]) / delta
            val level = levels[i] + (levels[i + 1] - levels[i]) * q

            return when {
                q < 0.25 -> DanResult(danName, level, grades[i])
                q < 0.50 -> DanResult(danName, level, grades[i] + "+")
                q < 0.75 -> DanResult(danName, level, grades[i] + "++")
                else -> DanResult(danName, level, grades[i + 1] + "-")
            }
        }
    }

    /** 计算某一档的输入值：米图用 (RC+ST+SP)/3，LN 图用 (LN+CO+PR)/3。 */
    fun input(type: Type, skills: List<Double>): Double = when (type.metric) {
        Metric.RICE_MEAN -> (skills[0] + skills[1] + skills[2]) / 3.0
        Metric.LN_MEAN -> (skills[3] + skills[4] + skills[5]) / 3.0
    }

    fun from(type: Type?, skills: List<Double>): DanResult? = type?.from(input(type, skills))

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
