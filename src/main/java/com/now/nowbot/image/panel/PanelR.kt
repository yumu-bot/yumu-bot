package com.now.nowbot.image.panel

import com.now.nowbot.image.component.LabelCatalog
import com.now.nowbot.image.component.LabelE5
import com.now.nowbot.image.component.LabelSpec
import com.now.nowbot.image.draw.ImageAssets
import com.now.nowbot.image.draw.Mods
import com.now.nowbot.image.draw.PanelDraw
import com.now.nowbot.image.draw.RemoteImageSource
import com.now.nowbot.image.draw.RenderReport
import com.now.nowbot.image.draw.avatar
import com.now.nowbot.image.draw.mapBackground
import com.now.nowbot.image.font.Fonts
import com.now.nowbot.image.font.Typography
import com.now.nowbot.image.maimai.maiImageAssets
import com.now.nowbot.image.match.MatchShapes
import com.now.nowbot.image.resource.RenderResourceLease
import com.now.nowbot.image.svg.Svg
import com.now.nowbot.image.util.ColorArray
import com.now.nowbot.image.util.ColorInterpolator
import com.now.nowbot.image.util.Colors
import com.now.nowbot.image.util.GameModes
import com.now.nowbot.image.util.Numbers
import com.now.nowbot.image.util.Texts
import com.now.nowbot.model.calculate.RosuPerformance
import com.now.nowbot.model.osu.Beatmap
import com.now.nowbot.model.osu.Beatmapset
import com.now.nowbot.service.messageServiceImpl.MapStatisticsService.PanelRParam
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.pow

data class RRenderResult(val svg: String, val report: RenderReport)

object PanelR {
    private val font get() = Fonts.poppinsBold
    private const val SHADOW = "#1c1719"
    private val starText = ColorInterpolator(
        listOf(9.0, 9.9, 10.6, 11.5, 12.4),
        listOf("#f6f05c", "#ff7869", "#e64892", "#8056d6", "#18158e"),
    )
    private val tagColors = mapOf(
        "tech" to "#9922EE", "style" to "#FFFF00", "streams" to "#B3D465", "jumps" to "#22AC38",
        "sliders" to "#00A0E9", "skillset" to "#FF9800", "reading" to "#E86100", "meta" to "#FAFAFA",
        "gimmick" to "#D32F2F", "expression" to "#EA68A2", "context" to "#BDBDBD", "additions" to "#BDBDBD",
    )

    fun toSvg(param: PanelRParam, lease: RenderResourceLease, remote: RemoteImageSource? = null): String =
        render(param, lease, remote).svg

    fun render(param: PanelRParam, lease: RenderResourceLease, remote: RemoteImageSource? = null): RRenderResult {
        val report = RenderReport()
        val assets = maiImageAssets(lease, remote, report)
        return RRenderResult(render(param, assets, report), report)
    }

    fun render(param: PanelRParam, assets: ImageAssets, report: RenderReport = RenderReport()): String {
        val set = param.beatmapset
        val map = param.beatmap
        val ruleset = GameModes.getGameMode(param.expected.mode.shortName, -2).toIntOrNull() ?: -1
        val background = assets.mapBackground(set, "fullsize").orEmpty()
        val body = listOf(
            cover(param, background, assets), metadata(set, assets), outcomes(map),
            statistics(map, ruleset, param.original, assets), counts(map, ruleset), title(set, background),
            performance(param.ppList, param.ppDistribution as? RosuPerformance, ruleset),
            difficulties(set, map, ruleset, assets),
        )
        return """<?xml version="1.0" encoding="UTF-8"?>
            <svg xmlns="http://www.w3.org/2000/svg" xmlns:xlink="http://www.w3.org/1999/xlink" width="1920" height="1080" viewBox="0 0 1920 1080">
            <defs><clipPath id="clippath-PR-1"><rect width="1920" height="1080"/></clipPath>
            <filter id="blur-PR-1" height="130%" width="130%" x="-15%" y="-15%" filterUnits="userSpaceOnUse">
            <feGaussianBlur in="userSpaceOnUse" stdDeviation="15" result="blur"/>
            <feComponentTransfer><feFuncA type="table" tableValues="0 0.4 0.4 0.4 0.4"/></feComponentTransfer>
            </filter></defs>
            <g id="Background"><rect width="1920" height="1080" style="fill:#1c1719"/>
            <g style="clip-path: url(#clippath-PR-1);" filter="url(#blur-PR-1)">${Svg.image(0.0, 0.0, 1920.0, 1080.0, background, 0.4)}</g></g>
            <g id="BodyCard">${body.asReversed().joinToString("\n")}</g>
            <g id="Index">${PanelBatchSupport.panelName("Map Statistics v2.1 (!ymm)", "")}</g></svg>"""
    }

