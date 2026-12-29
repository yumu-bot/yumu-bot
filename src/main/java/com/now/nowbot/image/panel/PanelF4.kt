package com.now.nowbot.image.panel

import com.now.nowbot.image.card.CardA2
import com.now.nowbot.image.card.CardF4
import com.now.nowbot.image.card.f4Score
import com.now.nowbot.image.draw.ImageAssets
import com.now.nowbot.image.draw.Templates
import com.now.nowbot.image.draw.mapBackground
import com.now.nowbot.image.font.Fonts
import com.now.nowbot.image.font.TextPart
import com.now.nowbot.image.font.Typography
import com.now.nowbot.image.match.MatchShapes
import com.now.nowbot.image.scorelist.ScoreListGenerate
import com.now.nowbot.image.svg.Svg
import com.now.nowbot.image.util.ColorArray
import com.now.nowbot.image.util.Colors
import com.now.nowbot.image.util.Numbers
import com.now.nowbot.image.util.TimeFormat
import com.now.nowbot.model.match.Match.MatchRound
import com.now.nowbot.model.match.MatchRating
import com.now.nowbot.model.osu.LazerScore
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt

object PanelF4 {
    private const val MARK_INDEX = "<g id=\"Index\">"
    private const val MARK_BANNER = "<g style=\"clip-path: url(#clippath-PF-2);\">"
    private const val MARK_MAIN = "<g id=\"MainCard\">"
    private const val MARK_BODY = "<g id=\"BodyCard\">"
    private const val BODY_Y = 490
    private const val ROW_STEP = 195
    private const val COL_STEP = 458
    private const val BIG_STEP = 899

    fun render(rating: MatchRating, round: MatchRound, roundResult: Boolean, assets: ImageAssets): String {
        val stat = rating.match.statistics
        val matchTime = if (stat.endTime != null) {
            "match ends at: ${TimeFormat.formatted(stat.endTime)}"
        } else {
            "match starts at: ${TimeFormat.formatted(stat.startTime)} - in progress"
        }
        val requestTime = "$matchTime // request time: ${TimeFormat.nowTimestamp()}"
        val panelName = if (roundResult) {
            PanelBatchSupport.panelName("Round Results v3 (passive module)", "RR", requestTime)
        } else {
            PanelBatchSupport.panelName("Match Round v3 (!ymro)", "RO", requestTime)
        }
        val cover = assets.mapBackground(round.beatmap, "cover")
        val info = ScoreListGenerate.matchRating2CardA2(rating, assets, round.beatmap?.let { cover })
        var svg = Templates.read("Panel_F2.svg")
        svg = Svg.setText(svg, panelName, MARK_INDEX)
        svg = Svg.setText(svg, Svg.group(40.0, 40.0, CardA2.render(info, assets)), MARK_MAIN)
        svg = Svg.setText(svg, cover?.let { Svg.image(0.0, 0.0, 1920.0, 320.0, it, 0.7) }, MARK_BANNER)

        val scores = round.scores
        val teamVs = round.isTeamVS || round.teamType.isEmpty()
        val reds = scores.filter { it.playerStat?.team == "red" }
        val blues = scores.filter { it.playerStat?.team == "blue" }
        val banner = if (teamVs) teamBanner(round.winningTeam, reds, blues) else totalBanner(round.totalTeamScore)
        val avatars = ScoreListGenerate.ratingAvatars(scores.map { it.user }, assets)
        val cards = CardF4(round, assets, avatars)
        val body = StringBuilder()
        val bottom = if (teamVs) {
            val redBottom = drawGroup(body, cards, reds, blues, false)
            val blueBottom = drawGroup(body, cards, blues, reds, true)
            maxOf(redBottom, blueBottom)
        } else {
            drawGroup(body, cards, scores, null, false)
        }
        svg = Svg.setTexts(svg, listOf(Svg.group(0.0, 330.0, banner), body.toString()), MARK_BODY)
        val singleBigCardLayout = teamVs && maxOf(reds.size, blues.size) == 1
        val panelHeight = if (singleBigCardLayout) bottom + 40.0 else maxOf(1080.0, bottom + 40.0)
        return PanelBatchSupport.applyHeights(svg, panelHeight, panelHeight - 290.0, panelHeight - 290.0)
    }

    private data class Position(val x: Int, val y: Int, val big: Boolean)

    private fun position(index: Int, bigCount: Int, teamVs: Boolean, blue: Boolean): Position {
        if (index < bigCount) return Position(40 + (if (blue) 1 else index) * BIG_STEP, BODY_Y, true)
        var small = index - bigCount
        if (!teamVs && bigCount == 1) {
            if (small < 4) {
                val row = small / 2
                val edge = 40 + 879 + 62 * (1 - row * ROW_STEP / 355.0)
                return Position((edge + 20 - 28).roundToInt() + small % 2 * COL_STEP, BODY_Y + row * ROW_STEP, false)
            }
            small -= 4
        }
        val columns = if (teamVs) 2 else 4
        val column = small % columns + if (blue) 2 else 0
        val row = small / columns + if (bigCount > 0) 2 else 0
        return Position(40 + column * COL_STEP, BODY_Y + row * ROW_STEP, false)
    }

