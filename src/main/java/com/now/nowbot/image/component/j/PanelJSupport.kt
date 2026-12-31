package com.now.nowbot.image.component.j

import com.now.nowbot.image.draw.ImageAssets
import com.now.nowbot.image.draw.PanelDraw
import com.now.nowbot.image.draw.avatar
import com.now.nowbot.image.draw.mapBackground
import com.now.nowbot.image.font.Fonts
import com.now.nowbot.image.svg.Svg
import com.now.nowbot.image.util.Colors
import com.now.nowbot.image.util.NumberParts
import com.now.nowbot.image.util.Numbers
import com.now.nowbot.image.util.Rankings
import com.now.nowbot.image.util.Texts
import com.now.nowbot.model.osu.LazerScore
import com.now.nowbot.service.messageServiceImpl.BPAnalysisService
import com.now.nowbot.service.messageServiceImpl.BPAnalysisService.Companion.Attribute
import java.math.BigDecimal
import java.math.RoundingMode
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

object PanelJSupport {
    private val modNames = mapOf(
        "4K" to "4Keys", "5K" to "5Keys", "6K" to "6Keys", "7K" to "7Keys", "8K" to "8Keys", "9K" to "9Keys",
        "AP" to "AutoPilot", "AU" to "Autoplay", "CN" to "Cinema", "CP" to "Co-op", "DT" to "DoubleTime",
        "EZ" to "Easy", "FI" to "FadeIn", "FL" to "Flashlight", "HD" to "Hidden", "HR" to "HardRock",
        "HT" to "HalfTime", "MR" to "Mirror", "NC" to "NightCore", "NF" to "NoFail", "PF" to "Perfect",
        "RD" to "Random", "RX" to "Relax", "SD" to "SuddenDeath", "SO" to "SponOut", "TD" to "TouchDevice",
        "TP" to "TargetPractice", "DC" to "Daycore", "NR" to "NoRelease", "BL" to "Blinds", "CO" to "Cover",
        "ST" to "StrictTracking", "AC" to "AccuracyChallenge", "DA" to "DifficultyAdjust", "CL" to "Classic",
        "AL" to "Alternate", "SG" to "SingleTap", "SW" to "Swap", "DS" to "DualStages", "IN" to "Invert",
        "CS" to "ConstantSpeed", "HO" to "HoldOff", "TR" to "Transform", "WG" to "Wiggle", "SI" to "SpinIn",
        "GR" to "Grow", "DF" to "Deflate", "WU" to "WindUp", "WD" to "WindDown", "TC" to "Traceable",
        "BR" to "BarrelRoll", "AD" to "ApproachDifferent", "MU" to "Muted", "NS" to "NoScope", "MG" to "Magnetised",
        "RP" to "Repel", "AS" to "AdaptiveSpeed", "FR" to "FreezeFrame", "FF" to "FloatingFruits",
        "BU" to "Bubbles", "SY" to "Synesthesia", "DP" to "Depth", "BM" to "Bloom",
    )

    fun modName(mod: String): String = mod.uppercase().let { modNames[it] ?: it }

    fun <T> fixedLength(values: List<T>, length: Int, empty: T): List<T> =
        if (values.size >= length) values.takeLast(length) else values + List(length - values.size) { empty }

    fun pie(
        values: List<Attribute>, cx: Double, cy: Double, radius: Double, overlay: Double,
        mod: Boolean, assets: ImageAssets, noMod: Double = 0.0,
    ): String = buildString {
        fun slice(start: Double, end: Double, color: String) {
            if (!end.isFinite() || end <= start) return
            val a = 2 * PI * start
            val b = 2 * PI * end
            if (b - a > 2 * PI - 1e-7) {
                append(PanelDraw.circle(cx, cy, radius, color))
                return
            }
            val x = cx + radius * sin(a)
            val y = cy - radius * cos(a)
            val large = if (end - start >= 0.5) 1 else 0
            append("<path d=\"M $x $y A $radius $radius 0 $large 1 ${cx + radius * sin(b)} ${cy - radius * cos(b)} L $cx $cy L $x $y Z\" fill=\"$color\"/>")
        }
        slice(0.0, noMod, "#EEE")
        var start = 0.0
        for (attr in values) {
            if (!mod && attr.index == "FC") continue
            val end = start + attr.percent
            slice(start, end, if (mod) Colors.getModColor(attr.index) else Colors.getRankColor(attr.index))
            start = end
        }
        assets.local("object-piechart-overlay2.png")?.let {
            append(Svg.image(cx - overlay, cy - overlay, overlay * 2, overlay * 2, it))
        }
    }

