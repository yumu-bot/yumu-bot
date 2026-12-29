package com.now.nowbot.image.panel

import com.now.nowbot.image.anim.ImageResampler
import com.now.nowbot.image.draw.ImageAssets
import com.now.nowbot.image.draw.RemoteImageSource
import com.now.nowbot.image.render.RenderBudget
import com.now.nowbot.image.resource.RenderResourceMediaTypes
import com.now.nowbot.model.YearSummaryBeatmap
import dev.matrixlab.webp4j.WebPCodec
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.io.IOException
import javax.imageio.ImageIO
import javax.imageio.stream.MemoryCacheImageInputStream
import kotlin.math.roundToInt

internal class YearImages(avatarUrl: String?, urls: Set<String>, remote: RemoteImageSource, assets: ImageAssets) {
    val covers = mutableMapOf<String, ByteArray>()
    val avatar = runBlocking(RenderBudget.context()) {
        val download = async(Dispatchers.IO) {
            avatarUrl?.let { remote.readUncached(it, 4L * 1024 * 1024, 4000) }
        }
        val fallback by lazy { resize(assets.readLocal("beatmap-DLfailBG.webp"), 132, 96) }
        val start = System.nanoTime()
        for (batch in urls.chunked(4)) {
            if (System.nanoTime() - start >= 4_000_000_000L) break
            val images = batch.associateWith { url -> async(Dispatchers.IO) { remote.read(url) } }
            for ((url, image) in images) {
                val bytes = image.await()
                val cover = if (bytes == null) fallback else resize(bytes, 132, 96)
                if (cover != null) covers[url] = cover
            }
        }
        resize(download.await(), 112, 112)
    }

    private fun resize(bytes: ByteArray?, width: Int, height: Int): ByteArray? {
        if (bytes == null) return null
        return try {
            val source = decode(bytes) ?: return null
            val scale = maxOf(width.toDouble() / source.width, height.toDouble() / source.height)
            val w = (source.width * scale).roundToInt()
            val h = (source.height * scale).roundToInt()
            if (w.toLong() * maxOf(h, source.height) > MAX_PIXELS) return null
            val scaled = ImageResampler.resize(source, w, h)
            val crop = scaled.getSubimage((w - width + 1) / 2, (h - height + 1) / 2, width, height)
            val output = ByteArrayOutputStream()
            ImageIO.write(crop, "png", output)
            output.toByteArray()
        } catch (_: IOException) {
            null
        } catch (_: IllegalArgumentException) {
            null
        }
    }

    private fun decode(bytes: ByteArray): BufferedImage? {
        if (RenderResourceMediaTypes.detect(bytes)?.subtype == "webp") {
            if (!WebPCodec.isAvailable()) return null
            val (width, height) = WebPCodec.getWebPInfo(bytes)
            if (width.toLong() * height > MAX_PIXELS) return null
            return WebPCodec.decodeImage(bytes)
        }
        return MemoryCacheImageInputStream(bytes.inputStream()).use { input ->
            val reader = ImageIO.getImageReaders(input).asSequence().firstOrNull() ?: return null
            try {
                reader.input = input
                if (reader.getWidth(0).toLong() * reader.getHeight(0) > MAX_PIXELS) return null
                reader.read(0)
            } finally {
                reader.dispose()
            }
        }
    }

    companion object {
        private const val MAX_PIXELS = 4L * 1024 * 1024
        private val COVER_PATH = Regex("""/beatmaps/[1-9]\d*/covers/[\w@.-]+""")

        fun coverUrl(map: YearSummaryBeatmap): String? {
            val id = map.beatmapsetID
            if (id != null && id > 0) return "https://assets.ppy.sh/beatmaps/$id/covers/cover.jpg"
            val url = map.coverUrl?.toHttpUrlOrNull() ?: return null
            return url.takeIf {
                it.isHttps && it.host == "assets.ppy.sh" && it.port == 443 && COVER_PATH.matches(it.encodedPath)
            }?.toString()
        }
    }
}
