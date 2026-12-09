package com.now.nowbot.model.skill

import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.pow

/**
 * SkillMania7 的 13 -> 6 标定，以及“六维 -> 额定星数”。
 *
 * 常数来自 28 张标定谱面（docs/skill7-calibration.md）：
 * - 13 个子维度先按 [skills] 合成六维；
 * - 六维再按 [ratedStar] 合成星数。
 *
 * 额定星数的设计目标：
 * 1. 主要由**前 2~3 名**决定（0.6 / 0.3 / 0.1），缺一两个维度不会把星数拉低太多；
 * 2. 排序后取前 3，天然跳过 0 值，不需要额外的“缺值”分支；
 * 3. 六维全部 d=0（没有基线可扣），直接套一条幂曲线。
 *    单维高就是会顶上去：隐形的翅膀（CO 高、整体简单）会被评到 4.1 左右，这是有意的。
 */
object SkillMania7Calibration {

    /** CSV 导出用的六维列名。 */
    val labels: List<String>
        get() = listOf("RC_CAL", "ST_CAL", "SP_CAL", "LN_CAL", "CO_CAL", "PR_CAL")

    // 2026-12 尾部拉高：B 1.30→1.35，A 0.5518→0.5032。
    // 28 张 RMSE 0.680→0.694；9 星以上尾部 RMSE 0.687→0.611。
    private const val STAR_A = 0.5032
    private const val STAR_B = 1.35

    /**
     * 13 个子维度 -> 六维（RC / ST / SP / LN / CO / PR）。
     *
     * 顺序与 [SkillMania7.subNames] 一致：
     * CHORD, ALTERNATING, STREAM, FATIGUE, JACK, SHIELD, WRIST_RELEASE,
     * ALT_RELEASE, FINGER_RELEASE, HAND_LOCK, COORDINATE, SHORT_LN, REVERSE_SHIELD
     */
    fun skills(s: List<Double>): List<Double> {
        require(s.size >= 13) { "需要 13 个子维度，实际 ${s.size}" }

        val rc = 4.066777 * (0.003286191 * s[0] + 0.009267934 * s[2]).pow(0.623492)
        val st = 4.568517 * (0.009861652 * s[3]).pow(0.915296)
        val sp = 5.04471 * (0.019411326 * s[4] + 0.044805324 * s[5]).pow(0.389869)

        val lnX = 0.007193593 * s[6] + 0.038960109 * s[8] + 0.015604739 * s[12]
        val ln = if (lnX <= 0.0) 0.0 else 3.97706 * lnX.pow(0.502964)

        // CO 已按“无锁手/换指 → 0”的真实信号重标定，d = 0
        val coX = 0.005526876 * s[9] + 0.003655271 * s[1]
        val co = 5.009175 * coX.pow(0.404467)

        // PR 同样 d = 0：没有短面/切换释放就输出 0，不靠基线抬
        val prX = 0.027654745 * s[11] + 0.025242829 * s[7]
        val pr = if (prX <= 0.0) 0.0 else 4.3623 * prX.pow(0.31605)

        return listOf(rc, st, sp, ln, co, pr)
    }

    /**
     * 六维 -> 额定星数。
     *
     * ```
     * s = sort(六维, 降序)                       # 所有维 d=0，不再扣基线
     * rating = 0.6·s[0] + 0.3·s[1] + 0.1·s[2]
     * star   = 0.5032 · rating ^ 1.35
     * ```
     *
     * 2026-12 选择「尾部优先」而不是全局最优：A=0.5032、B=1.35。
     * 28 张 RMSE 0.694（旧 0.680），9 星以上尾部 RMSE 0.611（旧 0.687）；
     * Nibelungen 13.48→13.90、重霄 10.78→11.02、中央核 9.86→10.04。
     * 代价：Buzz 10.56→10.79、进入天空之城 10.93→11.18，中段略高。
     * 中央核仍只有 10.04，说明曲线不能替代缺失的 WIDE_NEST 技巧项。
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
