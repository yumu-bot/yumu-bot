package com.now.nowbot.image.panel

import com.now.nowbot.image.card.CardA1
import com.now.nowbot.image.card.CardA2
import com.now.nowbot.image.card.CardA2Data
import com.now.nowbot.image.draw.ImageAssets
import com.now.nowbot.image.draw.randomBanner
import com.now.nowbot.image.userlist.PanelA17Param

object PanelA17 {
    fun toSvg(param: PanelA17Param, assets: ImageAssets): String {
        val groupCardA2 = CardA2Data(
            background = assets.randomBanner(),
            title1 = param.groupName,
            title2 = param.groupId,
            left1 = "user count: ${param.userCount}",
            left2 = "bind count: ${param.bindCount}",
            left3 = "unbind count: ${param.unbindCount}",
            right2 = "filter count",
            right3b = param.filterCount.toString(),
        )
        return PanelA1.userGrid(
            panelName = PanelBatchSupport.panelName("Group Filter (!ymgf)", "GF"),
            header = CardA2.render(groupCardA2, assets),
            cards = param.users.map(CardA1::fromRecord),
            banner = assets.withFallback { assets.resolveRef(param.banner) ?: assets.randomBanner() },
            assets = assets,
            page = param.page,
            maxPage = param.maxPage,
        )
    }
}
