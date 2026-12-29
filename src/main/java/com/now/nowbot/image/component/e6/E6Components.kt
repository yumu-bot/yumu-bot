package com.now.nowbot.image.component.e6

import com.now.nowbot.image.component.PerformanceValues
import com.now.nowbot.image.draw.PanelDraw
import com.now.nowbot.image.font.Fonts
import com.now.nowbot.image.font.TextPart
import com.now.nowbot.image.font.Typography
import com.now.nowbot.image.util.Numbers
import com.now.nowbot.model.osu.Beatmap

internal object E6Components {
    private val font get() = Fonts.poppinsBold
    private val accuracies = listOf("100", "99", "98", "96", "94", "92")
    private val fullColors = listOf("#88C5F3", "#8CC4C1", "#8FC295", "#A7CE95", "#C4DB95", "#FFF995")
    private val normalColors = listOf("#55B1EF", "#5EB0AB", "#62AE70", "#88BD6F", "#ADCE6D", "#FFF767")

    private fun base(height: Double) = PanelDraw.rect(0.0, 0.0, 490.0, height, 20.0, "#382e32")

    fun performance(beatmap: Beatmap, combo: Int, values: PerformanceValues): String {
        val mode = beatmap.mode.safeModeValue.toInt()
        val full = if (values.fullPp > 0) values.pp / values.fullPp else 1.0
        val perfect = if (values.perfectPp > 0) values.pp / values.perfectPp else 1.0
        val roundedPp = Numbers.jsRound(values.pp).toLong()
        val roundedPerfect = Numbers.jsRound(values.perfectPp).toLong()
        val over = 460.0 - font.width(roundedPerfect.toString(), 24.0) - 30 < 460.0 * full
        val fc = combo.toDouble() / (beatmap.maxCombo ?: 0) > 0.98 || mode == 1 || mode == 3 || over
        val usePerfect = fc && !(mode == 3 && full < 0.95 && perfect < 0.95)
        val reference = if (usePerfect) values.perfectPp else values.fullPp
        val type = if (usePerfect) "SS" else "FC"
        val percent = Numbers.jsRound((if (usePerfect) perfect else full) * 100).toLong()
        val label = if ((usePerfect && percent >= 100) || roundedPerfect <= roundedPp) {
            " / PERFECT"
        } else {
            " / ${Numbers.jsRound(reference).toLong()} $type [$percent%]"
        }
        val text = Typography.multipleTextPath(listOf(
            TextPart(roundedPp.toString(), font, 84.0), TextPart(" PP", font, 48.0), TextPart(label, font),
        ), 20.0, 88.0, "left baseline")
        val skills = when (mode) {
            0 -> listOf(12 to values.aimPp, 13 to values.speedPp, 14 to values.accuracyPp, 15 to values.flashlightPp)
            1 -> listOf(13 to values.difficultyPp, 14 to values.accuracyPp)
            else -> emptyList()
        }
        return base(150.0) + performanceBar(if (reference > 0) values.pp / reference * 460 else 460.0, skills) +
            (if (usePerfect) "" else font.textPath(roundedPerfect.toString(), 460.0, 128.0, 24.0, "right baseline", "#fff")) +
            font.textPath("Performance Points", 475.0, 28.0, 18.0, "right baseline", "#fff") + text
    }