    private fun shape(
        top: Double, bottom: Double, left: Double, right: Double, bottomRight: Double, bottomLeft: Double,
        color: String = "#382e32", opacity: Double = 1.0,
    ) = MatchShapes.roundedPolygon(
        listOf(left to top, right to top, bottomRight to bottom, bottomLeft to bottom), 20.0, color, opacity,
    )

    private fun backdrop(shape: String) = MatchShapes.shadow(shape, 10.0, 10.0, 5.0, SHADOW, 0.2)
    private fun glow(shape: String) = MatchShapes.shadow(shape, 0.0, 0.0, 10.0, "#fff", 0.6)
    private fun shadow(text: String) = MatchShapes.shadow(text, 4.0, 4.0, 4.0, SHADOW)
    private fun smallShadow(text: String, blur: Double = 1.0) = MatchShapes.shadow(text, 2.0, 2.0, blur, SHADOW)

    private fun clipped(shape: String, content: String): String {
        val id = "clip-R-${Texts.random(6)}"
        return """<defs><clipPath id="$id">$shape</clipPath></defs><g clip-path="url(#$id)">$content</g>"""
    }

    private fun cover(param: PanelRParam, background: String, assets: ImageAssets): String = buildString {
        val polygon = shape(40.0, 390.0, -30.0, 848.0, 787.0, -30.0)
        append(backdrop(polygon))
        append(clipped(polygon, Svg.image(0.0, 40.0, 850.0, 350.0, background)))
        val status = assets.local(GameModes.mapStatusFile(param.beatmap.ranked.toInt()))
        append(Svg.image(10.0, 50.0, 50.0, 50.0, status.orEmpty()))
        val only = param.beatmap.lazerOnly
        val type = if (only) "lazer-only" else if (param.expected.isLazer) "lazer2" else "stable2"
        val width = if (only) 280.0 else 170.0
        append(Svg.image(820.0 - width, 50.0, width, 70.0, assets.local("object-type-$type.png").orEmpty()))
        append(Mods.drawLazerMods(param.expected.mods.asReversed(), 770.0, 310.0, 70.0, 750.0, "right", assets = assets).svg)
    }

