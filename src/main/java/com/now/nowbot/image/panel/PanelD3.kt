package com.now.nowbot.image.panel

import com.now.nowbot.image.card.CardA1
import com.now.nowbot.image.component.profile.D3Components
import com.now.nowbot.image.draw.ImageAssets
import com.now.nowbot.image.draw.RemoteImageSource
import com.now.nowbot.image.draw.RenderAssetRegistry
import com.now.nowbot.image.draw.RenderReport
import com.now.nowbot.image.draw.randomBanner
import com.now.nowbot.image.resource.RenderResourceLease
import com.now.nowbot.image.svg.Svg
import com.now.nowbot.image.util.PanelColor
import com.now.nowbot.model.osu.LazerScore
import com.now.nowbot.model.osu.OsuUser
import com.now.nowbot.service.messageServiceImpl.InfoService

internal data class PanelD3Param(
    val user: OsuUser,
    val bests: List<LazerScore> = emptyList(),
    val historyUser: OsuUser? = null,
    val percentiles: Map<String, Double> = emptyMap(),
    val bonusPp: Double = 0.0,
    val historyDay: Long? = null,
    val bestArray: InfoService.Companion.BestsArray? = null,
    val playcountsArray: InfoService.Companion.PlaycountsArray? = null,
    val rankingArray: InfoService.Companion.RankingArray? = null,
    val highestRanking: InfoService.Companion.HighestRanking? = null,
    val profileBanner: String? = null,
    val profileCard: String? = null,
)

data class D3RenderResult(val svg: String, val report: RenderReport)

internal object PanelD3 {
    private const val MARK_BANNER = "<g style=\"clip-path: url(#clippath-PD2-BR);\">"
    private const val MARK_BACKGROUND = "<g filter=\"url(#blur-PD2-BG)\" style=\"clip-path: url(#clippath-PD2-BG);\">"
    private const val MARK_INDEX = "<g id=\"Index\">"
    private const val MARK_COMPONENT = "<g id=\"Component\">"
    private const val MARK_CARD_A1 = "<g id=\"Card_A1\">"

    fun toSvg(param: PanelD3Param, lease: RenderResourceLease, remote: RemoteImageSource? = null, bannerIndex: Int? = null): String =
        render(param, lease, remote, bannerIndex).svg

    fun render(param: PanelD3Param, lease: RenderResourceLease, remote: RemoteImageSource? = null, bannerIndex: Int? = null): D3RenderResult {
        val report = RenderReport()
        val assets = ImageAssets(RenderAssetRegistry { bytes -> lease.registerImage(bytes).url }, remote, report = report)
        return D3RenderResult(render(param, assets, report, bannerIndex), report)
    }

    fun render(param: PanelD3Param, assets: ImageAssets, report: RenderReport = RenderReport(), bannerIndex: Int? = null): String {
        val user = param.user
        val hue = user.profileHue
        var svg = template(hue)
        val cardA1 = CardA1.render(user, param.historyUser, assets, param.profileCard, bannerIndex)
        val bests = PanelD2.bestCards(param.bests, assets)
        val bestPp = maxOf((user.pp - param.bonusPp), 0.0)
        val stats = user.statistics
        val rankCounts = listOf(stats?.countSSH ?: 0, stats?.countSS ?: 0, stats?.countSH ?: 0, stats?.countS ?: 0, stats?.countA ?: 0)
        val stringComponents = listOf(
            Svg.group(40.0, 330.0, D3Components.rankChart(param.rankingArray, hue, assets)),
            Svg.group(40.0, 500.0, D3Components.level(user.levelCurrent.toInt(), user.levelProgress.toInt(), hue, assets)),
            Svg.group(40.0, 620.0, D3Components.bests(bests, bestPp, param.bonusPp, hue, assets)),
            Svg.group(40.0, 935.0, D3Components.rankCounts(rankCounts, param.percentiles["rank_count_score"] ?: 0.0, hue, assets)),
            Svg.group(1450.0, 330.0, D3Components.bestMatrix(param.bestArray, hue)),
            Svg.group(1675.0, 330.0, D3Components.pcMatrix(param.playcountsArray, hue)),
            Svg.group(550.0, 500.0, D3Components.profileCard(user, param.historyUser, param.highestRanking, param.percentiles, hue, assets)),
        )
        svg = Svg.setText(svg, Svg.group(40.0, 40.0, cardA1), MARK_CARD_A1)
        svg = Svg.setTexts(svg, stringComponents, MARK_COMPONENT)
        svg = Svg.setText(svg, PanelD.profileTitle("Information v5 (!ymi)", "I", param.historyDay), MARK_INDEX)
        val banner = assets.withFallback { assets.resolveRef(param.profileBanner) ?: assets.randomBanner("default", bannerIndex) }
        svg = Svg.setText(svg, banner?.let { Svg.image(0.0, 0.0, 1920.0, 320.0, it, 0.7) }, MARK_BANNER)
        svg = Svg.setText(svg, com.now.nowbot.image.component.profile.MascotAssets.rankBackground(user, assets)?.let { Svg.image(0.0, 280.0, 1920.0, 1080.0, it, 0.4) }, MARK_BACKGROUND)
        return svg
    }

    private fun template(hue: Int): String = """
        <svg xmlns="http://www.w3.org/2000/svg" width="1920" height="1080" xmlns:xlink="http://www.w3.org/1999/xlink" viewBox="0 0 1920 1080">
            <defs>
                <clipPath id="clippath-PD2-BR"><rect width="1920" height="320" rx="20" ry="20" style="fill: none;"/></clipPath>
                <clipPath id="clippath-PD2-BG"><rect y="290" width="1920" height="790" rx="30" ry="30" style="fill: none;"/></clipPath>
                <filter id="blur-PD2-BG" height="110%" width="110%" x="-5%" y="-5%" filterUnits="userSpaceOnUse"><feGaussianBlur in="userSpaceOnUse" stdDeviation="15" result="blur"/></filter>
            </defs>
            <g id="BannerBase"><rect width="1920" height="320" rx="20" ry="20" style="fill: ${PanelColor.base(hue)}"/></g>
            <g id="Banner"><g style="clip-path: url(#clippath-PD2-BR);"></g></g>
            <g id="Background"><rect y="290" width="1920" height="790" rx="30" ry="30" style="fill: ${PanelColor.bottom(hue)};"/><g filter="url(#blur-PD2-BG)" style="clip-path: url(#clippath-PD2-BG);"></g></g>
            <g id="Component"></g>
            <g id="Card_A1"></g>
            <g id="IndexBase"><rect x="510" y="40" width="195" height="60" rx="15" ry="15" style="fill: ${PanelColor.middle(hue)};"/></g>
            <g id="Index"></g>
        </svg>
    """.trimIndent()

}