    private fun performanceBar(totalWidth: Double, skills: List<Pair<Int, Double>>): String {
        val defs = """
            <defs>
              <clipPath id="clippath-OE7-1"><rect x="15" y="105" width="460" height="30" rx="15" ry="15"/></clipPath>
              <linearGradient id="grad-OE7-12" x1="0%" y1="50%" x2="100%" y2="50%"><stop stop-color="#4FACFE"/><stop offset="100%" stop-color="#00F2FE"/></linearGradient>
              <linearGradient id="grad-OE7-13" x1="0%" y1="0" x2="100%" y2="50%"><stop stop-color="#5EDC5B"/><stop offset="100%" stop-color="#CAF881"/></linearGradient>
              <linearGradient id="grad-OE7-14" x1="0%" y1="0" x2="100%" y2="50%"><stop stop-color="#FCAC46"/><stop offset="100%" stop-color="#FEDC45"/></linearGradient>
              <linearGradient id="grad-OE7-15" x1="0%" y1="50%" x2="100%" y2="50%"><stop stop-color="#E7488A"/><stop offset="100%" stop-color="#FF786B"/></linearGradient>
            </defs>
        """.trimIndent()
        fun bar(width: Double, gradient: Int) = "<g clip-path=\"url(#clippath-OE7-1)\">" +
            PanelDraw.rect(15.0, 105.0, width, 30.0, 15.0, "url(#grad-OE7-$gradient)") + "</g>"

        val sum = skills.sumOf { it.second }
        var offset = 0.0
        val bars = mutableListOf<String>()
        val labels = mutableListOf<String>()
        for ((gradient, value) in skills) {
            val width = if (value > 0 && sum > 0) maxOf(30.0, value / sum * totalWidth) else 0.0
            offset += width
            bars += bar(offset, gradient)
            if (width <= 0) continue
            val text = Numbers.jsRound(value).toLong().toString()
            val textWidth = font.width(text, 24.0)
            val right = 15.0 + minOf(offset, 460.0)
            if (width - 20 >= textWidth) {
                labels += font.textPath(text, right - 10, 128.0, 24.0, "right baseline", "#382c32")
            } else if (width + 5 >= textWidth) {
                labels += font.textPath(text, right - width / 2, 128.0, 24.0, "center baseline", "#382c32")
            }
        }
        val track = PanelDraw.rect(15.0, 105.0, 460.0, 30.0, 15.0, "url(#grad-OE7-12)", 0.2)
        return defs + track + bar(totalWidth, 12) + bars.asReversed().joinToString("") + labels.asReversed().joinToString("")
    }

    fun accuracy(accuracy: Double, combo: Int, maximum: Int): String {
        val parts = Numbers.floorParts(accuracy * 100, 2)
        fun value(big: String, small: String, y: Double) = Typography.multipleTextPath(
            listOf(TextPart(big, font, 60.0), TextPart(small, font, 36.0)), 470.0, y, "right baseline",
        )
        return base(150.0) + value(combo.toString(), " / $maximum", 132.0) + value(parts.integer, parts.decimal + " %", 62.0) +
            font.textPath("Combo", 15.0, 98.0, 18.0, "left baseline", "#fff") +
            font.textPath("Accuracy", 15.0, 28.0, 18.0, "left baseline", "#fff")
    }

    fun graph(pp: DoubleArray, misses: Int): String = buildString {
        append(base(270.0))
        if (misses > 0) append(font.textPath("miss : $misses", 475.0, 28.0, 18.0, "right baseline", "#fff"))
        val max = pp.maxOrNull() ?: 0.0
        for ((offset, colors) in listOf(1 to fullColors, 7 to normalColors)) {
            accuracies.forEachIndexed { index, accuracy ->
                val y = 45.0 + 36.0 * index
                val stat = pp.getOrNull(offset + index)?.let { Numbers.jsRound(it).toLong() }
                append(font.textPath(accuracy, 54.0, y + 16, 18.0, "right baseline", "#fff"))
                if (stat != null && offset == 1) append(font.textPath(stat.toString(), 434.0, y + 16, 18.0, "left baseline", "#fff"))
                if (stat != null && stat > 0 && max > 0) {
                    append(PanelDraw.rect(64.0, y, maxOf(20.0, 360.0 * stat / max), 20.0, 10.0, colors[index]))
                }
                append(PanelDraw.rect(64.0, y, 360.0, 20.0, 10.0, colors[index], 0.1))
            }
        }
        append(font.textPath("Acc / PP Graph", 15.0, 28.0, 18.0, "left baseline", "#fff"))
    }
}
