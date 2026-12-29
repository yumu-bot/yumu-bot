package com.now.nowbot.image.font

import org.apache.fontbox.cff.CFFCIDFont
import org.apache.fontbox.ttf.CmapSubtable
import org.apache.fontbox.ttf.GlyphDescription
import org.apache.fontbox.ttf.KerningSubtable
import org.apache.fontbox.ttf.OTFParser
import org.apache.fontbox.ttf.OpenTypeFont
import org.apache.fontbox.ttf.TrueTypeFont
import java.awt.geom.GeneralPath
import java.io.InputStream

internal class OpenTypeFace(resource: String) {
    private val font: TrueTypeFont
    private val cmap: CmapSubtable
    private val ligatures: List<Ligature>
    private val gpos: GposKerning?
    private val legacyKerning: KerningSubtable?

    val unitsPerEm: Int
    val ascender: Int
    val descender: Int

    init {
        val stream: InputStream = OpenTypeFace::class.java.getResourceAsStream(resource)
            ?: throw IllegalStateException("font resource not found: $resource")
        font = stream.use { OTFParser().parseEmbedded(it) }
        unitsPerEm = font.unitsPerEm
        ascender = font.horizontalHeader.ascender.toInt()
        descender = font.horizontalHeader.descender.toInt()
        cmap = font.cmap.cmaps.last {
            when (it.platformId) {
                3 -> it.platformEncodingId in setOf(0, 1, 10)
                0 -> it.platformEncodingId in 0..4
                else -> false
            }
        }
        ligatures = readLigatures()

        val gposTable = font.tableMap["GPOS"]
        gpos = if (gposTable != null) {
            runCatching { GposKerning.parse(font.getTableBytes(gposTable)) }.getOrNull()
        } else {
            null
        }
        legacyKerning = if (gposTable == null) {
            runCatching { font.kerning?.getHorizontalKerningSubtable() }.getOrNull()
        } else {
            null
        }
    }

    private data class Ligature(val components: IntArray, val replacement: Int)

    private fun readLigatures(): List<Ligature> {
        val gsub = font.gsub ?: return emptyList()
        val script = gsub.getGsubData("DFLT") ?: gsub.getGsubData("latn") ?: return emptyList()
        return listOf("liga", "rlig").filter { script.isFeatureSupported(it) }.flatMap { tag ->
            val feature = script.getFeature(tag)
            feature.allGlyphIdsForSubstitution.filter { it.size > 1 }.map {
                Ligature(it.toIntArray(), feature.getReplacementForGlyphs(it))
            }
        }
    }

    fun glyphId(codePoint: Int): Int = cmap.getGlyphId(codePoint)

    // text-to-svg uses the default liga/rlig features only when measuring, not in getPath.
    fun measuredGlyphs(glyphs: IntArray): IntArray {
        if (ligatures.isEmpty() || glyphs.size < 2) return glyphs
        var read = 0
        var write = 0
        while (read < glyphs.size) {
            val match = ligatures.firstOrNull { (components) ->
                components.size <= glyphs.size - read && components.indices.all { glyphs[read + it] == components[it] }
            }
            if (match == null) {
                glyphs[write++] = glyphs[read++]
            } else {
                glyphs[write++] = match.replacement
                read += match.components.size
            }
        }
        return if (write == glyphs.size) glyphs else glyphs.copyOf(write)
    }

    fun advanceWidth(glyphId: Int): Int = font.horizontalMetrics.getAdvanceWidth(glyphId)

    fun kerning(left: Int, right: Int): Int {
        gpos?.let { return it.kerning(left, right) }
        return legacyKerning?.getKerning(left, right) ?: 0
    }

    fun glyphPath(glyphId: Int): GeneralPath {
        val openType = font as? OpenTypeFont
        if (openType != null && openType.isPostScript) {
            val cff = openType.getCFF().font
            val selector = if (cff is CFFCIDFont) cff.charset.getCIDForGID(glyphId) else glyphId
            return cff.getType2CharString(selector).path
        }
        val description = font.getGlyph().getGlyph(glyphId)?.description ?: return GeneralPath()
        return trueTypePath(description)
    }

    // Match opentype.js contour starts and retain half-unit implied points between off-curve controls.
    private fun trueTypePath(glyph: GlyphDescription): GeneralPath {
        fun onCurve(i: Int) = glyph.getFlags(i).toInt() and 1 != 0
        fun x(i: Int) = glyph.getXCoordinate(i).toDouble()
        fun y(i: Int) = glyph.getYCoordinate(i).toDouble()

        val path = GeneralPath()
        var first = 0
        for (contour in 0 until glyph.contourCount) {
            val last = glyph.getEndPtOfContours(contour)
            when {
                onCurve(last) -> path.moveTo(x(last), y(last))
                onCurve(first) -> path.moveTo(x(first), y(first))
                else -> path.moveTo((x(last) + x(first)) / 2, (y(last) + y(first)) / 2)
            }
            for (i in first..last) {
                val next = if (i == last) first else i + 1
                when {
                    onCurve(i) -> path.lineTo(x(i), y(i))
                    onCurve(next) -> path.quadTo(x(i), y(i), x(next), y(next))
                    else -> path.quadTo(x(i), y(i), (x(i) + x(next)) / 2, (y(i) + y(next)) / 2)
                }
            }
            path.closePath()
            first = last + 1
        }
        return path
    }
}