    private fun metadata(set: Beatmapset, assets: ImageAssets): String = buildString {
        append(backdrop(shape(420.0, 600.0, -30.0, 780.0, 747.0, -30.0, opacity = 0.6)))
        val host = set.creatorData
        val genre = BeatmapCategories.genreName(set.genreID.toInt())
        val language = BeatmapCategories.languageName(set.languageID.toInt())
        val genreIcon = assets.local("object-genre-${genre.replace(' ', '_')}2.png")
        val languageIcon = assets.local("object-language-${language.replace(' ', '_')}.png")
        append(Svg.group(15.0, 445.0, infoCard("Host", host?.username.orEmpty(), assets.avatar(host?.avatarUrl, host?.userID), 270.0)))
        append(Svg.group(295.0, 435.0, infoCard("Genre", genre.replaceFirstChar { it.uppercase() }, genreIcon, 230.0)))
        append(Svg.group(535.0, 435.0, infoCard("Language", language.replaceFirstChar { it.uppercase() }, languageIcon, 220.0)))
        append(smallShadow(font.textPath("Source", 15.0, 525.0, 20.0, fill = "#aaa"), 2.0))
        append(smallShadow(font.textPath("Tags", 295.0, 525.0, 20.0, fill = "#aaa")))
        append(twoLines(set.source, 15.0, 265.0, false))
        append(twoLines(set.tags, 295.0, 445.0, true))
        var remaining = 390.0
        for (tag in set.relatedTags) {
            val width = Numbers.jsRound(font.width(tag.type, 18.0)) + 20.0
            if (width + 6.0 > remaining) break
            val x = 360.0 + remaining - width
            append(PanelDraw.rect(x, 505.0, width, 25.0, 12.5, "#382E32"))
            append(PanelDraw.rect(x, 505.0, width, 25.0, 12.5, tagColors[tag.category] ?: "#382E32", 0.2))
            append(font.textPath(tag.type.replaceFirstChar { it.uppercase() }, x + width / 2, 523.0, 18.0, "center baseline"))
            remaining -= width + 6.0
        }
    }

    private fun infoCard(title: String, value: String, icon: String?, width: Double): String = buildString {
        val circle = PanelDraw.circle(30.0, 30.0, 30.0, "#46393f")
        append(circle)
        append(clipped(circle, Svg.image(0.0, 0.0, 60.0, 60.0, icon.orEmpty())))
        append(smallShadow(font.textPath(font.cutStringTail(title, 20.0, width - 75), 70.0, 18.0, 20.0, fill = "#aaa"), 2.0))
        append(smallShadow(font.textPath(font.cutStringTail(value, 24.0, width - 75), 70.0, 50.0, 24.0), 2.0))
    }

    private fun twoLines(text: String, x: Double, width: Double, tags: Boolean): String {
        fun split(ascii: Boolean): List<String> {
            val face = if (ascii) font else Fonts.puHuiTi
            val size = if (ascii) 20.0 else 18.0
            val first = face.cutStringTail(text, size, width, false)
            val rest = text.drop(first.length).let { if (tags) it.trimStart() else it }
            return listOf(first, face.cutStringTail(rest, size, width, true))
        }
        val candidate = if (tags) split(true) else emptyList()
        val ascii = if (tags) candidate.all { Texts.isAscii(it) } else Texts.isAscii(text)
        val lines = if (tags && ascii) candidate else split(ascii)
        val face = if (ascii) font else Fonts.puHuiTi
        val size = if (ascii) 20.0 else 18.0
        return lines.mapIndexed { i, line -> smallShadow(face.textPath(line, x, 555.0 + i * 30, size, fill = "#B8D3E0")) }.joinToString("")
    }

    private fun outcomes(map: Beatmap): String = buildString {
        append(backdrop(shape(630.0, 775.0, -30.0, 741.0, 715.0, -30.0, opacity = 0.6)))
        val counts = listOf(map.passCount ?: 0, map.retry, map.fail)
        val total = counts.sumOf { it.toDouble() }.coerceAtLeast(1.0)
        val titles = listOf("Pass", "Retry", "Quit")
        val colors = listOf(ColorArray.lightGreen, ColorArray.yellow, ColorArray.red)
        val rates = StringBuilder()
        val labels = StringBuilder()
        counts.forEachIndexed { i, count ->
            val x = 15.0 + i * 240
            val rate = count / total
            val width = Numbers.clampToInteger(220 * rate, 220.0, 20.0)
            append(MatchShapes.roundedParallelogram(x, 670.0, 220.0, 20.0, 6.0, 0.0, 8.0, "#382E32"))
            append(MatchShapes.linearGradientParallelogram(x, 670.0, width, 20.0, 6.0, 0.0, 8.0, colors[i]))
            rates.append(font.textPath("${Numbers.jsRound(rate * 100).toInt()}%", x + 215, 657.0, 20.0, "right baseline"))
            labels.append(font.textPath(titles[i], x, 657.0, 20.0, fill = "#aaa"))
        }
        append(smallShadow(rates.toString()))
        append(smallShadow(labels.toString()))
        fun buckets(values: IntArray): List<Double> {
            val step = values.size / 36.0
            return List(36) { i ->
                val start = (i * step).toInt()
                val end = ((i + 1) * step).toInt()
                if (start == end) 0.0 else (start until end).sumOf { values[it].toDouble() } / (end - start)
            }
        }
        val exits = buckets(map.fails)
        val all = exits.zip(buckets(map.retries)) { a, b -> a + b }
        val peak = all.maxOrNull() ?: 0.0
        append(PanelDraw.barChart(all, peak, 0.0, 15.0, 760.0, 690.0, 55.0, 4.0, 4.0, "#f6d659"))
        append(PanelDraw.barChart(exits, peak, 0.0, 15.0, 760.0, 690.0, 55.0, 4.0, 4.0, "#ed6c9e"))
    }

