package com.now.nowbot.image.panel

import com.now.nowbot.image.font.Fonts
import com.now.nowbot.image.svg.Svg
import com.now.nowbot.image.util.Numbers
import com.now.nowbot.model.YearDailyDelta
import com.now.nowbot.model.YearDailyStats
import com.now.nowbot.model.YearSummary
import java.math.BigDecimal
import java.math.RoundingMode
import java.text.NumberFormat
import java.time.LocalDate
import java.util.Locale

internal class YearDailyCharts(summary: YearSummary) {
    private val start = LocalDate.of(summary.year, 1, 1)
    private val dates = List(start.lengthOfYear()) { start.plusDays(it.toLong()).toString() }
    private val series = summary.modes.mapIndexedNotNull { index, mode ->
        val snapshots = mode.daily.associateBy { it.date.take(10) }.filterKeys { DATE.matches(it) }
        if (snapshots.isEmpty()) null else Series(NAMES[mode.mode.toInt()], COLORS[index], dates.map(snapshots::get))
    }

    private class Series(val name: String, val color: String, val days: List<YearDailyStats?>) {
        fun values(section: Section): List<Double?> {
            var previous: Double? = null
            return days.map { day ->
                val value = day?.let(section.value)
                if (value != null && value.isFinite() && value > 0) previous = value
                previous
            }
        }

        fun rankSummary(): String {
            val latest = days.lastOrNull {
                (it?.globalRank ?: 0L) > 0 || (it?.countryRank ?: 0L) > 0 || (it?.globalRankPercent ?: 0.0) > 0
            } ?: return "$name: 暂无排名数据."
            val values = buildList {
                latest.globalRank?.takeIf { it > 0 }?.let { add("全球 #${yearCount(it)}") }
                latest.countryRank?.takeIf { it > 0 }?.let { add("国家 #${yearCount(it)}") }
                latest.globalRankPercent?.takeIf { it.isFinite() && it > 0 }?.let {
                    add("前 ${fixed(it, if (it >= 1) 2 else 4)}%")
                }
            }
            return "$name 最新排名: ${values.joinToString(", ")}."
        }
    }

    class Section(
        val title: String,
        val description: String,
        val unit: String,
        val delta: YearDailyDelta,
        val rank: Boolean = false,
        val integer: Boolean = false,
        val value: (YearDailyStats) -> Double?,
    ) {
        val metric = delta.value?.takeIf { it.isFinite() }?.let {
            val formatted = if (integer) yearCount(it) else NumberFormat.getNumberInstance(Locale.US).apply {
                maximumFractionDigits = 2
            }.format(Numbers.jsRound(it * 100) / 100)
            YearMetric(if (rank) "最多提升:" else "最多增量:", formatted)
        }

        fun axis(value: Double): String = when {
            rank -> "#${yearCount(value)}"
            integer || value >= 1000 -> yearCount(value)
            else -> fixed(value, if (value >= 100) 1 else 2)
        }
    }

    val sections = if (series.isEmpty()) emptyList() else with(summary.dailyMaxIncreases) {
        listOf(
            Section("每日 PP", "按日记录账户 PP 变化, 数据缺失时沿用前一日数值; 开头缺失不绘制.", "PP", pp) { it.pp },
            Section("每日游玩次数", "按日记录游玩次数, 数据缺失时沿用前一日数值; 开头缺失不绘制.", "次", playCount, integer = true) { it.playCount?.toDouble() },
            Section("每日游玩时长", "按日记录游玩时长, 单位为小时, 数据缺失时沿用前一日数值; 开头缺失不绘制.", "小时", playTime) { it.playTime?.div(3600.0) },
            Section("每日排名", "全球排名曲线, 数值越小排名越高; 数据缺失时沿用前一日数值, 开头缺失不绘制.", "名", globalRank, rank = true, integer = true) { it.globalRank?.toDouble() },
        )
    }

