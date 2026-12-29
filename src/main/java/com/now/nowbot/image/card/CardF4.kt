package com.now.nowbot.image.card

import com.now.nowbot.image.draw.ImageAssets
import com.now.nowbot.image.draw.PanelDraw
import com.now.nowbot.image.font.Fonts
import com.now.nowbot.image.font.TextPart
import com.now.nowbot.image.font.Typography
import com.now.nowbot.image.match.MatchShapes
import com.now.nowbot.image.svg.Svg
import com.now.nowbot.image.util.ColorArray
import com.now.nowbot.image.util.Colors
import com.now.nowbot.image.util.GameModes
import com.now.nowbot.image.util.Numbers
import com.now.nowbot.image.util.PanelColor
import com.now.nowbot.model.match.Match.MatchRound
import com.now.nowbot.model.osu.LazerScore
import kotlin.math.abs
import kotlin.math.ceil

// F4 reads score || legacy_total_score, but LazerScore.score is serialized as total_score, not score.
internal val LazerScore.f4Score: Long get() = legacyScore ?: 0L

internal class CardF4(round: MatchRound, private val assets: ImageAssets, private val avatars: Map<Long, String?>) {
    private val font = Fonts.poppinsBold
    private val maxCombo = round.beatmap?.maxCombo ?: 0
    private val maxScore = round.scores.maxOfOrNull { it.f4Score }?.toDouble() ?: 0.0
    private val minScore = round.scores.minOfOrNull { it.f4Score }?.toDouble() ?: 0.0
    private val minAccuracy = round.scores.minOfOrNull { it.lazerAccuracy } ?: 0.0
    private val comboColors = ColorArray.lightGreen.map { Colors.changeHexOKLabLightness(it, -0.1) }
    private val accuracyColors = ColorArray.red.map { Colors.changeHexOKLabLightness(it, -0.1) }

    fun render(score: LazerScore, compare: Long, big: Boolean, blue: Boolean, id: String): String {
        val passed = score.playerStat?.pass ?: score.passed
        val avatar = avatars[score.user.userID] ?: assets.local("avatar-guest.png")
        val background = assets.local(GameModes.rankBackgroundFile(score.lazerRank, passed))
        val icon = assets.local(GameModes.rankImageFile(score.lazerRank))
        val avatarOffset = if (!big && blue) 295.0 else 0.0
        val avatarClip = if (big) {
            MatchShapes.roundedParallelogram(311.0, 22.0, 280.0, 220.0, 38.0, 0.0, 12.0, "none")
        } else {
            MatchShapes.roundedParallelogram(13.0 + avatarOffset, 3.0, 140.0, 100.0, 18.0, 0.0, 12.0, "none")
        }
        val portrait = avatar?.let {
            if (big) Svg.image(300.0, -30.0, 336.0, 336.0, it) else Svg.image(14.0 + avatarOffset, -23.0, 155.0, 156.0, it)
        }.orEmpty()
        val clippedAvatar = "<g clip-path=\"url(#$id-avatar)\">$portrait</g>"
        return buildString {
            append("<defs><clipPath id=\"$id-base\">${base(big, "none")}</clipPath>")
            append("<clipPath id=\"$id-avatar\">$avatarClip</clipPath>")
            append("""<filter id="$id-blur" height="110%" width="110%" x="-5%" y="-5%" filterUnits="userSpaceOnUse">
                <feGaussianBlur in="userSpaceOnUse" stdDeviation="15" result="blur"/></filter></defs>""")
            append(MatchShapes.shadow(base(big, PanelColor.middle()), color = PanelColor.base()))
            if (background != null) {
                append("<g clip-path=\"url(#$id-base)\" filter=\"url(#$id-blur)\">")
                append(if (big) Svg.image(0.0, 0.0, 941.0, 355.0, background, 0.4) else Svg.image(0.0, -4.0, 466.0, 177.0, background, 0.3))
                append("</g>")
            }
            if (big) {
                append(clippedAvatar)
                append(namePlate(score.user.username))
                append(badges(score, passed, true))
                if (icon != null) append(Svg.image(808.0, 2.0, 120.0, 120.0, icon))
                append(mods(score, true))
                append(largeMetrics(score, compare))
                append(statBar(score, passed, true))
            } else {
                append(smallMetrics(score, compare, blue))
                append(statBar(score, passed, false))
                append(badges(score, passed, false))
                append(mods(score, false))
                if (icon != null) append(Svg.image(377.0, 103.0, 60.0, 60.0, icon))
                append(clippedAvatar)
            }
        }
    }