    private fun statistics(map: Beatmap, mode: Int, original: Map<String, Any>, assets: ImageAssets): String = buildString {
        append(backdrop(shape(805.0, 1050.0, -30.0, 526.0, 482.0, -30.0, opacity = 0.6)))
        val bpm = map.bpm.toString().toDouble()
        val beats = Numbers.roundParts(bpm, 2)
        val period = if (bpm > 0) "${Numbers.jsRound(60000 / bpm).toLong()}ms" else "-"
        val length = map.hitLength ?: 0
        val total = "${map.totalLength / 60}:${(map.totalLength % 60).toString().padStart(2, '0')}"
        val cs = map.cs?.toString()?.toDouble() ?: 0.0
        val ar = map.ar?.toString()?.toDouble() ?: 0.0
        val od = map.od?.toString()?.toDouble() ?: 0.0
        val hp = map.hp?.toString()?.toDouble() ?: 0.0
        val keySpec = if (mode == 3) LabelCatalog.key.copy(barMin = 4.0, barMid = 6.0, barMax = 8.0) else LabelCatalog.cs
        val odSpec = if (mode == 1) LabelCatalog.od.copy(barMin = 4.0, barMid = 6.0, barMax = 8.0)
            else LabelCatalog.od.copy(barMin = 5.5, barMax = 10.5)
        val hpSpec = if (mode == 3) LabelCatalog.hp.copy(barMin = 7.0, barMid = 8.0, barMax = 9.0) else LabelCatalog.hp
        fun stat(key: String, spec: LabelSpec, value: Double, remark: String, show: Boolean) = LabelCatalog.stat(
            if (show) spec else spec.copy(barMin = 0.0, barMid = 0.0, barMax = 0.0), value, remark,
            Numbers.normalize(value, spec.barMax, spec.barMin), original[key]?.toString()?.toDoubleOrNull() ?: 0.0,
            show, LabelE5.icon(assets, spec),
        )
        val labels = listOf(
            LabelCatalog.build(LabelCatalog.bpm, period, beats.integer, beats.decimal, "", Numbers.normalize(bpm, 270.0, 90.0), LabelE5.icon(assets, LabelCatalog.bpm)),
            LabelCatalog.build(LabelCatalog.length, total, "${length / 60}:", (length % 60).toString().padStart(2, '0'), "", Numbers.normalize(length.toDouble(), 270.0, 30.0), LabelE5.icon(assets, LabelCatalog.length)),
            stat("cs", keySpec, cs, GameModes.cs2px(cs, mode), mode != 1),
            stat("ar", LabelCatalog.ar, ar, GameModes.ar2ms(ar, mode), mode != 1 && mode != 3),
            stat("od", odSpec, od, GameModes.od2ms(od, mode), mode != 2),
            stat("hp", hpSpec, hp, "-", true),
        )
        labels.forEachIndexed { i, label -> append(Svg.group(15.0 + i % 2 * 235, 820.0 + i / 2 * 76, LabelE5.render(label))) }
    }

