package com.now.nowbot.image.anim

import java.awt.image.BufferedImage
import javax.imageio.ImageIO
import javax.imageio.stream.MemoryCacheImageInputStream

private const val MAX_DIMENSION = 8_192
private const val MAX_FRAMES = 512
private const val MAX_CANVAS_PIXELS = 4L * 1024 * 1024
private const val MAX_TOTAL_PIXELS = 16L * 1024 * 1024

internal fun checkAvatarSize(name: String, width: Int, height: Int, frames: Int = 1) {
    require(width in 1..MAX_DIMENSION && height in 1..MAX_DIMENSION) { "$name 画布尺寸超出上限: ${width}x$height" }
    require(frames in 1..MAX_FRAMES) { "$name 帧数非法或超出上限: $frames" }
    val pixels = width.toLong() * height
    require(pixels <= MAX_CANVAS_PIXELS) { "$name 单帧画布像素数超出上限: $pixels" }
    // 局部帧合成后也会保留完整画布快照.
    require(pixels * frames <= MAX_TOTAL_PIXELS) { "$name 累计画布像素数超出上限: ${pixels * frames}" }
}

object AnimatedImageReader {
    fun read(bytes: ByteArray): AnimatedImage {
        if (bytes.isEmpty()) throw IllegalArgumentException("图片数据为空")
        return when {
            isPng(bytes) -> {
                val apng = ApngReader.read(bytes)
                apng ?: staticImage(bytes, "PNG")
            }

            isGif(bytes) -> GifAnimatedReader.read(bytes)
            isWebp(bytes) -> WebpAnimatedReader.read(bytes)
            else -> staticImage(bytes, "图片")
        }
    }

    fun staticImage(bytes: ByteArray, name: String): AnimatedImage {
        val image = MemoryCacheImageInputStream(bytes.inputStream()).use { input ->
            val reader = ImageIO.getImageReaders(input).asSequence().firstOrNull()
                ?: throw IllegalArgumentException("$name 无法被 ImageIO 解码")
            try {
                reader.setInput(input, true, true)
                checkAvatarSize(name, reader.getWidth(0), reader.getHeight(0))
                reader.read(0)
            } finally {
                reader.dispose()
            }
        }
        return AnimatedImage(
            width = image.width,
            height = image.height,
            frames = listOf(image),
            delaysMs = listOf(100),
            loopCount = 0,
            hasAlpha = hasTransparentPixel(image),
        )
    }

    private fun isPng(bytes: ByteArray): Boolean =
        bytes.size >= 8 &&
            bytes[0] == 0x89.toByte() &&
            bytes[1] == 0x50.toByte() &&
            bytes[2] == 0x4E.toByte() &&
            bytes[3] == 0x47.toByte() &&
            bytes[4] == 0x0D.toByte() &&
            bytes[5] == 0x0A.toByte() &&
            bytes[6] == 0x1A.toByte() &&
            bytes[7] == 0x0A.toByte()

    private fun isGif(bytes: ByteArray): Boolean =
        matches(bytes, 0, "GIF87a") || matches(bytes, 0, "GIF89a")

    private fun isWebp(bytes: ByteArray): Boolean =
        matches(bytes, 0, "RIFF") && matches(bytes, 8, "WEBP")

    private fun matches(bytes: ByteArray, offset: Int, value: String): Boolean {
        if (offset + value.length > bytes.size) return false
        for (i in value.indices) {
            if (bytes[offset + i] != value[i].code.toByte()) return false
        }
        return true
    }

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
