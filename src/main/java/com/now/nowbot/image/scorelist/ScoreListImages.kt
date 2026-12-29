package com.now.nowbot.image.scorelist

import com.now.nowbot.image.card.CardA1
import com.now.nowbot.image.draw.ImageAssets
import com.now.nowbot.image.draw.VERSION_QUERY
import com.now.nowbot.image.draw.avatar
import com.now.nowbot.image.draw.avatarRef
import com.now.nowbot.image.draw.mapBackground
import com.now.nowbot.image.draw.mapBackgroundRequest
import com.now.nowbot.image.draw.randomBanner
import com.now.nowbot.image.util.Rankings
import com.now.nowbot.model.osu.Beatmap
import com.now.nowbot.model.osu.Beatmapset
import com.now.nowbot.model.osu.LazerScore
import com.now.nowbot.model.osu.MicroUser
import com.now.nowbot.model.osu.OsuUser

internal object ScoreListImages {
    fun userCard(user: OsuUser?, history: OsuUser?, assets: ImageAssets, bannerIndex: Int? = null): String {
        return CardA1.render(user, history, assets, userBackground(user, assets, bannerIndex), bannerIndex)
    }

    fun userBackground(user: OsuUser?, assets: ImageAssets, bannerIndex: Int? = null): String? {
        // user2Task 的结果优先于 profile.card, 空 cover_url 也不会改取 cover.url.
        if (user == null || user.userID == 0L) return null
        return assets.withFallback { assets.resolveRef(user.coverUrl) ?: assets.localBanner(bannerIndex) }
    }

    fun prefetchCovers(sets: List<Beatmapset>, assets: ImageAssets, compact: Boolean = false) {
        val types = if (compact) listOf("list@2x") else listOf("list@2x", "cover")
        assets.prefetch(buildMap {
            for (type in types) {
                for (set in sets) {
                    val (url, cache) = mapBackgroundRequest(set, type)
                    putIfAbsent(url, cache)
                }
            }
        })
    }

    fun prefetchAvatars(users: List<MicroUser>, assets: ImageAssets) {
        assets.prefetch(buildMap {
            for (user in users) {
                avatarRef(user.avatarUrl, user.userID)?.let { put(it, VERSION_QUERY.containsMatchIn(it)) }
            }
        })
    }

    fun avatar(user: MicroUser?, assets: ImageAssets): String? {
        return assets.avatar(user?.avatarUrl, user?.userID)
    }

    fun avatar(user: OsuUser?, assets: ImageAssets): String? {
        return assets.avatar(user?.avatarUrl, user?.userID)
    }

    fun mapBackground(beatmap: Beatmap, type: String, assets: ImageAssets): String? {
        return assets.mapBackground(beatmap, type)
    }

    fun mapBackground(beatmapset: Beatmapset?, type: String, assets: ImageAssets): String? {
        return assets.mapBackground(beatmapset, type)
    }

    fun scoreBackground(score: LazerScore, type: String, assets: ImageAssets): String? {
        return assets.mapBackground(score, type)
    }

    fun banner(custom: String?, assets: ImageAssets, bannerIndex: Int? = null): String? {
        if (!custom.isNullOrBlank()) return assets.resolveRef(custom)
        return randomBanner(assets, bannerIndex)
    }

    fun randomBanner(assets: ImageAssets, bannerIndex: Int? = null): String? {
        return assets.randomBanner("default", bannerIndex)
    }

    fun scoreType(score: LazerScore, assets: ImageAssets): String? {
        return assets.local(if (score.isLazer) "object-type-lazer.png" else "object-type-stable.png")
    }

    fun rankImage(rank: String?, assets: ImageAssets): String? {
        return assets.local("object-score-${Rankings.rankSS2X(rank ?: "F")}-small2.png")
    }
}
