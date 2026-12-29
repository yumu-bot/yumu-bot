package com.now.nowbot.image.panel

import com.microsoft.playwright.options.ScreenshotType
import com.now.nowbot.browser.HtmlRenderer
import com.now.nowbot.browser.ScreenshotOptions
import com.now.nowbot.image.draw.ImageAssets
import com.now.nowbot.image.draw.PanelDraw
import com.now.nowbot.image.draw.RemoteImageSource
import com.now.nowbot.image.draw.RenderAssetRegistry
import com.now.nowbot.image.draw.avatar
import com.now.nowbot.image.font.FontFace
import com.now.nowbot.image.font.Fonts
import com.now.nowbot.image.render.RenderOutputPolicy
import com.now.nowbot.image.render.SvgDocument
import com.now.nowbot.image.resource.RenderResourceLease
import com.now.nowbot.image.svg.Svg
import com.now.nowbot.image.util.GameModes
import com.now.nowbot.image.util.Numbers
import com.now.nowbot.image.util.Texts
import com.now.nowbot.model.osu.OsuUser
import java.util.Locale
import kotlin.math.roundToInt

object PanelEpsilon2 {
    private const val WIDTH = 332
    private const val HEIGHT = 87

    fun toSvg(
        user: OsuUser,
        lease: RenderResourceLease,
        remote: RemoteImageSource? = null,
    ): String = toSvg(user, assets(lease, remote))

    fun toSvg(user: OsuUser, assets: ImageAssets): String {
        val base = PanelDraw.linearGradientRect(
            0.0, 0.0, 332.0, 87.0, 0.0, listOf("#3A3F57", "#0C0E1A"), positionY = listOf(0, 100),
        )
        val avatar = user.avatarUrl.takeIf { it.isNotEmpty() }?.let { assets.avatar(it) }
        val background = assets.withFallback {
            assets.resolveRef(user.coverUrl) ?: if (user.coverUrl.startsWith("http")) assets.localBanner() else null
        }
        val nameText = user.username
        val isAscii = Texts.isAscii(nameText)
        val nameFont = if (isAscii) Fonts.tahomaRegular else Fonts.puHuiTi
        val nameSize = if (isAscii) 20.0 else 18.0
        val nameCut = nameFont.cutStringTail(nameText, nameSize, 235.0, true)
        val name = shadowPath(nameFont, nameCut, 90.0, 22.0, nameSize)
        val ppText = if (user.pp > 0) {
            "pp: " + String.format(Locale.US, "%,d", user.pp.roundToInt()) + " "
        } else {
            ""
        }
        val ppScoreText = ppText + "Score:" + Numbers.round(user.statistics?.totalScore ?: 0L, 1, -1).lowercase(Locale.ROOT)
        val ppScore = shadowPath(Fonts.tahomaRegular, ppScoreText, 89.0, 40.0, 14.0)
        val accText = "Accuracy:" + Numbers.round(user.accuracy, 2) + "%"
        val acc = shadowPath(Fonts.tahomaRegular, accText, 88.0, 56.0, 14.0)
        val lvText = "Lv" + user.levelCurrent
        val lv = shadowPath(Fonts.tahomaRegular, lvText, 89.0, 72.0, 14.0)
        val lvProgress = 195.0 * (user.levelProgress.toDouble() / 100.0)
        val rankColor = if ((user.statistics?.globalRank ?: 1001L) <= 1000) "#ffff00" else "#fff"
        val rank = Fonts.tahomaRegular.textPath(
            "#" + user.globalRank,
            324.0,
            66.0,
            48.0,
            "right baseline",
            rankColor,
            0.3,
        )
        val mode = modeFile(user)?.let(assets::local)?.let {
            Svg.image(291.0, 9.0, 33.0, 33.0, it, 0.3)
        }

        val svg = buildString {
            append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>")
            append("<svg xmlns=\"http://www.w3.org/2000/svg\" width=\"$WIDTH\" height=\"$HEIGHT\" ")
            append("xmlns:xlink=\"http://www.w3.org/1999/xlink\" viewBox=\"0 0 $WIDTH $HEIGHT\">")
            append("<defs>")
            append("<clipPath id=\"clippath-avatar\"><rect x=\"5\" y=\"6\" width=\"75\" height=\"75\" style=\"fill: none;\"/></clipPath>")
            append("<clipPath id=\"clippath-progress\">")
            append(PanelDraw.rect(127.0, 70.0, lvProgress, 7.0, 0.0, "#B0F1BB"))
            append("</clipPath>")
            append("</defs>")
            append("<g id=\"Base\">")
            append("<rect x=\"5\" y=\"6\" width=\"75\" height=\"75\" fill=\"#B0F1BB\"/>")
            append(base)
            append("</g>")
            append("<g id=\"Background\">")
            if (background != null) append(Svg.image(0.0, 0.0, 332.0, 87.0, background, 0.5))
            append("</g>")
            append("<g id=\"Progress\" style=\"clip-path: url(#clippath-progress);\">")
            append("<rect x=\"127\" y=\"70\" width=\"195\" height=\"7\" rx=\"3.5\" ry=\"3.5\" style=\"fill: #B0F1BB;\"/>")
            append("</g>")
            append("<g id=\"Avatar\" style=\"clip-path: url(#clippath-avatar);\">")
            if (avatar != null) append(Svg.image(5.0, 6.0, 75.0, 75.0, avatar))
            append("</g>")
            append("<g id=\"Text\"></g>")
            append("<g id=\"Overlay\">")
            append("<rect x=\"126.5\" y=\"69.5\" width=\"196\" height=\"8\" rx=\"4.5\" ry=\"3.5\" fill=\"none\" stroke=\"#fff\" stroke-width=\"1\"/>")
            append("<rect x=\"4.5\" y=\"5.5\" width=\"76\" height=\"76\" rx=\"1\" ry=\"0\" fill=\"none\" stroke=\"#B0F1BB\" stroke-width=\"1\"/>")
            append("</g>")
            append("</svg>")
        }
        return Svg.setTexts(svg, listOf(name, ppScore, acc, lv, mode, rank), "<g id=\"Text\">")
    }