    fun scoreRowCard(score: LazerScore, assets: ImageAssets): String {
        val clip = Texts.random(8)
        val cover = assets.mapBackground(score, "list@2x")
        val star = score.beatmap.starRating
        val accuracy = Numbers.jsRound(score.lazerAccuracy * 10000) / 100.0
        val stats = if (accuracy != 0.0 && score.maxCombo != 0) "${score.maxCombo}x ${Svg.number(accuracy)}%" else "0x 0%"
        val pp = Numbers.jsRound(score.pp).toLong()
        val rank = score.lazerRank.ifEmpty { "F" }
        val mods = score.mods
        val title = Fonts.torus.cutStringTail(score.beatmapset.title, 18.0, 170.0)
        val difficulty = Fonts.torus.cutStringTail("[${score.beatmap.difficultyName}]", 14.0, 170.0)

        val body = buildString {
            append("<defs>")
            append("<clipPath id=\"clip-j-row-$clip\"><rect width=\"310\" height=\"80\" rx=\"12\" ry=\"12\"/></clipPath>")
            append("<clipPath id=\"clip-j-cover-$clip\"><rect width=\"120\" height=\"80\" rx=\"10\" ry=\"10\"/></clipPath>")
            append("</defs>")
            append("<g><rect width=\"310\" height=\"80\" rx=\"10\" ry=\"10\" style=\"fill:#46393f;\"/></g>")
            cover?.let {
                append("<g clip-path=\"url(#clip-j-row-$clip)\">")
                append(Svg.image(0.0, 0.0, 310.0, 80.0, it, 0.2))
                append("</g>")
                append("<g clip-path=\"url(#clip-j-cover-$clip)\">")
                append(Svg.image(0.0, 0.0, 120.0, 80.0, it))
                append("</g>")
            }
            append(PanelDraw.rect(130.0, 54.0, 40.0, 20.0, 10.0, Colors.getRankColor(rank)))
            for (i in mods.indices.reversed()) {
                val mod = mods[i].acronym
                if (mod.isNotEmpty()) append(PanelDraw.circle(179.0 + (if (i < 3) i else i - 3) * 14, if (i < 3) 69.0 else 81.0, 5.0, Colors.getModColor(mod)))
            }
            if (star != 0.0) append(PanelDraw.rect(5.0, 5.0, 40.0, 20.0, 10.0, Colors.getStarRatingColor(star)))
            assets.local(if (score.isLazer) "object-type-lazer.png" else "object-type-stable.png")?.let {
                append(Svg.image(85.0, 4.0, 30.0, 20.0, it))
            }
            if (star != 0.0) append(Fonts.torus.textPath(Svg.number(floor(star * 10) / 10), 25.0, 20.877, 18.0, "center baseline"))
            append(Fonts.torus.textPath(rank, 150.0, 69.877, 18.0, "center baseline", if (rank == "X" || rank == "XH") "#1c1719" else "#fff"))
            if (pp != 0L) append(Fonts.torus.get2SizeTextPath(pp.toString(), "PP", 30.0, 20.0, 300.0, 73.795, "right baseline"))
            else append(Fonts.torus.textPath("-", 300.0, 73.795, 30.0, "right baseline"))
            append(Fonts.torus.textPath(stats, 300.0, 47.571, 14.0, "right baseline"))
            append(Fonts.torus.textPath(difficulty, 130.0, 32.571, 14.0, "left baseline", "#fff"))
            append(Fonts.torus.textPath(title, 130.0, 17.877, 18.0, "left baseline", "#fff"))
        }
        return body
    }

    fun labelJ8(
        icon: String,
        title: String,
        values: List<Double>,
        barMin: Double,
        barMax: Double,
        barColor: String,
        assets: ImageAssets,
        format: (Double) -> NumberParts,
    ): String {
        val before = Numbers.normalize(values.getOrElse(2) { 0.0 }, barMax, barMin)
        val after = Numbers.normalize(values.getOrElse(0) { 0.0 }, barMax, barMin)
        val barWidth = Numbers.clampToInteger((after - before) * 390.0, 390.0, 10.0)
        val color = if (after < before) "#666" else "#fff"
        fun number(i: Int, x: Double, anchor: String): String {
            val parts = format(values.getOrElse(i) { 0.0 })
            return Fonts.poppinsBold.get2SizeTextPath(parts.integer, parts.decimal, 40.0, 30.0, x, 52.0, anchor, color)
        }
        return buildString {
            assets.local(icon)?.let { append(Svg.image(0.0, 0.0, 50.0, 50.0, it)) }
            append(PanelDraw.rect(60.0 + 390.0 * before, 58.0, barWidth, 10.0, 5.0, barColor))
            append(PanelDraw.rect(60.0, 58.0, 390.0, 10.0, 5.0, barColor, 0.2))
            append(Fonts.poppinsBold.textPath("Min", 65.0, 15.0, 18.0, "left baseline", "#666"))
            append(Fonts.poppinsBold.textPath("Mid", 255.0, 15.0, 18.0, "center baseline", "#666"))
            append(Fonts.poppinsBold.textPath("Max", 445.0, 15.0, 18.0, "right baseline", "#666"))
            append(number(2, 65.0, "left baseline"))
            append(number(1, 255.0, "center baseline"))
            append(number(0, 445.0, "right baseline"))
            append(Fonts.poppinsBold.textPath(title, 25.0, 65.0, 14.0, "center baseline", "#fff"))
        }
    }

