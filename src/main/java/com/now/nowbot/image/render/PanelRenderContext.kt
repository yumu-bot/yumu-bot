package com.now.nowbot.image.render

import com.microsoft.playwright.options.ScreenshotType
import com.now.nowbot.config.LxnsConfig
import com.now.nowbot.entity.UserProfileLite
import com.now.nowbot.image.draw.ImageAssets
import com.now.nowbot.image.draw.RemoteImageSource
import com.now.nowbot.image.draw.RenderAssetRegistry
import com.now.nowbot.image.draw.RenderReport
import com.now.nowbot.image.resource.RenderResourceLease

class PanelRenderContext(
    private val renderer: SvgScreenshotRenderer,
    private val policy: RenderOutputPolicy,
    internal val lease: RenderResourceLease,
    internal val remoteImageSource: RemoteImageSource,
    val report: RenderReport = lease.report,
    profiles: Map<Any, UserProfileLite> = emptyMap(),
    lxnsAssetHost: String = LxnsConfig.DEFAULT_ASSET_HOST,
) : AutoCloseable {
    val assets: ImageAssets = ImageAssets(
        RenderAssetRegistry { bytes -> lease.registerImage(bytes).url },
        remoteImageSource,
        report = report,
        profiles = profiles,
        lxnsAssetHost = lxnsAssetHost,
    )

    private var closed = false

    fun renderSvg(
        format: ScreenshotType = policy.defaultFormat,
        transparent: Boolean = false,
        block: (ImageAssets) -> String,
    ): ByteArray = renderBytes {
        val svg = block(assets)
        renderer.render(svg, format, lease.resourceUrls(), transparent, resourceLease = lease)
    }

    fun <T> renderBytes(block: (PanelRenderContext) -> T): T {
        check(!closed) { "PanelRenderContext 已结束, 不能重复渲染" }
        return use(block)
    }

    override fun close() {
        if (closed) return
        closed = true
        lease.close()
    }
}
