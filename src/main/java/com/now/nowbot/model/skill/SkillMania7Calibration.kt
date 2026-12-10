package com.now.nowbot.model.skill

import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.pow

/**
 * SkillMania7 的 13 -> 6 标定，以及“六维 -> 额定星数”。
 *
 * 常数来自 28 张标定谱面（docs/skill7-calibration.md），全部参数计算排除 2 张异常图：
 * - 13 个子维度先按 [skills] 合成六维；
 * - 六维再按 [ratedStar] 以 0.6 / 0.3 / 0.1 合成星数。
 *
 * 额定星数的设计目标：
 * 1. 主要由**前 2~3 名**决定（0.6 / 0.3 / 0.1），缺一两个维度不会把星数拉低太多；
 * 2. 排序后取前 3，天然跳过 0 值，不需要额外的“缺值”分支；
 * 3. 六维全部 d=0（没有基线可扣），直接套一条幂曲线。
 *    单维高就是会顶上去：隐形的翅膀（CO 高、整体简单）会被评到 3.6 左右，这是有意的。
 */
object SkillMania7Calibration {

    /** CSV 导出用的六维列名。 */
    val labels: List<String>
        get() = listOf("RC_CAL", "ST_CAL", "SP_CAL", "LN_CAL", "CO_CAL", "PR_CAL")

    /**
     * 13 个子维度 -> 六维（RC / ST / SP / LN / CO / PR）。
     *
     * 顺序与 [SkillMania7.subNames] 一致：
     * CHORD, ALTERNATING, STREAM, FATIGUE, JACK, SHIELD, WRIST_RELEASE,
     * ALT_RELEASE, FINGER_RELEASE, HAND_LOCK, COORDINATE, SHORT_LN, REVERSE_SHIELD
     */
    fun skills(s: List<Double>): List<Double> {
        require(s.size >= 13) { "需要 13 个子维度，实际 ${s.size}" }

        val rc = 4.06382 * (0.003552668 * s[0] + 0.009737612 * s[2]).pow(0.65593)
        val st = 4.78532 * (0.010508034 * s[3]).pow(0.90040)
        val sp = 5.04243 * (0.021005599 * s[4] + 0.053546112 * s[5]).pow(0.47784)

        val lnX = 0.008280160 * s[6] + 0.047825329 * s[8] + 0.018695611 * s[12]
        val ln = if (lnX <= 0.0) 0.0 else 4.1874 * lnX.pow(0.48036)

        // CO 已按“无锁手/换指 → 0”的真实信号重标定，d = 0
        val coX = 0.006267977 * s[9] + 0.004285072 * s[1]
        val co = 5.23454 * coX.pow(0.40652)

        // PR 同样 d = 0：没有短面/切换释放就输出 0，不靠基线抬
        val prX = 0.032746931 * s[11] + 0.026871284 * s[7]
        val pr = if (prX <= 0.0) 0.0 else 4.74951 * prX.pow(0.32029)

        return listOf(rc, st, sp, ln, co, pr)
    }

    // 2026-12 用新的一组 28 张预期六维重标定；两张异常图从全部参数计算中排除。
    // 26 张 RMSE 0.601、R² 0.952；端到端 LOO RMSE 0.648、R² 0.944。
    private const val STAR_A = 0.481032
    private const val STAR_B = 1.297

    /**
     * 六维 -> 额定星数（6:3:1）。
     *
     * ```
     * s = sort(六维, 降序)                       # 所有维 d=0，不再扣基线
     * rating = 0.6·s[0] + 0.3·s[1] + 0.1·s[2]
     * star   = 0.481032 · rating ^ 1.297
     * ```
     *
     * 参数来自 2026-12 的新预期六维数据；拟合时排除两张异常图：
     * - 3867525 进入天空之城（官方 8.92，模型 11.97，严重高估）
     * - 3817746 Nibelungen（官方 14.00，模型 13.14，仅作留出验证）
     *
     * 其余 26 张：RMSE 0.601、R² 0.952、MAPE 11.8%；端到端 LOO RMSE 0.648、R² 0.944。
     */
    fun ratedStar(skills: List<Double>): Double {
        if (skills.isEmpty()) return 0.0

        // 所有维都是 D = a·x^b（d=0），没有基线要扣
        val s = skills.take(6).sortedDescending()

        // 前 2~3 名决定；缺值的维度会落到末尾，不会把星数拉低太多
        val rating = 0.6 * s.getOrElse(0) { 0.0 } +
                0.3 * s.getOrElse(1) { 0.0 } +
                0.1 * s.getOrElse(2) { 0.0 }

        return STAR_A * rating.pow(STAR_B)
    }
}
