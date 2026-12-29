package com.now.nowbot.image.panel

import com.now.nowbot.image.draw.ImageAssets
import com.now.nowbot.image.draw.RemoteImageSource
import com.now.nowbot.image.draw.RenderReport
import com.now.nowbot.image.draw.Templates
import com.now.nowbot.image.maimai.MaiAssets
import com.now.nowbot.image.maimai.MaiCardA1
import com.now.nowbot.image.maimai.MaiDraw
import com.now.nowbot.image.maimai.MaiMV
import com.now.nowbot.image.maimai.MaiRenderResult
import com.now.nowbot.image.maimai.maiImageAssets
import com.now.nowbot.image.resource.RenderResourceLease
import com.now.nowbot.image.svg.Svg
import com.now.nowbot.service.messageServiceImpl.MaiVersionScoreService
import kotlin.math.max

object PanelMV {
    private const val MARK_INDEX = "<g id=\"Index\">"
    private const val MARK_CARD_A1 = "<g id=\"CardA1\">"
    private const val MARK_CARD_I = "<g id=\"CardI\">"
    private const val MARK_BANNER = "<g style=\"clip-path: url(#clippath-MA1-1);\">"

    fun toSvg(
        param: MaiVersionScoreService.MaiVersionResponse,
        lease: RenderResourceLease,
        remote: RemoteImageSource? = null,
    ): String = render(param, lease, remote).svg

    fun render(
        param: MaiVersionScoreService.MaiVersionResponse,
        lease: RenderResourceLease,
        remote: RemoteImageSource? = null,
    ): MaiRenderResult {
        val report = RenderReport()
        val assets = maiImageAssets(lease, remote, report)
        return MaiRenderResult(render(param, assets, report), report)
    }

    fun render(
        param: MaiVersionScoreService.MaiVersionResponse,
        assets: ImageAssets,
        report: RenderReport = RenderReport(),
    ): String {
        val mai = MaiAssets(assets)
        val plateList = param.plateList
        val stringSd = StringBuilder()
        val baseSd = StringBuilder()
        var currentY = 0

        for (group in plateList) {
            if (group.count == 0) continue

            mai.prefetchCovers(group.progress.map { it.songID.toLong() })
            val label = MaiMV.label(group)
            baseSd.append(MaiMV.area(currentY, group))
            baseSd.append(Svg.group(40.0, 330.0 + 146.0 * currentY, label))

            var cardSubIndex = 1
            for (progress in group.progress) {
                val cardXPixel = 40.0 + 155.0 * (cardSubIndex % 12)
                val cardYPixel = 330.0 + 146.0 * (currentY + cardSubIndex / 12)
                stringSd.append(Svg.group(cardXPixel, cardYPixel, MaiMV.card(progress, assets)))
                cardSubIndex++
            }

            currentY += (cardSubIndex - 1) / 12 + 1
        }

        val mvHeight = max(currentY * 146.0 - 20.0, 0.0)
        val cardHeight = mvHeight + 80.0
        val panelHeight = cardHeight + 290.0

        var svg = Svg.removeXmlDeclaration(Templates.read("Panel_MA.svg"))
        svg = PanelBatchSupport.applyHeights(svg, panelHeight, cardHeight)
        svg = Svg.setText(svg, MaiDraw.panelName("Maimai Version Plate (!ymmv)", "MV"), MARK_INDEX)
        svg = Svg.setTexts(svg, listOf(
            Svg.group(40.0, 40.0, MaiCardA1.render(param.user, assets)),
            Svg.group(1300.0, 40.0, MaiMV.component(param, assets)),
        ), MARK_CARD_A1)
        svg = Svg.setText(svg, baseSd.toString() + stringSd.toString(), MARK_CARD_I)

        val banner = mai.randomBanner()
        svg = Svg.setText(
            svg,
            banner?.let { Svg.image(0.0, 0.0, 1920.0, 320.0, it, 0.7) },
            MARK_BANNER,
        )
        return svg
    }
}
