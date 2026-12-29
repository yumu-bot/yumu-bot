package com.now.nowbot.image.component.e7

import com.now.nowbot.image.draw.ImageAssets
import com.now.nowbot.image.draw.Mods
import com.now.nowbot.image.draw.PanelDraw
import com.now.nowbot.image.draw.avatar
import com.now.nowbot.image.font.Fonts
import com.now.nowbot.image.font.TextPart
import com.now.nowbot.image.font.Typography
import com.now.nowbot.image.svg.Svg
import com.now.nowbot.image.util.Colors
import com.now.nowbot.image.util.Numbers
import com.now.nowbot.model.osu.Beatmap
import com.now.nowbot.model.osu.LazerMod
import com.now.nowbot.model.osu.MicroUser
import kotlin.math.sqrt

data class E2Data(val density: IntArray, val beatmap: Beatmap, val rank: String)
data class E5Data(val favorite: Long, val playCount: Long)
data class E8Data(val mods: List<LazerMod>)
data class E11Data(val background: String?)
data class E12Data(val scoringType: String, val teamType: String, val vsType: String, val playerCount: Int)
data class E13Data(val players: List<MicroUser>)

object E7Components {
    fun e2(data: E2Data): String {
        val beatmap = data.beatmap
        val density = data.density.map { it.toDouble() }
        val fails = beatmap.fails
        val retries = beatmap.retries
        val pass = beatmap.passCount ?: 0
        val play = beatmap.playCount
        val passPercent = if (play > 0) Numbers.jsRound(pass.toDouble() / play * 100).toLong() else 0
        val scale = when {
            beatmap.starRating <= 1 -> 0.1
            beatmap.starRating <= 8 -> sqrt(((beatmap.starRating - 1) / 7 * 0.9) + 0.1)
            else -> 1.0
        }
        val densityMax = if (density.isNotEmpty()) density.max() / scale else 0.0
        val rf = fails.indices.map { it -> fails[it].toDouble() + retries.getOrElse(it) { 0 } }
        val rfMax = rf.maxOrNull() ?: 0.0
        val color = Colors.getRankColor(data.rank)
        return PanelDraw.rect(0.0, 0.0, 490.0, 250.0, 20.0, "#382e32") +
            PanelDraw.lineChart(density, densityMax, 0.0, 15.0, 115.0, 460.0, 80.0, color, 1.0, 0.4, 3.0) +
            PanelDraw.barChart(rf, rfMax, 0.0, 15.0, 235.0, 460.0, 80.0, 2.0, 0.0, "#f6d659") +
            PanelDraw.barChart(fails.map { it.toDouble() }, rfMax, 0.0, 15.0, 235.0, 460.0, 80.0, 2.0, 0.0, "#ed6c9e") +
            Fonts.poppinsBold.textPath("Density", 15.0, 28.0, 18.0, "left baseline", "#fff") +
            Fonts.poppinsBold.textPath("Retry & Fail", 15.0, 138.0, 18.0, "left baseline", "#fff") +
            Fonts.poppinsBold.textPath(Numbers.floor(beatmap.beatmapset?.rating?.toString()?.toDouble() ?: 0.0, 1) + " / 10", 475.0, 28.0, 18.0, "right baseline", "#fff") +
            Fonts.poppinsBold.textPath("$pass / $play [$passPercent%]", 475.0, 138.0, 18.0, "right baseline", "#fff")
    }

    fun e5(data: E5Data, assets: ImageAssets): String {
        var svg = "<g id=\"Base_OE5\"></g><g id=\"Text_OE5\"></g>"
        val fav = Fonts.poppinsBold.textPath(Numbers.floor(data.favorite, 1, -1), 78.0, 25.0, 16.0, "right baseline", "#fff")
        val pc = Fonts.poppinsBold.textPath(Numbers.floor(data.playCount, 1, -1), 78.0, 47.0, 16.0, "right baseline", "#fff")
        svg = Svg.setTexts(svg, listOf(fav, pc), "<g id=\"Text_OE5\">")
        svg = Svg.setText(svg, assets.local("object-beatmap-favorite.png")?.let { Svg.image(12.0, 9.0, 18.0, 18.0, it) }, "<g id=\"Text_OE5\">")
        svg = Svg.setText(svg, assets.local("object-beatmap-playcount.png")?.let { Svg.image(12.0, 32.0, 18.0, 18.0, it) }, "<g id=\"Text_OE5\">")
        return Svg.setText(svg, PanelDraw.rect(0.0, 0.0, 90.0, 60.0, 20.0, "#382e32", 1.0), "<g id=\"Base_OE5\">")
    }

    fun e8(data: E8Data, assets: ImageAssets): String {
        var svg = "<g id=\"Base_OE8\"></g><g id=\"Mods_OE8\"></g><g id=\"Text_OE8\"></g>"
        val mods = Mods.drawLazerMods(data.mods, 480.0, 4.0, 70.0, 450.0, "right", 8.0, true, true, assets).svg
        svg = Svg.setText(svg, mods, "<g id=\"Mods_OE8\">")
        svg = Svg.setText(svg, Fonts.poppinsBold.textPath("Mods", 15.0, 28.0, 18.0, "left baseline", "#fff"), "<g id=\"Text_OE8\">")
        return Svg.setText(svg, PanelDraw.rect(0.0, 0.0, 490.0, 80.0, 20.0, "#382e32", 1.0), "<g id=\"Base_OE8\">")
    }