    fun description(section: Section): String = buildList {
        add(section.description)
        if (section.rank) series.forEach { add(it.rankSummary()) }
        val date = section.delta.date?.take(10)
        if (section.metric != null && date != null && DATE.matches(date)) {
            val label = if (section.rank) "单日最多提升" else "单日最多增量"
            add("$label ${section.metric.big} ${section.unit}, 出现在 $date.")
        }
    }.joinToString("\n")

    fun render(section: Section, top: Double): String = buildString {
        append(Svg.rect(40.0, top, 1840.0, HEIGHT, 20.0, "#382e38"))
        var x = 80.0
        for (item in series) {
            append(Svg.rect(x, top + 34, 28.0, 6.0, 3.0, item.color))
            append(Fonts.puHuiTi.textPath(item.name, x + 38, top + 40, 22.0, fill = "#c4b6c1"))
            x += 70 + Fonts.puHuiTi.width(item.name, 22.0)
        }

        val values = series.map { it.values(section) }
        val all = values.flatMap { it.filterNotNull() }
        var high = all.maxOrNull() ?: 0.0
        var low = all.minOrNull() ?: 0.0
        if (all.isNotEmpty() && high == low) {
            val padding = maxOf(high * 0.05, 1.0)
            high += padding
            if (!section.rank) low = maxOf(0.0, low - padding)
        }
        val axisTop = if (section.rank) low else high
        val axisBottom = if (section.rank) high else low
        val bottom = top + 250
        val chartTop = bottom - 160
        listOf(axisTop, (axisTop + axisBottom) / 2, axisBottom).forEachIndexed { index, tick ->
            val y = chartTop + index * 80
            append("""<line x1="164" y1="$y" x2="1824" y2="$y" stroke="#fff" stroke-opacity="0.08" stroke-dasharray="6 8"/>""")
            append(Fonts.puHuiTi.textPath(section.axis(tick), 152.0, y + 6, 18.0, "right baseline", "#b7a8b4"))
        }
        for (month in 1..12) {
            val monthX = xAt(start.withMonth(month).dayOfYear - 1)
            append(Svg.line(monthX, chartTop, monthX, bottom, "#fff", opacity = 0.05))
            append(Fonts.puHuiTi.textPath("$month 月", monthX, bottom + 28, 18.0, "center baseline", "#c4b6c1"))
        }
        values.forEachIndexed { index, points ->
            append(line(points, series[index].color, bottom, axisTop, axisBottom))
        }
    }

    private fun xAt(index: Int) = 164.0 + index.toDouble() / dates.lastIndex * 1660

    private fun line(values: List<Double?>, color: String, bottom: Double, high: Double, low: Double): String {
        val first = values.indexOfFirst { it != null }
        if (first < 0) return ""
        // 缺失值已前向填充. 排名轴反转时分母为负, 仍按同一比例绘制.
        fun yAt(index: Int) = bottom - (values[index]!! - low) / (high - low) * 160
        if (first == values.lastIndex) return Svg.circle(xAt(first), yAt(first), 3.5, color)
        val path = buildString {
            for (i in first..values.lastIndex) {
                append(if (i == first) "M " else " L ").append(xAt(i)).append(' ').append(yAt(i))
            }
        }
        val stroke = """<path d="$path" fill="none" stroke="$color" stroke-width="3" stroke-linecap="round" stroke-linejoin="round"/>"""
        if (series.size > 1) return stroke
        return stroke + """<path d="$path L 1824 $bottom L ${xAt(first)} $bottom Z" fill="$color" fill-opacity="0.12"/>"""
    }

    companion object {
        const val HEIGHT = 300.0
        private val NAMES = listOf("osu!", "osu!taiko", "osu!catch", "osu!mania")
        private val COLORS = listOf("#f4a9c5", "#92c9ea", "#96d9c4", "#e9bd81")
        private val DATE = Regex("""\d{4}-\d{2}-\d{2}""")

        private fun fixed(value: Double, digits: Int) = BigDecimal(value).setScale(digits, RoundingMode.HALF_UP)
            .stripTrailingZeros().toPlainString()
    }
}
