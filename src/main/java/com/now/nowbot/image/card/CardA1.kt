package com.now.nowbot.image.card

import com.now.nowbot.image.draw.ImageAssets
import com.now.nowbot.image.draw.Templates
import com.now.nowbot.image.draw.avatar
import com.now.nowbot.image.draw.avatarRef
import com.now.nowbot.image.font.Fonts
import com.now.nowbot.image.svg.Svg
import com.now.nowbot.image.util.Colors
import com.now.nowbot.image.util.Numbers
import com.now.nowbot.image.util.Texts
import com.now.nowbot.image.util.TimeFormat
import com.now.nowbot.model.osu.OsuUser
import com.now.nowbot.model.osu.RecordUser
import com.now.nowbot.model.osu.Statistics

data class CardA1Data(
    val background: String? = null,
    val avatar: String? = null,
    val subIcon1: String? = null,
    val subIcon2: String? = null,
    val subBanner: String? = null,
    val country: String? = null,
    val teamUrl: String? = null,
    val top1: String = "",
    val top2: String = "",
    val left1: String = "",
    val left2: String = "",
    val right0: String = "",
    val right1: String = "",
    val right2: String = "",
    val right3b: String = "",
    val right3m: String = "",
    val left1Colors: List<String>? = null,
    val left1Stroke: String = "",
    val left1StrokeWidth: Double = 0.0,
    val mirrored: Boolean = false,
)

object CardA1 {
    private const val MARK_DEFS = "<defs>"
    private const val MARK_TEXT = "<g id=\"Text\">"
    private const val MARK_BANNER = "<g id=\"Banner\" style=\"clip-path: url(#clippath-CA1-6);\">"
    private const val MARK_BACKGROUND = "<g style=\"clip-path: url(#clippath-CA1-1);\">"
    private const val MARK_AVATAR = "<g style=\"clip-path: url(#clippath-CA1-2);\">"
    private const val MARK_COUNTRY = "<g style=\"clip-path: url(#clippath-CA1-3);\">"
    private const val MARK_ICON1 = "<g style=\"clip-path: url(#clippath-CA1-4);\">"
    private const val MARK_ICON2 = "<g style=\"clip-path: url(#clippath-CA1-5);\">"
    private const val MARK_TEAM = "<g style=\"clip-path: url(#clippath-CA1-7);\">"
    private val CLIP_X = Regex("""(<clipPath id="clippath-CA1-([2-7])">\s*<rect[^>]*?\bx=")[^"]+""")
    private val SVG_ID = Regex("""(?:\bid="|url\(#|\bhref="#)[\w.-]+""")

