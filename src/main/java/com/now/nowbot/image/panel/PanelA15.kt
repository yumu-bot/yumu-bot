package com.now.nowbot.image.panel

import com.now.nowbot.image.card.CardA1
import com.now.nowbot.image.card.CardC
import com.now.nowbot.image.draw.ImageAssets
import com.now.nowbot.image.draw.RemoteImageSource
import com.now.nowbot.image.draw.RenderReport
import com.now.nowbot.image.resource.RenderResourceLease
import com.now.nowbot.image.scorelist.PanelA15Param
import com.now.nowbot.image.scorelist.ScoreListGenerate
import com.now.nowbot.image.scorelist.ScoreListImages
import com.now.nowbot.image.scorelist.ScoreListLayout
import com.now.nowbot.image.scorelist.ScoreListOutputFormat
import com.now.nowbot.image.scorelist.ScoreListPanelRenderer
import com.now.nowbot.image.scorelist.ScoreListRenderResult
import com.now.nowbot.image.scorelist.renderScoreList
import com.now.nowbot.image.util.TimeFormat

object PanelA15 {
    val outputFormat: ScoreListOutputFormat = ScoreListOutputFormat.DEFAULT

    fun toSvg(param: PanelA15Param, assets: ImageAssets): String {
        val requestTime = "scores count: ${param.scores.size} // request time: ${TimeFormat.nowTimestamp()}"
        val panelName = ScoreListLayout.panelName("Top plays (!ymtp)", "TP", requestTime)
        val meCardA1 = CardA1.render(null, null, assets)
        ScoreListImages.prefetchAvatars(param.scores.map { it.user }, assets)
        ScoreListImages.prefetchCovers(param.scores.map { it.beatmapset }, assets)
        val cardCs = param.scores.mapIndexed { index, score ->
            CardC.render(
                ScoreListGenerate.topScore2CardC(score, param.firstScoreRank + index, assets),
                assets,
            )
        }
        return ScoreListPanelRenderer.layout(
            panelName, meCardA1, cardCs, ScoreListImages.banner(param.banner, assets, param.bannerIndex),
            page = param.page, maxPage = param.maxPage,
        )
    }

    fun render(
        param: PanelA15Param,
        lease: RenderResourceLease,
        remote: RemoteImageSource? = null,
        report: RenderReport = RenderReport(),
    ): ScoreListRenderResult {
        return renderScoreList(lease, remote, report) { assets -> toSvg(param, assets) }
    }
}
