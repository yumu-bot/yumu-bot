package com.now.nowbot.image.markdown

import com.microsoft.playwright.options.ScreenshotType
import com.now.nowbot.browser.HtmlRenderer
import com.now.nowbot.browser.ScreenshotOptions
import com.now.nowbot.browser.ViewportFit
import com.now.nowbot.image.draw.ImageAssets
import com.now.nowbot.image.draw.RemoteImageSource
import com.now.nowbot.image.draw.RenderAssetRegistry
import com.now.nowbot.image.resource.RenderResourceService
import org.springframework.stereotype.Service
import java.nio.file.Files
import java.nio.file.Path

data class MarkdownRenderResult(
    val png: ByteArray,
    val width: Int,
    val height: Int,
)

@Service
class MarkdownRenderer(
    private val htmlRenderer: HtmlRenderer,
    private val resourceService: RenderResourceService,
    private val remoteImages: RemoteImageSource,
) {
    fun render(
        markdown: String,
        width: Int = 1840,
        height: Int = 600,
        assetRoot: Path? = null,
    ): MarkdownRenderResult {
        val root = controlledRoot(assetRoot)
        val renderWidth = dimension(width, 1080)
        val renderHeight = dimension(height, 3840)
        resourceService.lease().use { lease ->
            val report = lease.report
            val registry = RenderAssetRegistry { bytes -> lease.registerImage(bytes).url }
            val assets = ImageAssets(
                registry,
                remoteImages,
                rootPath = root,
                report = report,
            )
            val fallbackAssets = ImageAssets(
                registry,
                null,
                rootPath = ImageAssets.defaultRoot(),
                report = report,
            )
            val resolver = MarkdownAssetResolver(
                remote = { assets.remote(it) },
                local = { assets.local(it) },
                fallbackImage = {
                    assets.local("card-default.webp") ?: fallbackAssets.local("card-default.webp")
                },
            )
            val rewritten = MarkdownImageRewriter.rewrite(markdown) { source ->
                assets.withFallback { resolver.resolve(source) }
            }
            val html = MarkdownHtml.build(rewritten) { name ->
                lease.register(MarkdownAssets.font(name), "font/ttf").url
            }
            val png = htmlRenderer.render(
                html,
                ScreenshotOptions(
                    width = renderWidth,
                    height = renderHeight,
                    viewportFit = ViewportFit.BODY,
                    format = ScreenshotType.PNG,
                    allowedResourceUrls = lease.resourceUrls(),
                    resourceLease = lease,
                ),
            )
            val size = MarkdownPng.size(png)
            require(size.width in 1..MAX_DIMENSION && size.height in 1..MAX_DIMENSION) {
                "Markdown 截图尺寸超出限制: ${size.width}x${size.height}"
            }
            return MarkdownRenderResult(png, size.width, size.height)
        }
    }

    private fun controlledRoot(root: Path?): Path? {
        if (root == null) return null
        val controlled = ImageAssets.defaultRoot()
            ?: throw IllegalStateException("受控素材根未配置")
        val realControlled = runCatching { controlled.toRealPath() }.getOrElse {
            throw IllegalStateException("受控素材根不可用")
        }
        val realRoot = runCatching { root.toRealPath() }.getOrElse {
            throw IllegalArgumentException("assetRoot 不可用")
        }
        require(realRoot.startsWith(realControlled)) {
            "assetRoot 必须位于受控素材根内"
        }
        require(Files.isDirectory(realRoot)) { "assetRoot 不是目录" }
        return realRoot
    }

    private fun dimension(value: Int, fallback: Int): Int =
        if (value < 1) fallback else value.coerceAtMost(MAX_DIMENSION)

    private companion object {
        private const val MAX_DIMENSION = 16384
    }
}