    fun render(data: CardA1Data, assets: ImageAssets, mirrored: Boolean = false): String {
        var svg = Templates.read("Card_A1.svg")
        val mirror = mirrored || data.mirrored
        val nameX = if (mirror) 300.0 else 130.0
        val leftX = if (mirror) 410.0 else 20.0
        val rightX = if (mirror) 20.0 else 410.0
        val leftAnchor = if (mirror) "right baseline" else "left baseline"
        val rightAnchor = if (mirror) "left baseline" else "right baseline"
        val nameMaxWidth = 280.0

        val top1 = data.top1
        val top1Ascii = Texts.isAscii(top1)
        val topFont = if (top1Ascii) Fonts.torus else Fonts.puHuiTi
        var topSize = if (top1.length > 8 && Fonts.torus.width(top1, 42.0) > nameMaxWidth) 36.0 else 42.0
        if (!top1Ascii) topSize -= 4.0

        val top2Font = if (Texts.isAscii(data.top2)) Fonts.torus else Fonts.puHuiTi
        val left1Ascii = Texts.isAscii(data.left1)
        val left2Ascii = Texts.isAscii(data.left2)
        val left1Size = if (left1Ascii) 24.0 else 22.0
        val left2Size = if (left2Ascii) 24.0 else 22.0
        val left1Font = if (left1Ascii) Fonts.torus else Fonts.puHuiTi
        val left2Font = if (left2Ascii) Fonts.torus else Fonts.puHuiTi
        val right0Ascii = Texts.isAscii(data.right0)
        val right0Font = if (right0Ascii) Fonts.torus else Fonts.puHuiTi
        val right0Size = if (right0Ascii) 24.0 else 22.0

        val rightWidth = Fonts.torus.width(data.right3b, 60.0) + Fonts.torus.width(data.right3m, 48.0)
        val rightMaxWidth = 390.0
        val leftMaxWidth = rightMaxWidth - 10.0 - rightWidth
        val colors = data.left1Colors?.takeIf { it.size > 1 } ?: listOf("#fff", "#fff")
        val gradientId = "grad_CA1_" + Texts.random(6)
        val gradient = """
            <linearGradient id="$gradientId" x1="60%" y1="90%" x2="40%" y2="10%">
                <stop offset="0%" stop-color="${colors[0]}" />
                <stop offset="100%" stop-color="${colors[1]}" />
            </linearGradient>
        """.trimIndent()

        val left1Path = left1Font.cutStringTail(data.left1, left1Size, leftMaxWidth)
        val paths = listOf(
            topFont.textPath(topFont.cutStringTail(top1, topSize, nameMaxWidth), nameX, 53.672, topSize, leftAnchor, "#fff"),
            top2Font.textPath(Fonts.torus.cutStringTail(data.top2, 24.0, nameMaxWidth), nameX, 85.836, 24.0, leftAnchor, "#fff"),
            left1Font.textPath(left1Path, leftX, 165.836, left1Size, leftAnchor, "url(#$gradientId)"),
            // 原 card_A1 位置参数错位：stroke 收到 2、stroke-width 为 0，保留实际可见输出
            left1Font.textPath(
                left1Path, leftX, 165.836, left1Size, leftAnchor,
                data.left1Stroke, 1.0, data.left1Stroke.isNotEmpty(),
                Svg.number(data.left1StrokeWidth), 0.0,
            ),
            left2Font.textPath(left2Font.cutStringTail(data.left2, left2Size, leftMaxWidth), leftX, 191.836, left2Size, leftAnchor, "#fff"),
            if (data.right0.isNotBlank()) {
                right0Font.textPath(right0Font.cutStringTail(data.right0, right0Size, rightMaxWidth), rightX, 83.836, right0Size, rightAnchor, "#fff")
            } else {
                ""
            },
            Fonts.torus.textPath(Fonts.torus.cutStringTail(data.right1, 24.0, rightMaxWidth), rightX, 112.836, 24.0, rightAnchor, "#fff"),
            Fonts.torus.textPath(Fonts.torus.cutStringTail(data.right2, 24.0, rightMaxWidth), rightX, 141.836, 24.0, rightAnchor, "#fff"),
            Fonts.torus.get2SizeTextPath(data.right3b, data.right3m, 60.0, 48.0, rightX, 191.59, rightAnchor, "#fff"),
        )

        val background = assets.withFallback { assets.resolveRef(data.background) ?: assets.local("card-default.webp") }
        val avatar = assets.avatar(data.avatar)
        val team = assets.resolveRef(data.teamUrl)
        val icon1 = assets.resolveRef(data.subIcon1)
        val icon2 = assets.resolveRef(data.subIcon2)
        val banner = assets.resolveRef(data.subBanner)
        val iconOffset = if (data.teamUrl != null) 90.0 else 0.0
        val avatarX = if (mirror) 310.0 else 20.0
        val flagX = if (mirror) avatarX - 15.0 - 36.0 * (44.0 / 30.0) else 135.0
        val icon1X = if (mirror) 190.0 else 200.0 + iconOffset
        val icon2X = if (mirror) 140.0 else 250.0 + iconOffset
        val teamX = if (mirror) (if (data.subIcon2.isNullOrEmpty()) icon1X else icon2X) - 90.0 else 200.0
        val bannerX = if (mirror) 40.0 else 70.0

        if (mirror) {
            val positions = doubleArrayOf(avatarX, flagX, icon1X, icon2X, bannerX, teamX)
            svg = CLIP_X.replace(svg) { match ->
                match.groupValues[1] + Svg.number(positions[match.groupValues[2].toInt() - 2])
            }.replace("id=\"AvatarBackground\" x=\"20\"", "id=\"AvatarBackground\" x=\"${Svg.number(avatarX)}\"")
        }

        svg = Svg.setText(svg, gradient, MARK_DEFS)
        svg = Svg.setText(svg, assets.countryFlag(data.country, flagX, 64.0, 44.0), MARK_COUNTRY)
        svg = Svg.setTexts(svg, paths, MARK_TEXT)
        svg = Svg.setText(svg, background?.let { Svg.image(0.0, 0.0, 430.0, 210.0, it, 0.6) }, MARK_BACKGROUND)
        svg = Svg.setText(svg, avatar?.let { Svg.image(avatarX, 20.0, 100.0, 100.0, it) }, MARK_AVATAR)
        svg = Svg.setText(svg, team?.let { Svg.image(teamX, 72.0, 76.0, 38.0, it, 1.0, "xMidYMid meet") }, MARK_TEAM)
        svg = Svg.setText(svg, icon1?.let { Svg.image(icon1X, 70.0, 40.0, 40.0, it) }, MARK_ICON1)
        svg = Svg.setText(svg, icon2?.let { Svg.image(icon2X, 70.0, 40.0, 40.0, it) }, MARK_ICON2)
        svg = Svg.setText(svg, banner?.let { Svg.image(bannerX, 68.0, 320.0, 52.0, it) }, MARK_BANNER)
        if (!mirror) return svg
        val suffix = Texts.random(6)
        return SVG_ID.replace(svg) { "${it.value}_$suffix" }
    }

