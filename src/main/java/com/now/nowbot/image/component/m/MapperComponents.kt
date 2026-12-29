package com.now.nowbot.image.component.m

import com.now.nowbot.image.draw.ImageAssets
import com.now.nowbot.image.draw.PanelDraw
import com.now.nowbot.image.draw.mapBackground
import com.now.nowbot.image.font.Fonts
import com.now.nowbot.image.svg.Svg
import com.now.nowbot.image.util.GameModes
import com.now.nowbot.image.util.Numbers
import com.now.nowbot.image.util.Texts
import com.now.nowbot.model.osu.Beatmapset

internal object MapperComponents {
    private val font get() = Fonts.torus

    fun im2(set: Beatmapset?, assets: ImageAssets, id: String, guest: Boolean = false): String = buildString {
        append(PanelDraw.rect(0.0, 0.0, 290.0, 130.0, 20.0, "#46393F"))
        if (set == null) return@buildString
        val background = assets.mapBackground(set, "list@2x")
        if (background != null) {
            append("<defs><clipPath id=\"clip-IM2-$id\"><rect width=\"290\" height=\"130\" rx=\"20\" ry=\"20\"/></clipPath></defs>")
            append("<g clip-path=\"url(#clip-IM2-$id)\">")
            append(Svg.image(0.0, 0.0, 290.0, 130.0, background, 0.6))
            append("</g>")
        }
        val hasStatus = set.status.isNotEmpty()
        if (hasStatus) {
            val status = set.status.toIntOrNull()?.let(GameModes::mapStatusFile) ?: GameModes.mapStatusImage(set.status)
            assets.local(status)?.let { append(Svg.image(244.0, 8.0, 40.0, 40.0, it)) }
        }
        fun left(text: String, y: Double, width: Double, size: Double = 18.0): String {
            val ascii = Texts.isAscii(text)
            val face = if (ascii) font else Fonts.puHuiTi
            val fontSize = if (ascii) size else size - 2.0
            return face.textPath(face.cutStringTail(text, fontSize, width), 16.0, y, fontSize, "left baseline", "#fff")
        }
        val count = Numbers.floorParts(set.playCount, 1)
        val leftWidth = 270.0 - (font.width(count.integer, 48.0) + font.width(count.decimal, 36.0))
        val titleWidth = if (hasStatus) 230.0 else 270.0
        val artist = if (guest) "${set.creator} (${set.artist})" else set.artistUnicode.ifEmpty { set.artist }
        append(font.get2SizeTextPath(count.integer, count.decimal, 48.0, 36.0, 280.0, 119.0, "right baseline", "#fff"))
        append(font.textPath("Play Counts", 280.0, 75.0, 18.0, "right baseline", "#fff"))
        append(left(if (set.beatmapsetID != 0L) "S${set.beatmapsetID}" else "0", 119.0, leftWidth))
        append(left("*${set.favouriteCount}", 97.0, leftWidth))
        append(left(artist, 51.0, titleWidth))
        append(left(set.titleUnicode.ifEmpty { set.title }, 27.0, titleWidth, 24.0))
    }

    fun im3(title: String, count: Int?, color: String): String {
        if (count == 0) return ""
        return PanelDraw.rect(0.0, 0.0, 190.0, 30.0, 10.0, "#46393F") +
            font.textPath((count ?: 0).toString(), 180.0, 22.0, 24.0, "right baseline", color) +
            font.textPath(title, 30.0, 20.0, 18.0, "left baseline", color) + PanelDraw.circle(15.0, 15.0, 7.0, color)
    }

    fun im4(type: String, approval: String?, title: String, time: String, url: String?, index: Int, assets: ImageAssets): String {
        if (type.isEmpty()) return ""
        val (operation, icon, color) = when (type) {
            "BeatmapsetApprove" -> when (approval) {
                "ranked" -> Triple("Ranked", "ranked", "#4fc3f7")
                "qualified" -> Triple("Qualified", "qualified", "#aeea00")
                else -> Triple("Approved", null, "#4caf50")
            }
            "BeatmapsetDelete" -> Triple("Delete", "deleted", "#DB567E")
            "BeatmapsetRevive" -> Triple("Revive", "restored", "#8964CD")
            "BeatmapsetUpdate" -> Triple("Update", "uploaded", "#ff9800")
            "BeatmapsetUpload" -> Triple("Upload", "submitted", "#ffff00")
            else -> Triple("", null, "#fff")
        }
        val song = title.drop(title.indexOf(" - ") + 3).ifEmpty { title }
        val width = 490.0 - font.width("() \"\"$time$operation", 18.0)
        val text = "($time) $operation \"${font.cutStringTail(song, 18.0, width)}\""
        val background = assets.withFallback { assets.remote(url, useCache = false) ?: assets.local("beatmap-DLfailBG.webp") }
        return buildString {
            append(PanelDraw.rect(0.0, 0.0, 550.0, 30.0, 10.0, "#46393F"))
            if (background != null) {
                append("<defs><clipPath id=\"clip-IM4-$index\"><rect width=\"550\" height=\"30\" rx=\"10\" ry=\"10\"/></clipPath></defs>")
                append("<g clip-path=\"url(#clip-IM4-$index)\">")
                append(Svg.image(0.0, 0.0, 550.0, 30.0, background, 0.3))
                append("</g>")
            }
            if (icon != null) assets.local("object-beatmap-$icon.png")?.let { append(Svg.image(5.0, 0.0, 30.0, 30.0, it)) }
            append(font.textPath(text, 40.0, 20.0, 18.0, "left baseline", color))
        }
    }
}
