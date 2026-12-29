package com.now.nowbot.image.anim

import dev.matrixlab.webp4j.WebPCodec
import java.awt.image.BufferedImage

object WebpAnimatedReader {
    fun read(bytes: ByteArray): AnimatedImage {
        if (!WebPCodec.isAvailable()) {
            throw IllegalStateException("当前平台没有可用的 libwebp native 库")
        }
        val (width, height) = WebPCodec.getWebPInfo(bytes)
        checkAvatarSize("WebP", width, height)
        val count = countAnimationFrames(bytes, width, height)
        if (count > 0) {
            val data = WebPCodec.decodeAnimatedWebP(bytes)
            require(data.canvasWidth == width && data.canvasHeight == height) { "WebP 解码画布尺寸不一致" }
            require(data.frames.size == count) { "WebP 解码帧数不一致: ${data.frames.size}/$count" }
            val frames = data.frames.map { it.image }
            val delays = data.delays.map { if (it <= 0) 100 else it }
            return AnimatedImage(
                width = width,
                height = height,
                frames = frames,
                delaysMs = delays,
                loopCount = data.loopCount,
                hasAlpha = frames.any { hasTransparentPixel(it) },
            )
        }

        val image = WebPCodec.decodeImage(bytes)
        require(image.width == width && image.height == height) { "WebP 解码画布尺寸不一致" }
        return AnimatedImage(
            width = image.width,
            height = image.height,
            frames = listOf(image),
            delaysMs = listOf(100),
            loopCount = 0,
            hasAlpha = hasTransparentPixel(image),
        )
    }

    private fun countAnimationFrames(bytes: ByteArray, width: Int, height: Int): Int {
        require(matches(bytes, 0, "RIFF") && matches(bytes, 8, "WEBP")) { "不是 WebP RIFF 文件" }
        val end = 8L + readIntLe(bytes, 4)
        require(end in 12L..bytes.size.toLong()) { "WebP RIFF 长度非法" }
        var animated = false
        var count = 0
        var offset = 12
        while (offset < end) {
            require(offset + 8L <= end) { "WebP chunk 截断" }
            val size = readIntLe(bytes, offset + 4)
            val next = offset + 8L + size + (size and 1)
            require(size >= 0 && next <= end) { "WebP chunk 截断" }
            when {
                matches(bytes, offset, "ANMF") -> {
                    checkAvatarSize("WebP", width, height, ++count)
                    require(size >= 16) { "WebP ANMF 截断" }
                    val x = readUInt24Le(bytes, offset + 8) * 2
                    val y = readUInt24Le(bytes, offset + 11) * 2
                    val w = readUInt24Le(bytes, offset + 14) + 1
                    val h = readUInt24Le(bytes, offset + 17) + 1
                    require(x + w <= width && y + h <= height) { "WebP 帧超出画布" }
                }
                matches(bytes, offset, "ANIM") -> animated = true
                matches(bytes, offset, "VP8X") -> {
                    require(size == 10) { "WebP VP8X 长度非法" }
                    if (bytes[offset + 8].toInt() and 0x02 != 0) animated = true
                }
            }
            offset = next.toInt()
        }
        require(!animated || count > 0) { "WebP 动画没有帧" }
        return count
    }

    private fun matches(bytes: ByteArray, offset: Int, value: String): Boolean {
        if (offset + value.length > bytes.size) return false
        for (i in value.indices) {
            if (bytes[offset + i] != value[i].code.toByte()) return false
        }
        return true
    }

    private fun readUInt24Le(bytes: ByteArray, offset: Int): Int =
        (bytes[offset].toInt() and 0xFF) or
            ((bytes[offset + 1].toInt() and 0xFF) shl 8) or
            ((bytes[offset + 2].toInt() and 0xFF) shl 16)

    private fun readIntLe(bytes: ByteArray, offset: Int): Int =
        readUInt24Le(bytes, offset) or ((bytes[offset + 3].toInt() and 0xFF) shl 24)

    private fun hasTransparentPixel(image: BufferedImage): Boolean {
        if (!image.colorModel.hasAlpha()) return false
        for (y in 0 until image.height) {
            for (x in 0 until image.width) {
                if ((image.getRGB(x, y) ushr 24) != 0xFF) return true
            }
        }
        return false
    }
}
