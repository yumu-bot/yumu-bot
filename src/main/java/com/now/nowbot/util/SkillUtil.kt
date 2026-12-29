package com.now.nowbot.util

import kotlin.math.pow
import kotlin.math.sqrt

/**
 *
 */
object SkillUtil {
    fun calculateEuclideanDistance(a: DoubleArray, b: DoubleArray): Double {
        require(a.size == 6 && b.size == 6) {
            "两条数据必须要六个维度：${a.size}，${b.size}"
        }

        val sum = (0..5).toList().sumOf { i ->
            val diff = a[i] - b[i]
            diff * diff
        }

        return sqrt(sum)
    }

    /**
     * 即星数，也用来给 K 面板算玩家的所有星
     */
    fun getMapSkillRating(skills: List<Double>): Double {
        val sorted = skills.take(6).sortedDescending()
        return (0.6 * sorted.getOrElse(1, { 0.0 }) +
                0.4 * sorted.getOrElse(2, { 0.0 }) +
                0.2 * sorted.getOrElse(3, { 0.0 })
                )
    }

    fun collectScoreSkills(scores: Collection<List<Double>>): List<Double> {
        if (scores.isEmpty()) return List(6) { 0.0 }

        // 最多使用前 100 个成绩；除数按实际参与计算的成绩数求和，
        // 这样只解析前 10 个 BP 时不会因为固定除以 18 而整体被压低。
        val usedScores = scores.take(MAX_SCORES)
        val skillCount = usedScores.first().size
        if (skillCount == 0) return List(6) { 0.0 }

        // 1. 获取技能维度的数量（即每一行 List 的长度）
        val divisor = (1.0 - DECAY.pow(usedScores.size)) / (1.0 - DECAY)

        // 2. 将数据从“按谱面排列”转换为“按技能维度排列” (转置)
        val skillColumns = (0 until skillCount).map { colIndex ->
            usedScores.map { row -> row[colIndex] }
        }

        // 3. 对转置后的每一列（同一种技能的所有得分）进行加权计算
        return skillColumns.map { skills ->
            skills.sortedDescending().foldIndexed(0.0) { i, acc, v ->
                val percent = if (i < FastPower095.MAX_EXP) {
                    FastPower095.pow(i)
                } else {
                    0.95.pow(i)
                }
                acc + (v * percent)
            } / divisor
        }
    }

    private const val MAX_SCORES = 100
    private const val DECAY = 0.95
}