    private fun base(big: Boolean, fill: String): String = if (big) {
        MatchShapes.roundedParallelogram(0.0, 0.0, 879.0, 355.0, 62.0, 0.0, 24.0, fill)
    } else {
        MatchShapes.roundedParallelogram(0.0, 0.0, 438.0, 160.0, 28.0, 0.0, 12.0, fill)
    }

    private fun namePlate(name: String): String {
        val width = ceil(font.width(name, 30.0) + 30)
        val x = Numbers.jsRound(453 - (width + 7) / 2)
        return MatchShapes.roundedParallelogram(x, 222.0, width, 40.0, 7.0, 0.0, 12.0, PanelColor.top()) +
            font.textPath(name, 453.0, 252.0, 30.0, "center baseline", "#fff")
    }

    private fun bar(x: Double, y: Double, width: Double, height: Double, fill: Double, colors: List<String>): String {
        val base = MatchShapes.roundedParallelogram(x, y, width, height, 4.0, 0.0, 6.0, PanelColor.top())
        return if (fill <= 0) base else base + MatchShapes.linearGradientParallelogram(x, y, fill, height, 4.0, 0.0, 6.0, colors)
    }

    private fun parts(first: String, second: String, x: Double, y: Double, big: Boolean): String {
        return Typography.multipleTextPath(
            listOf(TextPart(first, font, if (big) 30.0 else 18.0), TextPart(second, font, if (big) 24.0 else 18.0)),
            x, y, "right baseline", shadow = true,
        )
    }

    private fun delta(value: Long, x: Double, y: Double, anchor: String): String {
        val text = (if (value > 0) "+" else if (value < 0) "-" else "") + Numbers.floor(abs(value), 1)
        val color = if (value > 0) "#c2e5c3" else if (value < 0) "#ffcdd2" else "none"
        return font.textPath(text, x, y, 18.0, anchor, color, 1.0, true)
    }

    private fun smallMetrics(score: LazerScore, compare: Long, blue: Boolean): String = buildString {
        val dx = if (blue) -145.0 else 0.0
        val total = score.f4Score
        val acc = Numbers.roundParts(score.lazerAccuracy * 100, 2)
        val name = font.cutStringTail(score.user.username, 30.0, 267.0)
        append(bar(171 + dx, 52.0, 272.0, 20.0, Numbers.normalize(total.toDouble(), maxScore, minScore - 1, 272.0, 20.0), ColorArray.cyan))
        append(bar(165 + dx, 83.0, 147.0, 20.0, Numbers.normalize(score.maxCombo.toDouble(), maxCombo.toDouble(), 0.0, 147.0, 10.0), comboColors))
        append(bar(325 + dx, 83.0, 110.0, 20.0, Numbers.normalize(score.lazerAccuracy, 1.0, minAccuracy - 0.01, 110.0, 10.0), accuracyColors))
        append(font.textPath(name, if (blue) 291.0 else 183.0, 37.0, 30.0, if (blue) "right baseline" else "left baseline", "#fff", 1.0, true))
        append(delta(total - compare, 179 + dx, 65.0, "left baseline"))
        append(font.textPath(Numbers.floor(total, -4), 436 + dx, 66.0, 24.0, "right baseline", "#fff", 1.0, true))
        append(parts(score.maxCombo.toString(), "x", 307 + dx, 96.0, false))
        append(parts(acc.integer, acc.decimal + "%", 429 + dx, 96.0, false))
    }