    fun labelJ1(mod: String, count: Int, pp: Double): String {
        val color = Colors.getModColor(mod)
        return buildString {
            append("""<path d="m56.357,4.496l11.865,18c2.201,3.339,2.201,7.668,0,11.007l-11.865,18c-1.85,2.807-4.987,4.496-8.349,4.496h-26.142c-3.362,0-6.499-1.689-8.349-4.496L1.651,33.504c-2.201-3.339-2.201-7.668,0-11.007L13.516,4.496C15.366,1.689,18.503,0,21.865,0h26.142c3.362,0,6.499,1.689,8.349,4.496Z" fill="$color"/>""")
            append(Fonts.torus.textPath(mod, 35.0, 36.795, 30.0, "center baseline", "#fff"))
            append(Fonts.torus.textPath(Fonts.torus.cutStringTail(modName(mod), 18.0, 135.0), 75.0, 12.877, 18.0, "left baseline", "#fff"))
            append(Fonts.torus.textPath("${count}x", 75.0, 28.877, 18.0, "left baseline", "#aaa"))
            append(Fonts.torus.get2SizeTextPath(Numbers.jsRound(pp).toLong().toString(), "PP", 30.0, 18.0, 210.0, 54.795, "right baseline", "#fff"))
        }
    }

    fun labelJ2(index: Int, avatar: String?, name: String, count: Int, pp: Double, assets: ImageAssets): String {
        val clip = Texts.random(8)
        val avatarUrl = assets.avatar(avatar)
        val color = when (index) {
            1 -> "#B7AA00"
            2 -> "#A0A0A0"
            3 -> "#AC6A00"
            else -> "#46393f"
        }
        return buildString {
            append("<defs><clipPath id=\"clip-j2-$clip\"><rect x=\"8\" y=\"8\" width=\"70\" height=\"70\" rx=\"10\" ry=\"10\"/></clipPath></defs>")
            append(PanelDraw.rect(8.0, 8.0, 70.0, 70.0, 10.0, "#46393f"))
            append("<g clip-path=\"url(#clip-j2-$clip)\">")
            append(avatarUrl?.let { Svg.image(8.0, 8.0, 70.0, 70.0, it) }.orEmpty())
            append("</g>")
            append(PanelDraw.circle(14.0, 14.0, 14.0, color))
            append(Fonts.torus.textPath(index.toString(), 14.0, 21.836, 24.0, "center baseline", "#fff"))
            append(Fonts.torus.textPath(Fonts.torus.cutStringTail(name, 24.0, 160.0), 87.867, 21.836, 24.0, "left baseline", "#fff"))
            append(Fonts.torus.get2SizeTextPath(count.toString(), "x", 24.0, 18.0, 87.867, 49.836, "left baseline", "#aaa"))
            append(Fonts.torus.get2SizeTextPath(Numbers.jsRound(pp).toLong().toString(), "PP", 30.0, 18.0, 248.0, 76.795, "right baseline", "#fff"))
        }
    }

    fun labelJ3(rank: String, mapCount: Int, ppCount: Double, percentage: Double, assets: ImageAssets): String {
        val icon = assets.withFallback {
            assets.local("object-score-${Rankings.rankSS2X(rank)}-small.png") ?: assets.local("object-score-F-small.png")
        }
        val percent = if (percentage.isFinite()) BigDecimal(percentage * 100).setScale(1, RoundingMode.HALF_UP).toPlainString() else "NaN"
        return buildString {
            append(icon?.let { Svg.image(0.0, 0.0, 40.0, 40.0, it) }.orEmpty())
            append(Fonts.torus.get2SizeTextPath(mapCount.toString(), "x", 36.0, 24.0, 150.0, 26.0, "right baseline", "#fff"))
            append(Fonts.torus.textPath("$percent%", 2.0, 52.0, 16.0, "left baseline", "#aaa"))
            append(Fonts.torus.get2SizeTextPath(Numbers.jsRound(ppCount).toLong().toString(), "PP", 24.0, 18.0, 150.0, 52.0, "right baseline", "#aaa"))
        }
    }

