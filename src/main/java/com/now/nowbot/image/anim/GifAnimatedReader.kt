package com.now.nowbot.image.anim

import dev.matrixlab.webp4j.gif.GifDecoderJava
import java.awt.AlphaComposite
import java.awt.image.BufferedImage
import java.io.DataInputStream

object GifAnimatedReader {
    fun read(bytes: ByteArray): AnimatedImage {
        // GifDecoderJava 返回首帧尺寸, 局部首帧不一定覆盖整个逻辑画布.
        val input = DataInputStream(bytes.inputStream())
        input.skipNBytes(6)
        val width = input.readShortLe()
        val height = input.readShortLe()
        checkAvatarSize("GIF", width, height)
        val count = countFrames(input, width, height)
        val data = GifDecoderJava.decodeGif(bytes)
        val frames = data.frames
        require(frames.size == count) { "GIF 解码帧数不一致: ${frames.size}/$count" }

        val canvas = BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB)
        val output = ArrayList<BufferedImage>(frames.size)
        val delays = ArrayList<Int>(frames.size)
        var hasAlpha = false
        for (frame in frames) {
            val image = frame.image
            if (image.width > width || image.height > height) {
                throw IllegalArgumentException("GIF 帧尺寸超出画布")
            }
            if (frame.leftOffset < 0 || frame.topOffset < 0) {
                throw IllegalArgumentException("GIF 帧偏移非法")
            }
            if (frame.leftOffset + image.width > width || frame.topOffset + image.height > height) {
                throw IllegalArgumentException("GIF 帧超出画布")
            }
            val before = if (frame.disposeMethod == 3) copyOf(canvas) else null
            val graphics = canvas.createGraphics()
            try {
                graphics.composite = AlphaComposite.SrcOver
                graphics.drawImage(image, frame.leftOffset, frame.topOffset, null)
            } finally {
                graphics.dispose()
            }
            val snapshot = copyOf(canvas)
            output += snapshot
            delays += if (frame.delayMs <= 0) 100 else frame.delayMs
            hasAlpha = hasAlpha || hasTransparentPixel(snapshot)
            when (frame.disposeMethod) {
                0, 1 -> Unit
                2 -> {
                    val clear = canvas.createGraphics()
                    try {
                        clear.composite = AlphaComposite.Clear
                        clear.fillRect(frame.leftOffset, frame.topOffset, image.width, image.height)
                    } finally {
                        clear.dispose()
                    }
                }
                3 -> {
                    val restore = before ?: throw IllegalArgumentException("GIF dispose=previous 缺少快照")
                    val graphicsRestore = canvas.createGraphics()
                    try {
                        graphicsRestore.composite = AlphaComposite.Src
                        graphicsRestore.drawImage(restore, 0, 0, null)
                    } finally {
                        graphicsRestore.dispose()
                    }
                }
                else -> throw IllegalArgumentException("GIF dispose 非法: ${frame.disposeMethod}")
            }
        }
        return AnimatedImage(
            width = width,
            height = height,
            frames = output,
            delaysMs = delays,
            loopCount = data.loopCount,
            hasAlpha = hasAlpha,
        )
    }

    private fun countFrames(input: DataInputStream, width: Int, height: Int): Int {
        val flags = input.readUnsignedByte()
        input.skipNBytes(2)
        input.skipColorTable(flags)
        var count = 0
        while (true) {
            when (input.readUnsignedByte()) {
                0x3B -> {
                    require(count > 0) { "GIF 没有帧" }
                    return count
                }
                0x21 -> input.skipNBytes(1)
                0x2C -> {
                    checkAvatarSize("GIF", width, height, ++count)
                    val x = input.readShortLe()
                    val y = input.readShortLe()
                    val w = input.readShortLe()
                    val h = input.readShortLe()
                    require(w > 0 && h > 0 && x + w <= width && y + h <= height) { "GIF 帧超出画布" }
                    input.skipColorTable(input.readUnsignedByte())
                    input.skipNBytes(1)
                }
                else -> throw IllegalArgumentException("GIF 块类型非法")
            }
            // 扩展块和 LZW 数据都以长度为 0 的子块结束.
            while (true) {
                val size = input.readUnsignedByte()
                if (size == 0) break
                input.skipNBytes(size.toLong())
            }
        }
    }

    private fun DataInputStream.readShortLe() = readUnsignedByte() or (readUnsignedByte() shl 8)

    private fun DataInputStream.skipColorTable(flags: Int) {
        if (flags and 0x80 != 0) skipNBytes(3L shl ((flags and 7) + 1))
    }

    private fun copyOf(image: BufferedImage): BufferedImage {
        val copy = BufferedImage(image.width, image.height, BufferedImage.TYPE_INT_ARGB)
        val graphics = copy.createGraphics()
        try {
            graphics.composite = AlphaComposite.Src
            graphics.drawImage(image, 0, 0, null)
        } finally {
            graphics.dispose()
        }
        return copy
    }

    private fun hasTransparentPixel(image: BufferedImage): Boolean {
        for (y in 0 until image.height) {
            for (x in 0 until image.width) {
                if ((image.getRGB(x, y) ushr 24) != 0xFF) return true
            }
        }
        return false
    }
}