    private fun counts(map: Beatmap, mode: Int): String = buildString {
        append(backdrop(shape(805.0, 1050.0, 552.0, 709.0, 664.0, 507.0, opacity = 0.6)))
        val titles = when (mode) {
            0 -> listOf("Circles", "Sliders", "Spinners")
            1 -> listOf("Hits", "Drumrolls", "Swells")
            2 -> listOf("Fruits", "Juice S.", "Banana S.")
            3 -> listOf("Notes", "Hold Notes", "LN%")
            else -> listOf("", "", "")
        }
        val circles = map.circles ?: 0
        val sliders = map.sliders ?: 0
        val ratio = if (circles + sliders > 0) sliders.toDouble() / (circles + sliders) else 0.0
        val third = if (mode == 3) "${Numbers.jsRound(ratio * 100).toInt()}%" else (map.spinners ?: 0).toString()
        val values = listOf(circles.toString(), sliders.toString(), third)
        for (i in 2 downTo 0) {
            append(smallShadow(font.textPath(titles[i], 565.0 - i * 10, 838.0 + i * 76, 20.0, fill = "#aaa")))
            append(smallShadow(font.textPath(values[i], 618.0 - i * 10, 878.0 + i * 76, 36.0, "center baseline")))
        }
    }

    private fun title(set: Beatmapset, background: String): String = buildString {
        append(backdrop(shape(40.0, 210.0, 910.0, 1950.0, 1950.0, 880.0)))
        append(glow(shape(40.0, 210.0, 910.0, 960.0, 930.0, 880.0, "#fff")))
        val clip = shape(40.0, 210.0, 934.0, 1950.0, 1950.0, 904.0)
        append(clip)
        append(clipped(clip, Svg.image(880.0, 40.0, 1040.0, 170.0, background, 0.4)))
        val title = Typography.beatMapTitlePath(font, Fonts.puHuiTi, set.title, set.aliases?.firstOrNull() ?: set.titleUnicode,
            null, 955.0, 95.0, 144.0, 48.0, 30.0, 960.0, "left baseline", "#fff", "#ccc", 948.0)
        append(shadow(title.title))
        append(shadow(title.titleUnicode))
        append(shadow(font.textPath(set.artist, 942.0, 190.0, 30.0)))
        val id = set.beatmapsetID.takeIf { it != 0L }?.toString().orEmpty()
        append(shadow(font.textPath("S $id", 1900.0, 190.0, 30.0, "right baseline")))
    }

    private fun difficulties(set: Beatmapset, current: Beatmap, mode: Int, assets: ImageAssets): String = buildString {
        val maps = set.beatmaps.orEmpty()
        val position = maps.indexOfLast { it.beatmapID == current.beatmapID }.coerceAtLeast(0)
        val limit = if (position == maps.lastIndex) 8 else 9
        val start = (position - 4).coerceIn(0, (maps.size - limit).coerceAtLeast(0))
        val avatars = set.relatedUsers.orEmpty().associate { it.userID to assets.avatar(it.avatarUrl, it.userID) }
        maps.drop(start).take(limit).forEachIndexed { i, map ->
            val y = 230.0 + i * 100
            val delta = start + i - position
            val curve = when {
                delta < 0 -> 100 - delta * 2
                delta > 0 -> 100 + delta * 33
                else -> 0
            }
            val x = 918.0 - MatchShapes.calculateTan(y, 10.0) + curve
            val converted = map.mode.safeModeValue.toInt().takeIf { it != 0 } ?: mode.coerceAtLeast(0)
            append(Svg.group(x, y, difficulty(map, map.beatmapID == current.beatmapID, converted, avatars, 1920.0 - x, assets)))
        }
    }

