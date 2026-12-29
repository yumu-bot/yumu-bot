package com.now.nowbot.image.panel

import com.now.nowbot.image.card.CardA1
import com.now.nowbot.image.card.CardA1Data
import com.now.nowbot.image.draw.ImageAssets
import com.now.nowbot.image.draw.RemoteImageSource
import com.now.nowbot.image.draw.RenderReport
import com.now.nowbot.image.draw.Templates
import com.now.nowbot.image.draw.VERSION_QUERY
import com.now.nowbot.image.draw.randomBanner
import com.now.nowbot.image.resource.RenderResourceLease
import com.now.nowbot.image.svg.Svg
import com.now.nowbot.image.userlist.PanelA1Param
import com.now.nowbot.image.userlist.UserListCards
import com.now.nowbot.image.userlist.UserListRenderResult
import com.now.nowbot.image.userlist.renderUserList

object PanelA1 {
    private const val MARK_INDEX = "<g id=\"Index\">"
    private const val MARK_ME = "<g id=\"Me_Card_A1\">"
    private const val MARK_FRIEND = "<g id=\"Friend_Card_A1\">"
    private const val MARK_BANNER = "<g style=\"clip-path: url(#clippath-PA1-1);\">"

    fun toSvg(param: PanelA1Param, assets: ImageAssets): String {
        return userGrid(
            panelName = PanelBatchSupport.panelName("Friends (!ymf)", "F"),
            header = CardA1.render(param.me, null, assets, param.profile?.card, param.bannerIndex),
            cards = param.friends.map { UserListCards.micro(it, param.sortType, true, assets) },
            banner = assets.withFallback { assets.resolveRef(param.profile?.banner) ?: assets.randomBanner(index = param.bannerIndex) },
            assets = assets,
        )
    }

    internal fun userGrid(
        panelName: String,
        header: String,
        cards: List<CardA1Data>,
        banner: String?,
        assets: ImageAssets,
        page: Int? = null,
        maxPage: Int = 0,
    ): String {
        val panelHeight = PanelBatchSupport.panelHeight(cards.size, 210.0, 4, 290.0, 40.0, 40.0)
        val footer = page?.let { PanelBatchSupport.page(it, maxPage, panelHeight) }
        var svg = Templates.read("Panel_A1.svg")
        svg = Svg.setTexts(svg, listOf(panelName, footer), MARK_INDEX)
        svg = Svg.setText(svg, Svg.group(40.0, 40.0, header), MARK_ME)

        assets.prefetch(buildMap {
            for (card in cards) {
                card.avatar?.let { put(it, VERSION_QUERY.containsMatchIn(it)) }
                card.background?.let { put(it, !it.startsWith("https://q1.qlogo.cn/")) }
            }
        })
        val stringA1s = cards.mapIndexed { index, data ->
            val background = assets.withFallback { assets.resolveRef(data.background) ?: assets.localBanner() }
            val cardA1 = CardA1.render(data.copy(background = background), assets)
            Svg.group(40.0 + 470.0 * (index % 4), 330.0 + 250.0 * (index / 4), cardA1)
        }
        svg = Svg.setText(svg, stringA1s.joinToString("\n"), MARK_FRIEND)
        svg = PanelBatchSupport.applyHeights(svg, panelHeight, panelHeight - 290.0)
        svg = Svg.setText(svg, banner?.let { Svg.image(0.0, 0.0, 1920.0, 320.0, it, 0.7) }, MARK_BANNER)
        return svg
    }

    fun render(
        param: PanelA1Param,
        lease: RenderResourceLease,
        remote: RemoteImageSource? = null,
        report: RenderReport = RenderReport(),
    ): UserListRenderResult {
        return renderUserList(lease, remote, report) { assets -> toSvg(param, assets) }
    }
}