    fun renderImage(
        user: OsuUser,
        lease: RenderResourceLease,
        remote: RemoteImageSource?,
        htmlRenderer: HtmlRenderer,
        policy: RenderOutputPolicy,
    ): ByteArray {
        val outputFormat = policy.defaultFormat
        val svg = toSvg(user, lease, remote)
        return htmlRenderer.render(
            SvgDocument.toHtml(svg, whiteBackground = outputFormat == ScreenshotType.JPEG),
            ScreenshotOptions(
                width = WIDTH,
                height = HEIGHT,
                format = outputFormat,
                jpegQuality = policy.qualityFor(outputFormat),
                allowedResourceUrls = lease.resourceUrls(),
                resourceLease = lease,
                timeoutMillis = policy.svgScreenshotTimeoutMillis,
                optionalSvgImages = true,
            ),
        )
    }

    private fun shadowPath(
        font: FontFace,
        text: String,
        x: Double,
        y: Double,
        size: Double,
    ): String =
        font.textPath(text, x + 1.0, y + 1.0, size, "left baseline", "#000") +
            font.textPath(text, x, y, size, "left baseline", "#fff")

    private fun modeFile(user: OsuUser): String? =
        when (GameModes.getGameMode(user.mode.shortName, 1)) {
            "o" -> "mode-osu-small.png"
            "t" -> "mode-taiko-small.png"
            "c" -> "mode-fruits-small.png"
            "m" -> "mode-mania-small.png"
            else -> null
        }

    private fun assets(lease: RenderResourceLease, remote: RemoteImageSource?): ImageAssets =
        ImageAssets(RenderAssetRegistry { bytes -> lease.registerImage(bytes).url }, remote, report = lease.report)
}