    private fun difficulty(
        map: Beatmap, current: Boolean, mode: Int, avatars: Map<Long, String?>, width: Double, assets: ImageAssets,
    ): String = buildString {
        val star = map.starRating
        val ratingColor = Colors.getStarRatingColor(star)
        val brighter = Colors.changeHexOKLabLightnessProgressive(ratingColor, 0.2)
        val bandColor = if (current) brighter else ratingColor
        val textColor = if (current) "#fff" else "#ccc"
        val titleColor = if (current) "#aaa" else "#888"
        val starColor = if (star < 6.5) "#000" else starText(star)
        val edge = width + 30
        append(backdrop(shape(0.0, 90.0, 0.0, edge, edge, -15.87)))
        val band = shape(0.0, 90.0, 0.0, 50.0, 34.13, -15.87, bandColor)
        append(if (current) glow(band) else band)
        append(shape(0.0, 90.0, 22.0, edge, edge, 6.13))
        append(shape(0.0, 90.0, 22.0, edge, edge, 6.13, bandColor, 0.2))
        val rating = Numbers.roundParts(star, 2, 3)
        val ratingWidth = 50.0 + font.width(rating.text, 24.0)
        val whole = rating.integer.substringBefore('.').toIntOrNull()?.coerceAtLeast(0) ?: 0
        val fraction = "0.${rating.decimal}".toDoubleOrNull() ?: 0.0
        val starIcon = assets.local("overall-difficulty.png").orEmpty()
        val mask = buildString {
            append(PanelDraw.rect(24.0, 50.0, ratingWidth, 30.0, 15.0, "#fff"))
            val start = 29.0 + ratingWidth
            repeat(whole) { i -> append(Svg.image(start + i * 25, 49.0, 30.0, 30.0, starIcon)) }
            if (fraction > 0) {
                val size = 30.0 * fraction.pow(0.8)
                append(Svg.image(start + whole * 25 + 15 - size / 2, 64 - size / 2, size, size, starIcon))
            }
        }
        val maskId = "card-r3-mask-${Texts.random(6)}"
        append("""<defs><mask id="$maskId">$mask</mask></defs><g mask="url(#$maskId)">""")
        append(PanelDraw.linearGradientRect(20.0, 50.0, width - 30, 30.0, 0.0, listOf(ratingColor, brighter), listOf(50, 50), listOf(100, 0)))
        append("</g>")
        val bid = "B ${map.beatmapID}"
        val left = 54.0 + ratingWidth + ceil(star) * 25 + font.width(bid, 24.0)
        val owners = map.owners.orEmpty()
        val name = (owners.firstOrNull()?.username ?: "undefined") + if (owners.size > 1) "..." else ""
        val right = 10.0 + max(100.0, font.width(name, 24.0) + 20.0)
        val available = width - left - right
        val count = if (60 + 30 * max(0, owners.size - 1) <= available) owners.size
            else max(1, floor((available - 60) / 30).toInt())
        val avatarWidth = 60.0 + 30 * max(0, count - 1)
        repeat(count) { i ->
            val x = width - right - 60 - 30 * i
            val image = owners.getOrNull(i)?.let { avatars[it.userID] }.orEmpty()
            append(clipped(PanelDraw.circle(x + 30, 44.0, 30.0), Svg.image(x, 14.0, 60.0, 60.0, image)))
        }
        val maxWidth = width - 20 - avatarWidth - right
        append(shadow(font.textPath(font.cutStringTail(map.difficultyName, 30.0, maxWidth), 32.0, 36.0, 30.0, fill = textColor)))
        append(shadow(font.textPath(bid, maxWidth, 72.0, 24.0, "right baseline", textColor)))
        append(shadow(font.textPath("Mapper", width - right + 10, 34.0, 20.0, fill = titleColor)))
        append(shadow(font.textPath(name, width - right + 10, 66.0, 24.0, fill = textColor)))
        append(font.textPath(rating.text, 62.0, 74.0, 24.0, fill = starColor))
        append(Fonts.extra.textPath(GameModes.getGameMode(mode, -1), 30.0, 74.0, 26.0, fill = starColor))
    }