    private fun drawGroup(
        body: StringBuilder,
        cards: CardF4,
        scores: List<LazerScore>,
        enemies: List<LazerScore>?,
        blue: Boolean,
    ): Int {
        if (scores.isEmpty()) return 0
        // H2H has 12 slots and each large card costs 3 extra slots. A team keeps its large card even on overflow.
        val bigCount = if (enemies != null) {
            if (scores.size <= 5) 1 else 0
        } else {
            minOf(scores.size, 2, (12 - scores.size).coerceAtLeast(0) / 3)
        }
        var bottom = 0
        scores.forEachIndexed { index, score ->
            val (x, y, big) = position(index, bigCount, enemies != null, blue)
            val compare = when {
                enemies == null -> scores.first().f4Score
                enemies.isEmpty() -> 0L
                scores.size == 1 -> enemies.first().f4Score
                else -> enemies[(index.toDouble() / scores.lastIndex * enemies.lastIndex).roundToInt()].f4Score
            }
            val card = cards.render(score, compare, big, blue, "cf-$x-$y")
            body.append(Svg.group(x.toDouble(), y.toDouble(), card))
            bottom = maxOf(bottom, y + if (big) 355 else 160)
        }
        return bottom
    }

    private fun teamBanner(winner: String?, reds: List<LazerScore>, blues: List<LazerScore>): String {
        val red = reds.sumOf { it.f4Score }
        val blue = blues.sumOf { it.f4Score }
        val diff = red - blue
        val remaining = 1.0 - minOf(abs(diff), 1_000_000L) / 1_000_000.0
        val shift = if (diff > 0) 1420.0 - 950.4 else 500.0 - 970.4
        val raw = Numbers.jsRound(950.4 + shift * (1 - remaining * remaining))
        val min = ceil(370.6 + 20.0 + Fonts.poppinsBold.width(signed(diff), 30.0))
        val max = floor(1549.4 - 40.0 - Fonts.poppinsBold.width(signed(-diff), 30.0))
        val pointer = maxOf(min, minOf(max, raw))
        return buildString {
            if (reds.isNotEmpty()) append(teamSide("red", winner, red, diff, pointer))
            if (blues.isNotEmpty()) append(teamSide("blue", winner, blue, -diff, pointer + 20))
        }
    }

    private fun signed(value: Long): String = if (value > 0) "+$value" else value.toString()

    private fun teamSide(team: String, winner: String?, score: Long, diff: Long, inner: Double): String {
        val blue = team == "blue"
        val label = when (winner) {
            team -> "WIN!"
            null, "none" -> "TIE..."
            else -> "LOSS..."
        }
        val palette = if (blue) ColorArray.blue else ColorArray.red
        val colors = if (label == "LOSS...") palette.map { Colors.changeHexOKLabLightness(it, -0.3) } else palette
        val direction = if (blue) listOf(100, 0) else listOf(0, 100)
        val x = if (blue) inner - 4.4 else 296.0
        val width = if (blue) 1620.4 - inner else inner - 300.4
        val anchor = if (blue) "left baseline" else "right baseline"
        return buildString {
            append(MatchShapes.linearGradientParallelogram(x, 15.0, width, 50.0, 8.8, 0.0, 12.0, colors, direction))
            append(MatchShapes.linearGradientParallelogram(if (blue) 1549.4 else -40.6, 0.0, 390.0, 120.0, 21.2, 0.0, 12.0, colors, direction))
            append(Fonts.poppinsBold.textPath(label, if (blue) 1880.0 else 40.0, 86.0, 72.0, if (blue) "right baseline" else "left baseline", "#fff", 0.8))
            if (diff > 0) append(Fonts.poppinsBold.textPath(signed(diff), inner, 3.0, 30.0, anchor, "#fff", 1.0, true))
            append(totalText(score, if (blue) inner + 20 else inner - 20, anchor))
        }
    }

    private fun totalBanner(score: Long): String {
        return MatchShapes.linearGradientParallelogram(296.0, 15.0, 1575.2, 50.0, 8.8, 0.0, 12.0, ColorArray.deepGray) +
            MatchShapes.linearGradientParallelogram(-40.6, 0.0, 390.0, 120.0, 21.2, 0.0, 12.0, ColorArray.deepGray) +
            Fonts.poppinsBold.textPath("TOTAL", 40.0, 86.0, 72.0, "left baseline", "#fff", 0.5) +
            totalText(score, 902.0, "right baseline")
    }

    private fun totalText(score: Long, x: Double, anchor: String): String {
        val parts = Numbers.floorParts(score, -4)
        return Typography.multipleTextPath(
            listOf(TextPart(parts.integer, Fonts.poppinsBold, 60.0), TextPart(parts.decimal, Fonts.poppinsBold, 48.0)),
            x, 134.0, anchor, shadow = true,
        )
    }
}
