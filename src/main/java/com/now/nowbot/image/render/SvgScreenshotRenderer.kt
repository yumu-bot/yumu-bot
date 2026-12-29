package com.now.nowbot.image.render

import com.microsoft.playwright.options.ScreenshotType
import com.now.nowbot.browser.HtmlRenderer
import com.now.nowbot.browser.ScreenshotOptions
import com.now.nowbot.image.resource.RenderResourceLease
import org.springframework.stereotype.Component

@Component
class SvgScreenshotRenderer(
    private val htmlRenderer: HtmlRenderer,
    private val policy: RenderOutputPolicy,
) {
    fun render(
        svg: String,
        format: ScreenshotType,
        allowedResourceUrls: Set<String>,
        transparent: Boolean = false,
        resourceLease: RenderResourceLease? = null,
    ): ByteArray {
        val size = SvgDocument.parseSize(svg)
        // Bun 仅将页面 CSS 设为透明, 不主动移除 Chromium 的默认底色.
        val omitBackground = transparent && format != ScreenshotType.JPEG
        val options = ScreenshotOptions(
            width = size.width,
            height = size.height,
            format = format,
            jpegQuality = policy.qualityFor(format),
            omitBackground = omitBackground,
            allowedResourceUrls = allowedResourceUrls,
            resourceLease = resourceLease,
            timeoutMillis = policy.svgScreenshotTimeoutMillis,
            optionalSvgImages = true,
        )
        val html = SvgDocument.toHtml(svg, whiteBackground = format == ScreenshotType.JPEG)
        return htmlRenderer.render(html, options)
    }
}
