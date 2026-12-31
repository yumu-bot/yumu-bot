package com.now.nowbot.image.panel

import com.microsoft.playwright.options.ScreenshotType
import com.now.nowbot.browser.HtmlRenderer
import com.now.nowbot.browser.ScreenshotOptions
import com.now.nowbot.image.color.ColorWasm
import com.now.nowbot.image.draw.ImageAssets
import com.now.nowbot.image.draw.RemoteImageSource
import com.now.nowbot.image.draw.RenderAssetRegistry
import com.now.nowbot.image.draw.Templates
import com.now.nowbot.image.draw.avatar
import com.now.nowbot.image.render.RenderOutputPolicy
import com.now.nowbot.image.render.SvgDocument
import com.now.nowbot.image.resource.RenderResourceLease
import com.now.nowbot.image.svg.Svg
import com.now.nowbot.model.osu.OsuUser

object PanelZeta {
    private const val WIDTH = 848
    private const val HEIGHT = 524
    private const val FONT_FAMILY = "JetBrainsMono NF"
    private const val FONT_RESOURCE = "/static/font/draw/JetBrainsMonoNerdFont-ExtraBold.ttf"

    fun toSvg(
        user: OsuUser,
        lease: RenderResourceLease,
        remote: RemoteImageSource? = null,
    ): String = withImages(user, lease, remote) { avatar, banner, bytes ->
        toSvg(user.username, avatar, banner, ColorWasm.topHex(bytes))
    }

    private fun <T> withImages(
        user: OsuUser,
        lease: RenderResourceLease,
        remote: RemoteImageSource?,
        block: (String, String, ByteArray) -> T,
    ): T {
        val assets = assets(lease, remote)
        val avatar = assets.avatar(user.avatarUrl)
            ?: throw IllegalStateException("缺少 Zeta 头像素材")
        val bannerData = bannerBytes(user, assets, remote)
        return block(avatar, lease.registerImage(bannerData).url, bannerData)
    }

    fun toSvg(
        name: String,
        avatarUrl: String,
        bannerUrl: String,
        color: String,
    ): String {
        var svg = Templates.read("User_Avatar_Card.svg")
        svg = svg.replace("\${obj.avatar}", Svg.escape(avatarUrl))
        svg = svg.replace("\${obj.banner}", Svg.escape(bannerUrl))
        svg = svg.replace("\${obj.color}", Svg.escape(color))
        svg = svg.replace("\${obj.name}", Svg.escape(name))
        return svg
    }

    fun render(
        user: OsuUser,
        lease: RenderResourceLease,
        remote: RemoteImageSource?,
        htmlRenderer: HtmlRenderer,
        policy: RenderOutputPolicy,
    ): ByteArray = withImages(user, lease, remote) { avatar, banner, bytes ->
        val outputFormat = policy.defaultFormat
        val font = lease.register(fontBytes(), "font/ttf").url
        val style = "<style>@font-face{font-family:'$FONT_FAMILY';src:url('${Svg.escape(font)}') format('truetype');" +
            "font-weight:800;font-style:normal;}</style>"
        ColorWasm.withBrowserColor(bytes) { color, script ->
            val svg = toSvg(user.username, avatar, banner, color)
            val worker = if (script.isEmpty()) "" else """<script data-banner="${Svg.escape(banner)}">$script</script>"""
            htmlRenderer.render(
                SvgDocument.toHtml(Svg.setText(svg, style, "<defs>") + worker, whiteBackground = outputFormat == ScreenshotType.JPEG),
                ScreenshotOptions(
                    width = WIDTH,
                    height = HEIGHT,
                    format = outputFormat,
                    jpegQuality = policy.qualityFor(outputFormat),
                    allowedResourceUrls = lease.resourceUrls(),
                    resourceLease = lease,
                    timeoutMillis = policy.svgScreenshotTimeoutMillis,
                ),
            )
        }
    }

    private fun assets(lease: RenderResourceLease, remote: RemoteImageSource?): ImageAssets =
        ImageAssets(RenderAssetRegistry { bytes -> lease.registerImage(bytes).url }, remote, report = lease.report)

    private fun bannerBytes(user: OsuUser, assets: ImageAssets, remote: RemoteImageSource?): ByteArray {
        val url = user.coverUrl.trim()
        if (url.isNotEmpty()) {
            assets.readLocal(url)?.let { return it }
            remote?.read(url)?.let { return it }
        }
        return assets.readLocal("beatmap-DLfailBG.webp")
            ?: throw IllegalStateException("缺少 Zeta 背景素材")
    }

    private fun fontBytes(): ByteArray =
        PanelZeta::class.java.getResourceAsStream(FONT_RESOURCE)?.use { it.readBytes() }
            ?: throw IllegalStateException("缺少字体资源: $FONT_RESOURCE")
}