    private data class PpLabel(val title: String, val short: String, val minimum: String, val colors: List<String>, val pp: Double?)

    private fun ppCard(label: PpLabel, width: Double, suffix: String): String {
        val value = Numbers.jsRound(label.pp ?: 0.0).toLong().toString() + suffix
        val remaining = width - font.width(value, 24.0) - 30
        val title = listOf(label.title, label.short).firstOrNull { font.width(it, 24.0) <= remaining } ?: label.minimum
        return PanelDraw.linearGradientRect(0.0, 0.0, 10.0, 25.0, 5.0, label.colors, listOf(50, 50), listOf(100, 0)) +
            font.textPath(title, 20.0, 21.0, 24.0) + font.textPath(value, width, 21.0, 24.0, "right baseline")
    }

    private fun performance(pp: List<Double>, distribution: RosuPerformance?, mode: Int): String = buildString {
        val offset = if (mode == 0 || mode == 1) 0.0 else 760.0
        append(backdrop(shape(945.0, 1050.0, 713 + offset, 1950 + offset, 1950 + offset, 688 + offset, opacity = 0.6)))
        val percentages = listOf(
            PpLabel("100%", "100.", "1", ColorArray.yellow, pp.getOrNull(1)),
            PpLabel("99%", "99.", "9", ColorArray.amber, pp.getOrNull(2)),
            PpLabel("98%", "98.", "8", ColorArray.green, pp.getOrNull(3)),
            PpLabel("96%", "96.", "6", ColorArray.blue, pp.getOrNull(4)),
        )
        percentages.forEachIndexed { i, label ->
            append(Svg.group(730.0 + offset + i / 2 * 215, 965.0 + i % 2 * 40, ppCard(label, 182.0, " PP")))
        }
        if (offset != 0.0) return@buildString
        append(PanelDraw.rect(1160.0, 1008.0, 740.0, 20.0, 10.0, "#46393F"))
        val accuracy = PpLabel("accuracy", "acc", "c.", ColorArray.red, distribution?.ppAccuracy)
        val skills = if (mode == 0) listOf(
            PpLabel("aiming", "aim", "a.", ColorArray.cyan, distribution?.ppAim),
            PpLabel("speed", "spd", "s.", ColorArray.lightGreen, distribution?.ppSpeed),
            accuracy,
            PpLabel("reading", "read", "r.", ColorArray.yellow, distribution?.ppReading),
            PpLabel("flashlight", "fl", "f.", ColorArray.gray, distribution?.ppFlashlight),
        ) else listOf(PpLabel("difficulty", "diff", "d.", ColorArray.lightGreen, distribution?.ppDifficulty), accuracy)
        val active = skills.filter { (it.pp ?: 0.0) >= 1e-4 }
        if (active.isEmpty()) return@buildString
        val cardWidth = floor(750.0 / active.size) - 10
        val sum = active.sumOf { it.pp ?: 0.0 }
        val widths = active.map { (it.pp ?: 0.0) / sum * 740.0 }
        val short = widths.count { it < 15 }
        var accumulated = 0.0
        val bars = active.mapIndexed { i, skill ->
            accumulated += when {
                short == 0 -> widths[i]
                widths[i] < 15 -> 15.0
                else -> (740.0 - short * 15) / (active.size - short)
            }
            MatchShapes.linearGradientParallelogram(1160.0, 1008.0, accumulated, 20.0, 6.0, 0.0, 5.0,
                skill.colors, listOf(20, 80), listOf(50, 50))
        }
        append(bars.asReversed().joinToString(""))
        active.forEachIndexed { i, skill ->
            append(Svg.group(1160.0 + i * (cardWidth + 15), 965.0, ppCard(skill, cardWidth, "PP")))
        }
    }
}