    private fun largeMetrics(score: LazerScore, compare: Long): String = buildString {
        val total = score.f4Score
        val value = Numbers.floorParts(total, -4)
        val width = font.width(value.integer, 30.0) + font.width(value.decimal, 24.0)
        val acc = Numbers.roundParts(score.lazerAccuracy * 100, 2)
        append(bar(33.0, 277.0, 410.0, 25.0, Numbers.normalize(total.toDouble(), maxScore, minScore - 1, 410.0, 25.0), ColorArray.cyan))
        append(parts(value.integer, value.decimal, 432.0, 294.0, true))
        append(delta(total - compare, Numbers.jsRound(432 - width - 20), 294.0, "right baseline"))
        append(bar(458.0, 277.0, 195.0, 25.0, Numbers.normalize(score.maxCombo.toDouble(), maxCombo.toDouble(), 0.0, 195.0, 10.0), comboColors))
        append(parts(score.maxCombo.toString(), "x", 642.0, 294.0, true))
        append(bar(668.0, 277.0, 194.0, 25.0, Numbers.normalize(score.lazerAccuracy, 1.0, minAccuracy - 0.01, 194.0, 10.0), accuracyColors))
        append(parts(acc.integer, acc.decimal + "%", 855.0, 294.0, true))
    }

    private fun judge(score: LazerScore, passed: Boolean): Pair<String, List<String>> {
        // The match payload has neither perfect nor mode_int. JS does not use legacy_perfect or ruleset_id here.
        val almost = score.maxCombo > maxCombo * 0.9
        return when {
            !passed || score.lazerRank == "F" -> "LOST" to ColorArray.red
            score.lazerRank == "X" || score.lazerRank == "XH" -> "PERFECT" to ColorArray.orange
            score.statistics.miss == 0 && almost -> "FULLCOMBO" to ColorArray.green
            score.statistics.miss == 0 -> "FULLCOMBO-" to ColorArray.yellow
            almost -> "CLEAR+" to ColorArray.cyan
            else -> "CLEAR" to ColorArray.blue
        }
    }

    private fun badges(score: LazerScore, passed: Boolean, big: Boolean): String {
        val ranking = score.ranking ?: 0
        val colors = when (ranking) {
            1 -> ColorArray.gold
            2 -> ColorArray.silver
            3 -> ColorArray.bronze
            else -> listOf(PanelColor.middle(), PanelColor.overlay())
        }
        val size = if (big) 30.0 else 18.0
        val skew = if (big) 7.0 else 4.0
        val height = if (big) 40.0 else 20.0
        fun pill(x: Double, y: Double, width: Double, palette: List<String>) = MatchShapes.linearGradientParallelogram(
            x, y, width, height, skew, 0.0, 6.0, palette.map { Colors.changeHexOKLabLightness(it, -0.2) }, listOf(80, 20), listOf(100, 0),
        )
        val rankPill = if (big) pill(77.0, 22.0, 60.0, colors) else pill(13.0, 132.0, 30.0, colors)
        val rankText = Typography.multipleTextPath(
            listOf(TextPart("#", font, size - 6), TextPart(ranking.toString(), font, size)),
            if (big) 110.0 else 30.0, if (big) 53.0 else 149.0, "center baseline", shadow = true,
        )
        val (label, palette) = judge(score, passed)
        val width = maxOf(if (big) 110.0 else 80.0, ceil(font.width(label, size) + 16))
        val x = if (big) 65.0 else 50.0
        val center = Numbers.jsRound(x + (width + skew) / 2)
        return rankPill + rankText + pill(x, if (big) 77.0 else 132.0, width, palette) +
            font.textPath(label, center, if (big) 108.0 else 148.0, size, "center baseline", "#fff", 1.0, true)
    }