    fun render(
        user: OsuUser?,
        history: OsuUser?,
        assets: ImageAssets,
        profileCard: String? = null,
        bannerIndex: Int? = null,
        mirrored: Boolean = false,
    ): String {
        return render(factory(user, history, assets, profileCard, bannerIndex), assets, mirrored)
    }

    fun factory(
        user: OsuUser?,
        history: OsuUser?,
        assets: ImageAssets,
        profileCard: String? = null,
        bannerIndex: Int? = null,
    ): CardA1Data {
        if (user == null || (user.userID == 0L && user.username.isBlank())) {
            return CardA1Data(
                background = assets.local("card-default.webp"),
                avatar = assets.local("sticker_qiqi_secretly_observing.png"),
                country = "CN",
                top1 = "YumuBot",
                left1 = "#0",
                left2 = "CN#0",
                right3b = "Bot",
            )
        }

        return statisticsCard(user.statistics, user, history).copy(
            background = background(user, assets, profileCard, bannerIndex),
            avatar = assets.avatar(user.avatarUrl, user.userID),
            subIcon1 = if (user.isSupporter) "object-card-supporter.png" else null,
            teamUrl = user.team?.flag,
            top1 = user.username,
        )
    }

    internal fun background(user: OsuUser, assets: ImageAssets, profileCard: String?, bannerIndex: Int? = null): String? {
        val bg = profileCard ?: assets.profile(user)?.card ?: user.coverUrl
        return assets.withFallback { assets.resolveRef(bg) ?: assets.localBanner(bannerIndex) }
    }

    internal fun rankText(globalRank: Long, highest: OsuUser.HighestRank?): String {
        if (globalRank > 0) return globalRank.toString()
        if (highest == null || highest.rank <= 0) return "0"
        val difference = highest.updatedAt?.let { TimeFormat.difference(it) } ?: "now"
        return "${highest.rank}^ ($difference)"
    }

    fun fromRecord(user: RecordUser): CardA1Data {
        val qq = user.qq.takeIf { it > 0 }
        return statisticsCard(user.statistics).copy(
            background = qq?.let { "https://q1.qlogo.cn/g?b=qq&nk=$it&s=640" },
            avatar = avatarRef(null, user.userID),
            top1 = user.username,
            right1 = qq?.let { "QQ: $it" }.orEmpty(),
        )
    }

    private fun statisticsCard(stats: Statistics?, user: OsuUser? = null, history: OsuUser? = null): CardA1Data {
        val country = user?.country?.code.orEmpty().ifBlank { "CN" }
        val globalRank = stats?.globalRank ?: 0L
        val left1 = "#${rankText(globalRank, user?.highestRank)}"
        val countryRank = stats?.countryRank ?: 0L
        val isBot = user?.isBot == true
        val pp = user?.pp ?: stats?.pp ?: 0.0
        val estimate = user?.ppEstimate ?: 0.0
        val level = (stats?.levelCurrent ?: 0).toInt()
        val progress = (stats?.levelProgress ?: 0).toInt()
        val isNotPlayed = stats != null && level <= 1 && progress == 0
        val accuracy = Numbers.floor(stats?.accuracy, 2).ifBlank { "0" }
        val right2 = if (isBot) {
            ""
        } else if (isNotPlayed) {
            "$accuracy%"
        } else {
            "$accuracy% Lv.$level($progress%)"
        }

        val (right3b, right3m) = when {
            isBot -> "" to "BOT"
            pp > 0 -> Numbers.jsRound(pp).toLong().toString() to "PP"
            isNotPlayed -> "" to "NOT_PLAYED"
            estimate > 0 -> Numbers.jsRound(estimate).toLong().toString() to "?"
            else -> "" to "AFK"
        }

        val ppDifference = history?.statistics?.pp?.let { Numbers.jsRound((pp - it) * 100) / 100.0 } ?: 0.0
        var right1 = when {
            ppDifference > 0 -> "+${Svg.number(ppDifference)}PP"
            ppDifference < 0 -> "${Svg.number(ppDifference)}PP"
            else -> user?.team?.let { "[${it.shortName}]" }.orEmpty()
        }

        val previous = history?.globalRank ?: 0L
        var right0 = if (globalRank > 0 && previous > globalRank) "+#${previous - globalRank}" else ""
        if (right0.isNotBlank() && right1.isBlank()) {
            right1 = right0
            right0 = ""
        }

        return CardA1Data(
            country = country,
            left1 = left1,
            left2 = country + if (countryRank > 0) "#$countryRank" else "",
            right0 = right0,
            right1 = right1,
            right2 = right2,
            right3b = right3b,
            right3m = right3m,
            left1Colors = Colors.getGlobalRankPercentColor(globalRank, stats?.globalRankPercent ?: 0.0),
            left1Stroke = "#fff",
            left1StrokeWidth = 2.0,
        )
    }
}
