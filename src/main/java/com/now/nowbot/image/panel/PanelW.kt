package com.now.nowbot.image.panel

import com.now.nowbot.image.card.CardA1
import com.now.nowbot.image.component.E10Component
import com.now.nowbot.image.component.E10PComponent
import com.now.nowbot.image.component.E6Component
import com.now.nowbot.image.component.E7Component
import com.now.nowbot.image.component.E8Component
import com.now.nowbot.image.component.E9Component
import com.now.nowbot.image.component.PerformanceValues
import com.now.nowbot.image.draw.ImageAssets
import com.now.nowbot.image.draw.PanelDraw
import com.now.nowbot.image.draw.Templates
import com.now.nowbot.image.draw.mapBackground
import com.now.nowbot.image.font.Fonts
import com.now.nowbot.image.font.TextPart
import com.now.nowbot.image.font.Typography
import com.now.nowbot.image.svg.Svg
import com.now.nowbot.image.util.ColorArray
import com.now.nowbot.image.util.Colors
import com.now.nowbot.image.util.GameModes
import com.now.nowbot.image.util.NumberParts
import com.now.nowbot.image.util.Numbers
import com.now.nowbot.model.calculate.FullCalculatePerformance
import com.now.nowbot.model.osu.Beatmap
import com.now.nowbot.model.osu.LazerScore
import com.now.nowbot.service.messageServiceImpl.ScoreVSService.ScoreVSData
import kotlin.math.ceil
import kotlin.math.log10

internal object PanelW {
    private val svgId = Regex("""(?:\bid="|url\(#|\bhref="#)[\w.-]+""")

    fun render(param: ScoreVSData, assets: ImageAssets): String {
        val beatmap = param.beatmap
        val beatmapset = beatmap.beatmapset ?: param.my.beatmapset
        val banner = assets.withFallback { assets.diffBackground(beatmap.beatmapID) ?: assets.mapBackground(beatmapset) }
        val rulesetId = param.my.ruleset.toInt()
        var svg = Svg.removeXmlDeclaration(Templates.read("Panel_W.svg"))
        fun put(id: String, body: String) {
            svg = Svg.setText(svg, body, "<g id=\"$id\">")
        }
        if (banner != null) {
            svg = Svg.setText(svg, Svg.image(0.0, 0.0, 1920.0, 320.0, banner, 0.7), "<g style=\"clip-path: url(#clippath-PE-BR);\">")
        }
        val cardA1Left = CardA1.render(param.me, null, assets)
        val cardA1Right = CardA1.render(param.other, null, assets, mirrored = true)
        put("TopLeftCard", Svg.group(40.0, 40.0, cardA1Left))
        put("TopRightCard", Svg.group(1450.0, 40.0, cardA1Right))
        put("TopCenter", star(beatmap.starRating, rulesetId) + stats(beatmap, rulesetId, assets))

        fun column(score: LazerScore, attributes: FullCalculatePerformance?, mirrored: Boolean) {
            val side = if (mirrored) "Left" else "Right"
            val rank = normalizeRank(score.rank)
            assets.local(GameModes.rankBackgroundFile(rank, score.passed))?.let {
                put("Background_Rank$side", Svg.image(0.0, 290.0, 1920.0, 790.0, it, 0.6))
            }
            val x = if (mirrored) 40.0 else 1390.0
            val performance = PerformanceValues.from(attributes, score.ruleset.toInt())
            val cards = Svg.group(x, 330.0, E7Component.render(score, performance, beatmap, mirrored)) +
                Svg.group(x, 790.0, E8Component.render(score, score.isLazer, assets, mirrored)) +
                Svg.group(x, 890.0, E9Component.render(score, beatmap, mirrored))
            val image = assets.local(GameModes.rankImageFile(rank))?.let {
                Svg.image(if (mirrored) 138.0 else 1487.0, 485.0, 295.0, 295.0, it)
            }.orEmpty()
            put("${side}Column", svgId.replace(cards) { "${it.value}-W${side}Column" } + image)
        }
        column(param.my, param.myAttributes, true)
        column(param.others, param.othersAttributes, false)
        if (rulesetId in 0..3) put("Judgment", judgment(param, rulesetId, assets))
        put("BeatmapCard", Svg.group(550.0, 880.0, E6Component.render(beatmap, beatmapset, banner)))
        put("Index", PanelBatchSupport.panelName("Versus Score (!ymvs)", "VS"))
        return svg
    }