    private fun mods(score: LazerScore, big: Boolean): String = buildString {
        val entries = score.mods.flatMap { mod ->
            mod.acronym.chunked(2).filterNot { it == "NF" }.map { it to Colors.getModColor(it, mod.color) }
        }
        val size = if (big) 30.0 else 18.0
        var right = 365.0
        (if (big) entries else entries.asReversed()).forEachIndexed { index, (name, color) ->
            val colors = if (color == "none") ColorArray.amber else listOf(color)
            val width = maxOf(if (big) 0.0 else 40.0, ceil(font.width(name, size) + 16))
            if (big) {
                val x = Numbers.jsRound(Numbers.jsRound(896.5 - index * 8.75) - width - 3.5)
                val y = 132.0 + 50 * index
                append(MatchShapes.linearGradientParallelogram(x, y, width, 40.0, 7.0, 0.0, 6.0, colors, listOf(0, 0), listOf(0, 100)))
                append(font.textPath(name, Numbers.jsRound(x + width + 3.5 - 8), y + 31, size, "right baseline", "#fff", 1.0, true))
            } else {
                val x = right - width - 4
                append(MatchShapes.linearGradientParallelogram(x, 132.0, width, 20.0, 4.0, 0.0, 6.0, colors))
                append(font.textPath(name, x + width - 6, 148.0, size, "right baseline", "#fff", 1.0, true))
                right = x - 4
            }
        }
    }

    private fun statBar(score: LazerScore, passed: Boolean, big: Boolean): String {
        val x = if (big) 105.0 else 19.0
        val y = if (big) 322.0 else 113.0
        val height = if (big) 15.0 else 10.0
        val width = if (big) 679.0 else 351.0
        val interval = if (big) 10.0 else 4.0
        val values = CardA4.statArray(score)
        if (values.sum() <= 0) return ""
        val colors = CardA4.statColors(score.ruleset.toInt())
        val widths = CardA4.statWidthArray(score.totalHit.toDouble(), passed, values, if (big) 30.0 else 22.0, width, interval)
        val labels = mutableListOf<StatLabel>()
        var cursor = x
        return buildString {
            for (i in values.indices) {
                val w = widths[i]
                if (values[i] == 0 || w <= 0) continue
                val palette = colors[i].map { Colors.changeHexOKLabLightness(it, -0.3) }
                append(PanelDraw.linearGradientRect(cursor, y, w, height, height / 2, palette))
                labels += StatLabel(values[i].toString(), cursor + w / 2)
                cursor += w + interval
            }
            val size = layoutLabels(labels, x, width, if (big) 24.0 else 16.0)
            for (label in labels) {
                append(font.textPath(label.text, label.x, if (big) 338.0 else 123.0, size, "center baseline", "#fff", 1.0, true))
            }
        }
    }

    private data class StatLabel(val text: String, var x: Double, var width: Double = 0.0)

    private fun layoutLabels(labels: List<StatLabel>, x: Double, width: Double, initialSize: Double): Double {
        if (labels.isEmpty()) return initialSize
        var size = initialSize
        while (true) {
            labels.forEach { it.width = font.width(it.text, size) }
            if (size <= 8 || labels.size == 1 || labels.sumOf { it.width } + 2 * labels.lastIndex <= width) break
            size--
        }
        for (i in 1 until labels.size) {
            val prev = labels[i - 1]
            val current = labels[i]
            current.x = maxOf(current.x, prev.x + prev.width / 2 + 2 + current.width / 2)
        }
        val last = labels.last()
        val overflow = last.x + last.width / 2 - (x + width)
        if (overflow > 0) labels.forEach { it.x -= overflow }
        val first = labels.first()
        val underflow = x - (first.x - first.width / 2)
        if (underflow > 0) labels.forEach { it.x += underflow }
        return size
    }
}
