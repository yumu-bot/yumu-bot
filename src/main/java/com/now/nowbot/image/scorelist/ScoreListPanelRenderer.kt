package com.now.nowbot.image.scorelist

import com.now.nowbot.image.card.CardC
import com.now.nowbot.image.card.CardI4
import com.now.nowbot.image.draw.ImageAssets
import com.now.nowbot.image.panel.PanelBatchSupport
import com.now.nowbot.image.svg.Svg
import com.now.nowbot.model.osu.LazerScore
import com.now.nowbot.model.osu.OsuUser

internal object ScoreListPanelRenderer {
    fun render(
        user: OsuUser?,
        history: OsuUser?,
        scores: List<LazerScore>,
        ranks: List<Int>,
        compact: Boolean,
        panelName: String,
        sign: String,
        requestTime: String,
        bannerIndex: Int?,
        assets: ImageAssets,
        preloadScores: List<LazerScore> = scores,
    ): String {
        val meCardA1 = ScoreListImages.userCard(user, history, assets, bannerIndex)
        // A4 按谱面集复用首条成绩的图. A5 预取读 score, 未命中时按 scores 逐条回退.
        val firstBySet = buildMap<Long, LazerScore> {
            for (score in preloadScores) {
                val id = score.beatmapset.beatmapsetID
                if (id != 0L) putIfAbsent(id, score)
            }
        }
        val sources = scores.map { firstBySet[it.beatmapset.beatmapsetID] ?: it }
        ScoreListImages.prefetchCovers(sources.map { it.beatmapset }, assets, compact)
        val cards = scores.mapIndexed { index, score ->
            val rank = ScoreListLayout.rankAt(ranks, index)
            val listCover = ScoreListImages.scoreBackground(sources[index], "list@2x", assets)
            if (compact) {
                CardI4.render(ScoreListGenerate.score2CardI4(score, rank, assets, listCover), assets)
            } else {
                val cover = ScoreListImages.scoreBackground(sources[index], "cover", assets)
                CardC.render(ScoreListGenerate.score2CardC(score, rank, assets, listCover, cover), assets)
            }
        }
        return layout(
            ScoreListLayout.panelName(panelName, sign, requestTime), meCardA1, cards,
            ScoreListImages.randomBanner(assets, bannerIndex), compact,
        )
    }

    fun layout(
        title: String,
        me: String,
        cards: List<String>,
        banner: String?,
        compact: Boolean = false,
        page: Int? = null,
        maxPage: Int = 0,
    ): String {
        val panelHeight = if (compact) ScoreListLayout.panelHeight(cards.size, 130, 5, interval = 15)
            else ScoreListLayout.panelHeight(cards.size)
        val cardHeight = panelHeight - 290
        var svg = ScoreListLayout.panelA4(panelHeight, cardHeight)
        svg = Svg.setText(svg, title, ScoreListLayout.MARK_INDEX)
        svg = Svg.setText(svg, Svg.group(40.0, 40.0, me), ScoreListLayout.MARK_ME)
        svg = Svg.setText(svg, ScoreListLayout.bannerSvg(banner), ScoreListLayout.MARK_BANNER_A4)
        val stringCards = cards.mapIndexed { index, card ->
            if (compact) {
                ScoreListLayout.cardAt(40.0 + index % 5 * 372, 330.0 + index / 5 * 145, card)
            } else {
                val x = when {
                    index % 2 == 1 -> 980.0
                    index == cards.lastIndex -> 510.0
                    else -> 40.0
                }
                ScoreListLayout.cardAt(x, 330.0 + index / 2 * 150, card)
            }
        }.joinToString("\n")
        svg = Svg.setText(svg, stringCards, ScoreListLayout.MARK_LIST)
        if (page != null) {
            svg = Svg.setText(svg, PanelBatchSupport.page(page, maxPage, panelHeight.toDouble()), ScoreListLayout.MARK_LIST)
        }
        return svg
    }
}
