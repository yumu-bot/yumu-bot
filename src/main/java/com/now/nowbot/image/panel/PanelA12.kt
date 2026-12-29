package com.now.nowbot.image.panel

import com.now.nowbot.image.card.CardA1
import com.now.nowbot.image.card.CardC
import com.now.nowbot.image.draw.ImageAssets
import com.now.nowbot.image.draw.RemoteImageSource
import com.now.nowbot.image.draw.RenderReport
import com.now.nowbot.image.resource.RenderResourceLease
import com.now.nowbot.image.scorelist.PanelA12Param
import com.now.nowbot.image.scorelist.ScoreListGenerate
import com.now.nowbot.image.scorelist.ScoreListImages
import com.now.nowbot.image.scorelist.ScoreListLayout
import com.now.nowbot.image.scorelist.ScoreListOutputFormat
import com.now.nowbot.image.scorelist.ScoreListPanelRenderer
import com.now.nowbot.image.scorelist.ScoreListRenderResult
import com.now.nowbot.image.scorelist.renderScoreList

object PanelA12 {
    val outputFormat: ScoreListOutputFormat = ScoreListOutputFormat.DEFAULT

    fun toSvg(param: PanelA12Param, assets: ImageAssets): String {
        val panelName = ScoreListLayout.panelName("Player Most Played (!yme)", "EM")
        val meCardA1 = CardA1.render(param.user, null, assets)
        ScoreListImages.prefetchCovers(param.mostPlayed.mapNotNull { it.beatmapset }, assets)
        val cardCs = param.mostPlayed.mapIndexed { index, beatmap ->
            CardC.render(
                ScoreListGenerate.mostPlayed2CardC(
                    beatmap,
                    (param.page - 1) * 50 + index + 1,
                    assets,
                ),
                assets,
            )
        }
        return ScoreListPanelRenderer.layout(
            panelName, meCardA1, cardCs, ScoreListImages.randomBanner(assets, param.bannerIndex),
            page = param.page, maxPage = param.maxPage,
        )
    }

    fun render(
        param: PanelA12Param,
        lease: RenderResourceLease,
        remote: RemoteImageSource? = null,
        report: RenderReport = RenderReport(),
    ): ScoreListRenderResult {
        return renderScoreList(lease, remote, report) { assets -> toSvg(param, assets) }
    }
}
