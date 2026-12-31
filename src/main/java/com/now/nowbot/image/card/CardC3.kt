package com.now.nowbot.image.card

import com.now.nowbot.image.draw.ImageAssets
import com.now.nowbot.image.draw.PanelDraw
import com.now.nowbot.image.font.Fonts
import com.now.nowbot.image.svg.Svg
import com.now.nowbot.image.util.Texts

data class CardC3Data(
    val background: String? = null,
    val cover: String? = null,
    val title: String = "",
    val title2: String = "",
    val left1: String = "",
    val left2: String = "",
    val label1: String = "",
    val label2: String? = null,
    val colorRrect: String = "#fff",
    val colorTitleText: String = "#fff",
    val colorTitle2Text: String = "#bbb",
    val colorLabelRrect1: String = "",
    val colorLabelRrect2: String = "",
    val colorLabelText: String = "#fff",
    val colorLeft1Text: String = "#fff",
    val colorLeft2Text: String = "#bbb",
    val blur: Double = 30.0,
)

object CardC3 {
    fun render(data: CardC3Data, assets: ImageAssets): String {
        val id = Texts.random(6)
        val cover = assets.resolveRef(data.cover)?.let { Svg.image(20.0, 0.0, 176.0, 110.0, it) }
            ?: (PanelDraw.rect(0.0, 0.0, 176.0, 110.0, 20.0, "#382E32") +
                Fonts.torusBold.textPath("?", 108.0, 66.0, 36.0, "center baseline", "#fff"))
        val background = assets.resolveRef(data.background)?.let { Svg.image(0.0, 0.0, 900.0, 110.0, it, 0.2) }.orEmpty()
        val side = PanelDraw.rect(0.0, 0.0, 60.0, 110.0, 20.0, data.colorRrect)
        val label1 = label(data.label1, 8.0, 23.877, data.colorLabelRrect1, data.colorLabelText)
        val label2 = label(data.label2, 82.0, 97.877, data.colorLabelRrect2, data.colorLabelText)

        return """
            <defs>
              <clipPath id="clippath-CC3-1-$id"><rect x="160" width="740" height="110" rx="20" ry="20"/></clipPath>
              <clipPath id="clippath-CC3-2-$id"><rect x="20" width="176" height="110" rx="20" ry="20"/></clipPath>
              <filter id="blur-CC3-BG-$id" height="110%" width="110%" x="-5%" y="-5%" filterUnits="userSpaceOnUse">
                <feGaussianBlur in="userSpaceOnUse" stdDeviation="${Svg.number(data.blur)}" result="blur"/>
              </filter>
            </defs>
            <rect width="900" height="110" rx="20" ry="20" style="fill: #382e32;"/>
            $side
            <rect x="160" width="570" height="110" rx="20" ry="20" style="fill: #382e32;"/>
            <g style="clip-path: url(#clippath-CC3-1-$id);" filter="url(#blur-CC3-BG-$id)">$background</g>
            <rect x="20" width="176" height="110" rx="20" ry="20" style="fill: #382e32;"/>
            <g style="clip-path: url(#clippath-CC3-2-$id);">$cover</g>
            <g id="Text_CC3">${text(data)}</g>
            <g id="Label_CC3">$label2$label1</g>
        """.trimIndent()
    }

    private fun label(value: String?, y: Double, baseline: Double, color: String, textColor: String): String {
        if (value.isNullOrBlank()) return ""
        val width = Fonts.torus.width(value, 18.0) + 16.0
        return PanelDraw.rect(30.0, y, width, 20.0, 10.0, color.ifEmpty { "none" }) +
            Fonts.torusBold.textPath(value, 38.0, baseline, 18.0, "left baseline", textColor)
    }

    private fun text(data: CardC3Data): String {
        val font2 = if (Texts.isAscii(data.title2)) Fonts.torus else Fonts.puHuiTi
        var titleLimit = minOf(680.0, Fonts.torus.width(data.title, 36.0))
        val head = data.title2.take(5)
        if (data.title != data.title2 && data.title2.isNotBlank() && !Texts.isAscii(head)) {
            val prefix = head + if (data.title2.length > 5) "..." else ""
            val prefixWidth = font2.width(prefix, 18.0)
            if (680.0 - titleLimit - 10.0 < prefixWidth) {
                titleLimit = maxOf(0.0, 680.0 - prefixWidth - 20.0)
            }
        }
        val title = Fonts.torus.cutStringTail(data.title, 36.0, titleLimit)
        val titleWidth = Fonts.torus.width(title, 36.0)
        val title2Width = 680.0 - titleWidth - 10.0
        val title2 = if (data.title != data.title2 && title2Width > 0) {
            font2.cutStringTail(data.title2, 18.0, title2Width, true)
        } else ""
        val titlePath = Fonts.torus.textPath(title, 210.0, 34.754, 36.0, "left baseline", data.colorTitleText)
        val title2Path = if (title2.isNotEmpty()) font2.textPath(title2, 210.0 + 10.0 + titleWidth, if (font2 === Fonts.puHuiTi) 33.0 else 34.754, 18.0, "left baseline", data.colorTitle2Text) else ""
        val left1 = Fonts.torus.textPath(Fonts.torus.cutStringTail(data.left1, 24.0, 680.0), 210.0, 66.836, 24.0, "left baseline", data.colorLeft1Text)
        val left2 = Fonts.torus.textPath(Fonts.torus.cutStringTail(data.left2, 24.0, 680.0), 210.0, 96.836, 24.0, "left baseline", data.colorLeft2Text)
        return left2 + left1 + title2Path + titlePath
    }
}