    private fun normalizeRank(rank: String): String = when (val value = rank.uppercase()) {
        "SS", "X+", "EX" -> "X"
        "SSH" -> "XH"
        "S+" -> "S"
        "XH", "X", "SH", "S", "A", "B", "C", "D" -> value
        else -> "F"
    }

    private fun NumberParts.width() = ceil(Fonts.poppinsBold.width(integer, 30.0) + Fonts.poppinsBold.width(decimal, 24.0))

    private fun NumberParts.path(x: Double) = Typography.multipleTextPath(
        listOf(TextPart(integer, Fonts.poppinsBold, 30.0), TextPart(decimal, Fonts.poppinsBold, 24.0)),
        x, 36.0, "left baseline",
    )

    private fun star(value: Double, mode: Int): String {
        val parts = Numbers.floorParts(value, 2)
        val icon = Fonts.extra.textPath(GameModes.getGameMode(mode, -1), 8.0, 39.5, 40.0, "left baseline", Colors.getStarRatingColor(value))
        val base = PanelDraw.rect(0.0, 0.0, 76.0 + parts.width(), 50.0, 25.0, "#46393F")
        return Svg.group(550.0, 330.0, base + icon + parts.path(56.0))
    }

    private fun stats(beatmap: Beatmap, mode: Int, assets: ImageAssets): String {
        var x = 15.0
        val items = StringBuilder()
        fun add(icon: String, value: Float?) {
            val parts = Numbers.roundParts(value?.toString()?.toDouble() ?: 0.0, 1)
            assets.local("object-score-$icon.png")?.let { items.append(Svg.image(x, 5.0, 40.0, 40.0, it)) }
            items.append(parts.path(x + 40.0))
            x += 60.0 + parts.width()
        }
        if (mode != 1) add("circlesize", beatmap.cs)
        if (mode != 1 && mode != 3) add("approachrate", beatmap.ar)
        if (mode != 2) add("overalldifficulty", beatmap.od)
        add("healthpoint", beatmap.hp)
        val width = x - 20.0 + 35.0
        return Svg.group(1370.0 - width, 330.0, PanelDraw.rect(0.0, 0.0, width, 50.0, 20.0, "#382E32") + items)
    }

    private data class Bar(val text: String, val width: Double, val track: Double)

    private fun judgment(param: ScoreVSData, mode: Int, assets: ImageAssets): String {
        val lazer = param.my.isLazer || param.others.isLazer
        val left = E10Component.statisticsSlots(param.my, lazer, mode)
        val right = E10Component.statisticsSlots(param.others, lazer, mode)
        val leftMax = E10Component.statisticsMax(param.my, lazer, mode)
        val rightMax = E10Component.statisticsMax(param.others, lazer, mode)
        // E5 lays out the extra judgments in two columns; W reads them in a different order.
        val order = when {
            lazer && mode == 0 -> listOf(0, 1, 2, 3, 7, 8, 11, 10)
            lazer && mode == 2 -> listOf(0, 1, 2, 7, 10, 8, 11)
            else -> left.indices.filter { left[it] != null }
        }
        val split = when (mode) {
            0 -> if (lazer) 4 else null
            3 -> 6
            else -> 3
        }
        val height = when {
            mode == 3 || mode == 1 && lazer -> 460.0
            mode == 1 -> 360.0
            else -> 40.0 + 50 * order.size + if (split == null) 0 else 20
        }
        val body = buildString {
            append(PanelDraw.rect(0.0, 0.0, 820.0, height, 20.0, "#382E32"))
            append(Fonts.poppinsBold.textPath("Judgment VS", 410.0, 28.0, 18.0, "center baseline", "#fff"))
            order.forEachIndexed { position, i ->
                val a = requireNotNull(left[i])
                val b = requireNotNull(right[i])
                val extra = when {
                    mode == 3 && position >= 2 -> 1.0
                    split != null && position >= split -> 20.0
                    else -> 0.0
                }
                val first = bar(a.stat, leftMax[i], 284.0, param.my, mode, i)
                val second = bar(b.stat, rightMax[i], 285.0, param.others, mode, i)
                append(row(a.index, 44.0 + 50 * position + extra, a.colors, first, second))
            }
            if (split != null) {
                val y = if (mode == 3) 341.0 else 40.0 + 50 * split
                append(PanelDraw.rect(10.0, y, 800.0, 2.0, 1.0, "#fff", 0.2))
            }
            if (mode == 3) append(ratios(param.my, param.others))
            if (mode == 1) append(medals(param, lazer, assets))
        }
        return Svg.group(550.0, 860.0 - height, body)
    }

