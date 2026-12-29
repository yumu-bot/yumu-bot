package com.now.nowbot.image.panel

import com.now.nowbot.image.card.CardC3
import com.now.nowbot.image.card.CardC3Data
import com.now.nowbot.image.draw.ImageAssets
import com.now.nowbot.image.draw.Templates
import com.now.nowbot.image.draw.mapBackground
import com.now.nowbot.image.scorelist.ScoreListImages
import com.now.nowbot.image.svg.Svg
import com.now.nowbot.image.util.Colors
import com.now.nowbot.model.osu.Beatmapset
import com.now.nowbot.model.osu.OsuUser

object PanelA8 {
    private const val MARK_INDEX = "<g id=\"Index\">"
    private const val MARK_ME = "<g id=\"Me_Card_A1\">"
    private const val MARK_LIST = "<g id=\"List_Card_H\">"
    private const val MARK_BANNER = "<g style=\"clip-path: url(#clippath-PA4-1);\">"

    data class Entry(val set: Beatmapset, val beatmapID: Long, val version: String, val star: Double, val revealed: Boolean)

    fun render(user: OsuUser, cards: List<Entry>, assets: ImageAssets): String {
        var svg = Templates.read("Panel_A4.svg")
        svg = Svg.setText(svg, PanelBatchSupport.panelName("Guess Songs (!ymg)", "G"), MARK_INDEX)
        val sets = cards.map { it.set }.filter { it.beatmapsetID != 0L }.distinctBy { it.beatmapsetID }
        ScoreListImages.prefetchCovers(sets, assets)
        val imageSets = sets.associateBy { it.beatmapsetID }
        val meCardA1 = ScoreListImages.userCard(user, null, assets)
        svg = Svg.setText(svg, Svg.group(40.0, 40.0, meCardA1), MARK_ME)
        val stringC3s = cards.mapIndexed { index, entry ->
            val set = entry.set
            val imageSet = imageSets[set.beatmapsetID] ?: set
            val color = Colors.getStarRatingColor(entry.star)
            val card = CardC3Data(
                background = assets.mapBackground(imageSet, "cover"),
                cover = if (entry.revealed) assets.mapBackground(imageSet, "list@2x") else null,
                title = set.title,
                title2 = set.titleUnicode,
                left1 = "${set.artist} // ${set.creator}",
                left2 = "[${entry.version}]",
                label1 = "#${index + 1}",
                label2 = if (entry.revealed) entry.beatmapID.toString() else null,
                colorRrect = color,
                colorLabelRrect1 = color,
                colorLabelRrect2 = if (entry.revealed) color else "",
                colorLabelText = if (entry.star < 4) "#1c1719" else "#fff",
                blur = if (entry.revealed) 5.0 else 30.0,
            )
            val x = when {
                index % 2 == 1 -> 980.0
                index == cards.lastIndex -> 510.0
                else -> 40.0
            }
            val y = 330.0 + (index / 2) * 150.0
            Svg.group(x, y, CardC3.render(card, assets))
        }.joinToString("\n")
        svg = Svg.setText(svg, PanelBatchSupport.randomBanner(assets)?.let {
            Svg.image(0.0, 0.0, 1920.0, 320.0, it, 0.7)
        }, MARK_BANNER)
        svg = Svg.setText(svg, stringC3s, MARK_LIST)
        val panelHeight = PanelBatchSupport.panelHeight(cards.size, 110.0, 2, 290.0, 40.0)
        return PanelBatchSupport.applyHeights(svg, panelHeight, panelHeight - 290.0)
    }
}