    fun miniScoreCard(analysis: BPAnalysisService.Companion.BeatmapAnalysis, assets: ImageAssets): String {
        val clip = Texts.random(8)
        val background = assets.resolveRef(analysis.cover)
        val starColor = Colors.getStarRatingColor(analysis.star)
        val rankColor = Colors.getRankColor(analysis.rank)
        return buildString {
            append("<defs><clipPath id=\"clip-j-mini-$clip\"><rect width=\"70\" height=\"50\" rx=\"12\" ry=\"12\"/></clipPath></defs>")
            append(PanelDraw.rect(0.0, 0.0, 70.0, 50.0, 12.0, "#46393f"))
            append("<g clip-path=\"url(#clip-j-mini-$clip)\" style=\"opacity:0.5;\">")
            append(background?.let { Svg.image(0.0, 0.0, 70.0, 50.0, it) }.orEmpty())
            append("</g>")
            if (analysis.star != 0.0) append(PanelDraw.circle(10.0, 10.0, 5.0, starColor))
            if (analysis.rank.isNotEmpty()) append(PanelDraw.circle(60.0, 10.0, 5.0, rankColor))
            append(Fonts.torus.textPath("#${analysis.ranking}", 35.0, 45.224, 16.0, "center baseline", "#fff"))
        }
    }

    fun componentK(title: String, items: List<BPAnalysisService.Companion.BeatmapAnalysis>, assets: ImageAssets): String {
        val values = items.take(3)
        val icon = when (title) {
            "Length" -> "object-score-length.png"
            "Combo" -> "object-score-combo.png"
            else -> "object-score-beatsperminute.png"
        }
        return buildString {
            assets.local(icon)?.let { append(Svg.image(0.0, 0.0, 50.0, 50.0, it)) }
            append("""<g fill="none" stroke="#fff550" stroke-miterlimit="10" stroke-width="4">
                <circle cx="90" cy="51" r="14.5"/><circle cx="170" cy="51" r="14.5"/><circle cx="250" cy="51" r="14.5"/>
                <g stroke-width="3">
                    <polyline points="83 50 90 44 97 50"/>
                    <polyline points="83 57 90 51 97 57"/>
                    <line x1="163" y1="51" x2="177" y2="51"/>
                    <polyline points="243 44 250 51 257 44"/>
                    <polyline points="243 51 250 58 257 51"/>
                </g>
            </g>""")
            repeat(30) { i -> append(PanelDraw.rect(10.0 + i, 60.0 + i * 3, 30.0 - i, 2.0, 0.0, "#fff550")) }
            append(Fonts.torus.textPath(title, 60.0, 22.836, 24.0, "left baseline", "#fff"))
            values.forEachIndexed { index, item ->
                val x = 55.0 + index * 80.0
                append(Svg.group(x, 100.0, miniScoreCard(item, assets)))
                val text = when (title) {
                    "Length" -> NumberParts("${item.length / 60}:", (item.length % 60).toString().padStart(2, '0'))
                    "Combo" -> NumberParts(item.combo.toString(), "x")
                    else -> Numbers.floorParts(item.star, 2)
                }
                append(Fonts.torus.get2SizeTextPath(text.integer, text.decimal, 24.0, 18.0, 90.0 + index * 80.0, 91.303))
            }
        }
    }

    fun barChart(values: List<Int>, maxValue: Double, x: Double, y: Double, width: Double, height: Double, colors: List<String>, gap: Double = 2.0): String {
        if (values.isEmpty()) return ""
        val step = width / values.size
        return values.mapIndexed { index, value ->
            val barHeight = if (maxValue > 0) value / maxValue * height else 0.0
            PanelDraw.rect(x + index * step + gap, y + height - barHeight, step - gap * 2, barHeight, 2.0, colors.getOrElse(index) { "#fff" })
        }.joinToString("")
    }

    fun valueBar(title: String, value: Double, maxValue: Double, color: String, width: Double): String {
        val progress = if (maxValue > 0) (value / maxValue).coerceIn(0.0, 1.0) else 0.0
        val valueWidth = max(width * progress, min(width, 10.0))
        return buildString {
            append(PanelDraw.rect(0.0, 0.0, width, 40.0, 10.0, "#46393f"))
            append(PanelDraw.rect(0.0, 0.0, valueWidth, 40.0, 10.0, color, 0.2))
            append(PanelDraw.rect(width - 12.0, 8.0, 4.0, 24.0, 2.0, color))
            append(Fonts.poppinsBold.textPath(title, 10.0, 26.0, 18.0, "left baseline", "#fff"))
            append(Fonts.poppinsBold.textPath(Numbers.floor(value, 1), width - 20.0, 26.0, 18.0, "right baseline", "#fff"))
        }
    }
}
