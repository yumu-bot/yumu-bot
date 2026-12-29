package com.now.nowbot.image.panel

import com.now.nowbot.image.card.CardA1
import com.now.nowbot.image.card.CardC
import com.now.nowbot.image.draw.ImageAssets
import com.now.nowbot.image.draw.RemoteImageSource
import com.now.nowbot.image.draw.RenderReport
import com.now.nowbot.image.resource.RenderResourceLease
import com.now.nowbot.image.scorelist.PanelA7Param
import com.now.nowbot.image.scorelist.ScoreListGenerate
import com.now.nowbot.image.scorelist.ScoreListImages
import com.now.nowbot.image.scorelist.ScoreListLayout
import com.now.nowbot.image.scorelist.ScoreListOutputFormat
import com.now.nowbot.image.scorelist.ScoreListPanelRenderer
import com.now.nowbot.image.scorelist.ScoreListRenderResult
import com.now.nowbot.image.scorelist.renderScoreList
import com.now.nowbot.image.util.Numbers

object PanelA7 {
    val outputFormat: ScoreListOutputFormat = ScoreListOutputFormat.DEFAULT

    fun toSvg(param: PanelA7Param, assets: ImageAssets): String {
        val panelName = ScoreListLayout.panelName("BP Fixed (!ymbf)", "BF")
        val user = param.user
        val base = CardA1.factory(user, null, assets, param.profileCard, param.bannerIndex)
        val theoretical = if (param.pp != 0.0) param.pp else user?.pp ?: 0.0
        val delta = Numbers.jsRound(theoretical - (user?.pp ?: 0.0)).toLong()
        val meData = base.copy(
            right1 = if (delta > 1) "+${delta}PP" else "",
            right2 = "fixed \"choked S / miss <= 1%\"",
            right3b = Numbers.jsRound(theoretical).toLong().toString(),
            right3m = "PP",
        )
        val meCardA1 = CardA1.render(meData, assets)

        ScoreListImages.prefetchCovers(param.scores.map { it.score.beatmapset }, assets)
        val cardCs = param.scores.map { score ->
            val card = ScoreListGenerate.fixedBestScore2CardC(score, score.index, score.indexAfter, assets)
            val deltaPP = Numbers.jsRound(score.fcPP - score.score.pp).toLong()
            CardC.render(
                card.copy(
                    indexB = if (score.fcPP > 0) Numbers.jsRound(score.fcPP).toLong().toString() else "",
                    indexL = (if (deltaPP > 0) "+" else "") + deltaPP + "PP",
                    indexLSize = 24.0,
                ),
                assets,
            )
        }
        return ScoreListPanelRenderer.layout(
            panelName, meCardA1, cardCs, ScoreListImages.banner(param.banner, assets, param.bannerIndex),
            page = param.page, maxPage = param.maxPage,
        )
    }

    fun render(
        param: PanelA7Param,
        lease: RenderResourceLease,
        remote: RemoteImageSource? = null,
        report: RenderReport = RenderReport(),
    ): ScoreListRenderResult {
        return renderScoreList(lease, remote, report) { assets -> toSvg(param, assets) }
    }
}