    private fun bar(count: Int, max: Double, width: Double, score: LazerScore, mode: Int, index: Int): Bar {
        val fill = when {
            count <= 0 -> 0.0
            max <= 0 -> width
            else -> (width * count / max).coerceAtLeast(26.0)
        }
        val track = if (mode == 2 && index < 3 && max > 0) {
            val stats = score.maximumStatistics
            val full = when (index) {
                0 -> stats.great
                1 -> stats.largeTickHit
                else -> stats.smallTickHit
            }
            (width * full / max).coerceAtMost(width)
        } else width
        return Bar(count.toString(), fill, track)
    }

    private fun row(label: String, top: Double, colors: List<String>, left: Bar, right: Bar): String = buildString {
        fun rect(x: Double, width: Double, opacity: Double) {
            append(PanelDraw.linearGradientRect(x, top, width, 26.0, 13.0, colors, opacity = opacity))
        }
        fun count(text: String, x: Double, anchor: String) {
            var size = 24.0
            while (size > 18 && Fonts.poppinsBold.width(text, size) > 58) size--
            val color = if (text == "0") "#999" else "#fff"
            append(Fonts.poppinsBold.textPath(text, x, top + 13.0 + size * 0.35, size, anchor, color))
        }
        rect(369.0 - left.track, left.track, 0.1)
        rect(449.0, right.track, 0.1)
        if (left.width > 0) rect(369.0 - left.width, left.width, 1.0)
        if (right.width > 0) rect(449.0, right.width, 1.0)
        append(Fonts.poppinsBold.textPath(label, 410.0, top + 21.4, 24.0, "center baseline", "#fff"))
        count(left.text, 74.0, "right baseline")
        count(right.text, 746.0, "left baseline")
    }

    private fun ratios(my: LazerScore, others: LazerScore): String {
        fun ratio(a: Int, b: Int) = when {
            a <= 0 -> 0.0
            b <= 0 -> Double.POSITIVE_INFINITY
            else -> a.toDouble() / b
        }
        fun logBar(value: Double, other: Double, width: Double): Bar {
            val fraction = when {
                value <= 0 -> 0.0
                !value.isFinite() -> 1.0
                !other.isFinite() -> 0.0
                other <= 0 -> 1.0
                else -> ((1 + log10(value / other)) / 2).coerceIn(0.0, 1.0)
            }
            return Bar(Numbers.ratioString(value), width * fraction, width)
        }
        fun pair(label: String, top: Double, a: Double, b: Double) =
            row(label, top, ColorArray.cyan, logBar(a, b, 284.0), logBar(b, a, 285.0))
        val a = my.statistics
        val b = others.statistics
        return pair("PG/GR", 365.0, ratio(a.perfect, a.great), ratio(b.perfect, b.great)) +
            pair("GR/GD", 415.0, ratio(a.great, a.good + a.ok), ratio(b.great, b.good + b.ok))
    }

    private fun medals(param: ScoreVSData, lazer: Boolean, assets: ImageAssets): String = buildString {
        val size = if (lazer) 80.0 else 100.0
        val top = if (lazer) 360.0 else 227.0
        val gap = if (lazer) 16.0 else 20.0
        fun add(score: LazerScore, progress: Double, center: Double, left: Boolean) {
            if (score.ruleset.toInt() != 1) return
            val first = center - size - gap / 2
            val second = center + gap / 2
            assets.local(E10PComponent.rankKey(score, progress, param.beatmap))?.let {
                append(Svg.image(if (left) first else second, top, size, size, it))
            }
            assets.local(E10PComponent.crownKey(score))?.let {
                append(Svg.image(if (left) second else first, top, size, size, it))
            }
        }
        add(param.my, param.myProgress, 205.0, true)
        add(param.others, param.othersProgress, 615.0, false)
    }
}
