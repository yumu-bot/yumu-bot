package com.now.nowbot.image.render

import kotlin.math.roundToInt

object SvgDocument {
    data class SvgSize(val width: Int, val height: Int)

    private val SVG_ROOT = Regex("(?is)<svg\\b[^>]*>")
    private val WIDTH_ATTR = Regex("(?i)<svg[^>]*\\bwidth\\s*=\\s*\"([\\d.]+)\"")
    private val HEIGHT_ATTR = Regex("(?i)<svg[^>]*\\bheight\\s*=\\s*\"([\\d.]+)\"")
    private val XML_DECLARATION = Regex("""(?is)^\s*<\?xml[^>]*\?>\s*""")
    private val DOCTYPE = Regex("""(?is)^\s*<!DOCTYPE[^>]*>\s*""")
    private const val MAX_SIZE = 16_384

    private const val PAGE_STYLE =
        "html,body{margin:0;padding:0;width:100%;height:100%;background:transparent;overflow:hidden}" +
            "#stage{width:100%;height:100%}" +
            "#stage svg{display:block;width:100%;height:100%}"

    fun parseSize(svg: String): SvgSize {
        return SvgSize(dimension(svg, WIDTH_ATTR, 1920), dimension(svg, HEIGHT_ATTR, 1080))
    }

    fun toHtml(svg: String, whiteBackground: Boolean = false): String {
        val cleaned = clean(svg)
        require(SVG_ROOT.containsMatchIn(cleaned)) { "SVG 缺少根 <svg> 标签, 无法内联" }
        val background = if (whiteBackground) "#FFFFFF" else "transparent"
        return "<!doctype html><html lang=\"en\"><head><meta charset=\"utf-8\"><style>$PAGE_STYLE</style></head>" +
            "<body style=\"background:$background\"><div id=\"stage\">$cleaned</div></body></html>"
    }

    private fun clean(svg: String): String {
        var value = svg.removePrefix("\uFEFF")
        value = XML_DECLARATION.replace(value, "")
        value = DOCTYPE.replace(value, "")
        return value
    }

    private fun dimension(svg: String, attribute: Regex, fallback: Int): Int {
        val value = attribute.find(svg)?.groupValues?.get(1)?.toDoubleOrNull() ?: return fallback
        if (!value.isFinite()) return fallback
        val pixels = value.roundToInt()
        return if (pixels < 1) fallback else pixels.coerceAtMost(MAX_SIZE)
    }
}