    fun e11(data: E11Data, assets: ImageAssets): String {
        var svg = "<defs><clipPath id=\"clippath-OE11-1\"><polygon points=\"410 80 220 190 220 410 410 520 600 410 600 190 410 80\" style=\"fill: none;\"/></clipPath></defs>" +
            "<g id=\"Base_OE11\"></g><g id=\"Background_OE11\" style=\"clip-path: url(#clippath-OE11-1);\"></g><g id=\"Overlay_OE11\"></g>"
        svg = Svg.setText(svg, assets.local("object-beatmap-hexagon.png")?.let { Svg.image(200.0, 75.0, 420.0, 450.0, it) }, "<g id=\"Overlay_OE11\">")
        svg = Svg.setText(svg, data.background?.let { Svg.image(220.0, 95.0, 380.0, 410.0, it) }, "<g id=\"Background_OE11\" style=\"clip-path: url(#clippath-OE11-1);\">")
        return Svg.setText(svg, assets.local("object-beatmap-mask.png")?.let { Svg.image(200.0, 75.0, 420.0, 450.0, it) }, "<g id=\"Base_OE11\">")
    }

    fun e12(data: E12Data): String {
        val textArray = listOf(
            TextPart(data.teamType, Fonts.poppinsBold, 84.0, "#fff"),
            TextPart(" ${data.vsType}", Fonts.poppinsBold, 48.0, "#fff"),
            TextPart(" / ${data.scoringType}", Fonts.poppinsBold, 24.0, "#fff"),
        )
        val texts = Typography.multipleTextPath(textArray, 20.0, 88.0, "left baseline")
        val title = Fonts.poppinsBold.textPath("Scoring Type", 475.0, 28.0, 18.0, "right baseline", "#fff")
        val width = maxOf((data.playerCount / 16.0) * 460.0, 30.0)
        val defs = """
            <defs>
                <clipPath id="clippath-OE12-6"><rect x="15" y="105" width="460" height="30" rx="15" ry="15"/></clipPath>
                <linearGradient id="grad-OE12-16" x1="0%" y1="50%" x2="100%" y2="50%">
                    <stop offset="0%" stop-color="#4FACFE"/><stop offset="100%" stop-color="#00F2FE"/>
                </linearGradient>
            </defs>
        """.trimIndent()
        val track = PanelDraw.rect(15.0, 105.0, 460.0, 30.0, 15.0, "url(#grad-OE12-16)", 0.2)
        val playerRect = PanelDraw.rect(15.0, 105.0, width, 30.0, 15.0, "url(#grad-OE12-16)")
        val playerText = Fonts.poppinsBold.textPath(data.playerCount.toString(), 15.0 + width - 10.0, 128.0, 24.0, "right baseline", "#fff")
        return defs + PanelDraw.rect(0.0, 0.0, 490.0, 150.0, 20.0, "#382e32", 1.0) + track +
            "<g clip-path=\"url(#clippath-OE12-6)\">$playerRect</g>" + playerText + title + texts
    }

    fun cardE7(player: MicroUser, showName: Boolean, assets: ImageAssets): String {
        if (player.avatarUrl.isNullOrBlank()) return ""
        val avatar = assets.avatar(player.avatarUrl) ?: return ""
        var svg = "<defs><clipPath id=\"clippath-CE7-1\"><circle cx=\"50\" cy=\"40\" r=\"40\" style=\"fill: none;\"/></clipPath></defs>" +
            "<g id=\"Base_CE7\"></g><g id=\"Background_CE7\" style=\"clip-path: url(#clippath-CE7-1);\"></g><g id=\"Text_CE7\"></g>"
        svg = Svg.setText(svg, Svg.image(10.0, 0.0, 80.0, 80.0, avatar), "<g id=\"Background_CE7\" style=\"clip-path: url(#clippath-CE7-1);\">")
        val name = if (showName) Fonts.torus.textPath(Fonts.torus.cutStringTail(player.username, 18.0, 104.0), 50.0, 100.0, 18.0, "center baseline", "#fff") else ""
        return Svg.setText(svg, name, "<g id=\"Text_CE7\">")
    }

    fun e13(data: E13Data, assets: ImageAssets): String {
        var svg = "<g id=\"Base_OE13\"></g><g id=\"Avatar_OE13\"></g><g id=\"Text_OE13\"></g>"
        val title = Fonts.poppinsBold.textPath("Lobby", 15.0, 28.0, 18.0, "left baseline", "#fff")
        val showName = data.players.size <= 12
        val spacing = if (showName) 135.0 else 100.0
        val players = data.players.take(16).mapIndexed { index, player ->
            Svg.group(index % 4 * 118.0 + 18.0, index / 4 * spacing + 40.0, cardE7(player, showName, assets))
        }
        svg = Svg.setTexts(svg, players, "<g id=\"Avatar_OE13\">")
        val withTitle = Svg.setText(svg, title, "<g id=\"Text_OE13\">")
        return Svg.setText(withTitle, PanelDraw.rect(0.0, 0.0, 490.0, 440.0, 20.0, "#382e32", 1.0), "<g id=\"Base_OE13\">")
    }

}
