package com.now.nowbot.image.panel

import com.now.nowbot.image.card.CardA1
import com.now.nowbot.image.component.j.PanelJSupport
import com.now.nowbot.image.component.j2.J2LabelData
import com.now.nowbot.image.component.j2.J2Mapper
import com.now.nowbot.image.component.j2.PanelJ2Components
import com.now.nowbot.image.component.profile.MascotAssets
import com.now.nowbot.image.draw.ImageAssets
import com.now.nowbot.image.draw.PanelDraw
import com.now.nowbot.image.draw.RemoteImageSource
import com.now.nowbot.image.draw.RenderReport
import com.now.nowbot.image.draw.randomBanner
import com.now.nowbot.image.font.Fonts
import com.now.nowbot.image.maimai.maiImageAssets
import com.now.nowbot.image.resource.RenderResourceLease
import com.now.nowbot.image.scorelist.ScoreListImages
import com.now.nowbot.image.svg.Svg
import com.now.nowbot.image.util.Colors
import com.now.nowbot.image.util.NumberParts
import com.now.nowbot.image.util.Numbers
import com.now.nowbot.image.util.PanelColor
import com.now.nowbot.model.osu.LazerScore
import com.now.nowbot.model.osu.OsuUser
import com.now.nowbot.service.messageServiceImpl.BPAnalysisService
import com.now.nowbot.service.messageServiceImpl.BPAnalysisService.Companion.Attribute
import com.now.nowbot.service.messageServiceImpl.BPAnalysisService.Companion.BeatmapAnalysis
import com.now.nowbot.service.messageServiceImpl.BPAnalysisService.Companion.Mapper

data class J2RenderResult(val svg: String, val report: RenderReport)

object PanelJ2 {
    private const val MARK_INDEX = "<g id=\"Index\">"
    private const val MARK_BANNER = "<g style=\"clip-path: url(#clippath-PJ2-1);\">"
    private const val MARK_COMPONENT = "<g id=\"Component\">"
    private const val MARK_CARD_A1 = "<g id=\"Card_A1\">"
    private const val MARK_BACKGROUND = "<g filter=\"url(#blur-PJ2-BG)\" style=\"clip-path: url(#clippath-PJ2-BG);\">"

    fun toSvg(
        param: BPAnalysisService.BAParam,
        lease: RenderResourceLease,
        remote: RemoteImageSource? = null,
    ): String = render(param, lease, remote).svg

    fun render(
        param: BPAnalysisService.BAParam,
        lease: RenderResourceLease,
        remote: RemoteImageSource? = null,
    ): J2RenderResult {
        val report = RenderReport()
        val assets = maiImageAssets(lease, remote, report)
        return J2RenderResult(render(param.toMap(2), assets, report), report)
    }

    fun toSvg(body: Map<String, Any?>, lease: RenderResourceLease, remote: RemoteImageSource? = null): String =
        render(body, lease, remote).svg

    fun render(
        body: Map<String, Any?>,
        lease: RenderResourceLease,
        remote: RemoteImageSource? = null,
    ): J2RenderResult {
        val report = RenderReport()
        val assets = maiImageAssets(lease, remote, report)
        return J2RenderResult(render(body, assets, report), report)
    }

    fun render(body: Map<String, Any?>, assets: ImageAssets, report: RenderReport = RenderReport()): String {
        val user = body["user"] as? OsuUser ?: throw IllegalArgumentException("J2 需要 user")
        val bests = readList<LazerScore>(body, "bests")
        val modsAttr = readList<Attribute>(body, "mods_attr")
        val rankAttr = readList<Attribute?>(body, "rank_attr").filterNotNull()
        val mappers = readList<Mapper>(body, "favorite_mappers")
        val ppRaw = readList<Double>(body, "pp_raw_arr")
        val rankArr = readList<String>(body, "rank_arr")
        val timeArr = readList<Double>(body, "time_arr")
        val timeDist = readList<Int>(body, "time_dist_arr")
        val ppSum = (body["pp_sum"] as? Number)?.toDouble() ?: 0.0
        val hue = user.profileHue

        var svg = buildString {
            append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>")
            append("<svg xmlns=\"http://www.w3.org/2000/svg\" width=\"1920\" height=\"1080\" viewBox=\"0 0 1920 1080\">")
            append("<defs>")
            append("<clipPath id=\"clippath-PJ2-1\"><rect width=\"1920\" height=\"320\" rx=\"20\" ry=\"20\"/></clipPath>")
            append("<clipPath id=\"clippath-PJ2-BG\"><rect y=\"290\" width=\"1920\" height=\"790\" rx=\"30\" ry=\"30\"/></clipPath>")
            append("<filter id=\"blur-PJ2-BG\" height=\"110%\" width=\"110%\" x=\"-5%\" y=\"-5%\" filterUnits=\"userSpaceOnUse\">")
            append("<feGaussianBlur in=\"userSpaceOnUse\" stdDeviation=\"15\" result=\"blur\"/></filter></defs>")
            append("<g><rect width=\"1920\" height=\"320\" rx=\"20\" ry=\"20\" style=\"fill:${PanelColor.base(hue)}\"/></g>")
            append("<g id=\"Banner\"><g style=\"clip-path: url(#clippath-PJ2-1);\"></g></g>")
            append("<g><rect y=\"290\" width=\"1920\" height=\"790\" rx=\"30\" ry=\"30\" style=\"fill:${PanelColor.bottom(hue)}\"/>")
            append("<g filter=\"url(#blur-PJ2-BG)\" style=\"clip-path: url(#clippath-PJ2-BG);\"></g></g>")
            append("<g id=\"Component\"></g><g id=\"Card_A1\"></g>")
            append("<g><rect x=\"510\" y=\"40\" width=\"195\" height=\"60\" rx=\"15\" ry=\"15\" style=\"fill:${PanelColor.middle(hue)}\"/></g>")
            append("<g id=\"Index\"></g></svg>")
        }

        svg = Svg.setText(svg, PanelBatchSupport.panelName("BP Analysis v3 (!ymba)", "BA"), MARK_INDEX)
        svg = Svg.setText(svg, Svg.group(40.0, 40.0, CardA1.render(user, null, assets)), MARK_CARD_A1)
        val componentJ1 = statistics(body, hue, assets)
        val componentJ2 = buildString {
            append(base("Bests", 490.0, 300.0, hue))
            ScoreListImages.prefetchCovers(bests.take(6).map { it.beatmapset }, assets, compact = true)
            PanelD2.bestCards(bests, assets).forEachIndexed { index, card ->
                append(Svg.group(10.0 + (index % 3) * 160, 40.0 + (index / 3) * 130, card))
            }
        }
        val componentJ3 = attributes(rankAttr, false, hue, assets)
        val componentJ4 = attributes(modsAttr, true, hue, assets, ppRaw.size, ppSum)
        val componentJ5 = distribution(body, rankArr, hue)
        val pp = PanelJSupport.fixedLength(ppRaw, 200, 0.0)
        val componentJ6 = ppChart(pp, hue)
        // JS 只对短数组原地补零, 长数组的截取不影响散点图.
        val componentJ7 = timeChart(timeArr, timeDist, if (ppRaw.size < 200) pp else ppRaw, rankArr, hue)
        val componentJ8 = buildString {
            append(base("Favorite Mappers", 490.0, 300.0, hue))
            val labels = mappers.take(7).mapIndexed { index, mapper ->
                val data = J2Mapper(mapper.username, mapper.avatarUrl, mapper.mapCount, mapper.ppCount)
                if (index == 0) PanelJ2Components.labelJ7(data, hue, assets) else {
                    val x = 10.0 + ((index - 1) % 2) * 235
                    val y = 105.0 + ((index - 1) / 2) * 65
                    Svg.group(x, y, PanelJ2Components.labelJ6(data, index + 1, hue, assets))
                }
            }
            append(labels.asReversed().joinToString(""))
        }

        val background = MascotAssets.rankBackground(user, assets)
        val banner = assets.withFallback { assets.resolveRef(assets.profile(user)?.banner) ?: assets.randomBanner() }
        svg = Svg.setText(svg, banner?.let { Svg.image(0.0, 0.0, 1920.0, 320.0, it, 0.7) }, MARK_BANNER)
        svg = Svg.setText(svg, background?.let { Svg.image(0.0, 280.0, 1920.0, 1080.0, it, 0.6) }, MARK_BACKGROUND)
        return Svg.setTexts(svg, listOf(
            Svg.group(40.0, 330.0, componentJ1), Svg.group(40.0, 740.0, componentJ2),
            Svg.group(550.0, 330.0, componentJ3), Svg.group(970.0, 330.0, componentJ4),
            Svg.group(550.0, 740.0, componentJ5), Svg.group(1390.0, 330.0, componentJ6),
            Svg.group(1390.0, 530.0, componentJ7), Svg.group(1390.0, 740.0, componentJ8),
        ), MARK_COMPONENT)
    }

    private fun base(title: String, width: Double, height: Double, hue: Int): String =
        PanelDraw.rect(0.0, 0.0, width, height, 20.0, PanelColor.middle(hue)) +
            Fonts.poppinsBold.textPath(title, 15.0, 27.0, 18.0)

    private fun statistics(body: Map<String, Any?>, hue: Int, assets: ImageAssets): String = buildString {
        val bpm = readList<BeatmapAnalysis>(body, "bpm_attr").map { it.bpm.toString().toDouble() }
        val length = readList<BeatmapAnalysis>(body, "length_attr").map { it.length.toDouble() }
        val combo = readList<BeatmapAnalysis>(body, "combo_attr").map { it.combo.toDouble() }
        val star = readList<BeatmapAnalysis>(body, "star_attr").map { it.star }
        val labels = listOf(
            PanelJSupport.labelJ8("object-score-beatsperminute.png", "BPM", bpm, 60.0, 300.0, "#A864A8", assets) { Numbers.floorParts(it, -3) },
            PanelJSupport.labelJ8("object-score-length.png", "Length", length, 30.0, 530.0, "#F06EA9", assets) {
                NumberParts("${it.toInt() / 60}:", (it.toInt() % 60).toString().padStart(2, '0'))
            },
            PanelJSupport.labelJ8("object-score-combo.png", "Combo", combo, 0.0, 3000.0, "#7CC576", assets) { Numbers.floorParts(it, -3) },
            PanelJSupport.labelJ8("object-score-overalldifficulty.png", "Star", star, 0.0, 9.0, "#e6ad59", assets) { Numbers.floorParts(it, 2) },
        )
        append(base("Main Statistics", 490.0, 390.0, hue))
        labels.forEachIndexed { index, label -> append(Svg.group(20.0, 45.0 + index * 85.0, label)) }
    }

    private fun attributes(
        attrs: List<Attribute>, mod: Boolean, hue: Int, assets: ImageAssets, count: Int = 0, ppSum: Double = 0.0,
    ): String = buildString {
        append(base(if (mod) "Mods" else "Ranks", 400.0, 390.0, hue))
        val columns = when {
            attrs.size <= 2 -> 1
            attrs.size <= 4 -> 2
            else -> 3
        }
        val width = 390.0 / columns - 10.0
        val values = if (!mod && attrs.firstOrNull()?.let { it.index == "FC" && it.mapCount <= 0 } == true) attrs.drop(1) else attrs
        val pie = PanelJSupport.pie(values, 200.0, 136.0, 95.0, 95.0, mod, assets, count / 200.0)
        if (mod) append(pie)
        if (mod && values.isEmpty()) {
            val label = J2LabelData("No Mod", "NM", "${Numbers.jsRound(ppSum).toLong()} PP", count.toString().padStart(3, '0'), count / 200.0, "#EEE", width)
            append(PanelJ2Components.labelJ4(label, 10.0, 250.0, hue))
        }
        values.take(6).forEachIndexed { index, attr ->
            val x = 10.0 + (index % columns) * (width + 10.0)
            val y = 250.0 + (index / columns) * 70.0
            val abbr = if (mod) attr.index else attr.index.replaceFirst("X", "SS")
            val title = if (mod) PanelJSupport.modName(abbr) else abbr
            val color = if (mod) Colors.getModColor(attr.index) else Colors.getRankColor(attr.index)
            val label = J2LabelData(title, abbr, "${Numbers.jsRound(attr.ppCount).toLong()} PP", attr.mapCount.toString().padStart(3, '0'), attr.percent, color, width)
            append(PanelJ2Components.labelJ4(label, x, y, hue))
        }
        if (!mod) append(pie)
    }

    private fun distribution(body: Map<String, Any?>, ranks: List<String>, hue: Int): String = buildString {
        val stars = PanelJSupport.fixedLength(readList<Double>(body, "star_arr"), 100, 0.0)
        val lengths = PanelJSupport.fixedLength(readList<Int>(body, "length_arr"), 100, 0).map { it.toDouble() }
        val rankColors = PanelJSupport.fixedLength(ranks, 100, "F").map { Colors.getRankColor(it) }
        val modColors = PanelJSupport.fixedLength(readList<List<String>>(body, "mods_arr"), 100, listOf("4K")).map {
            Colors.getModColor(it.firstOrNull()).let { color -> if (color == "none") "#DADADA" else color }
        }
        append(base("Bests Distribution", 820.0, 300.0, hue))
        append(Fonts.poppinsBold.textPath("#100", 810.0, 170.0, 14.0, "right baseline"))
        append(Fonts.poppinsBold.textPath("#50", 410.0, 170.0, 14.0, "center baseline"))
        append(Fonts.poppinsBold.textPath("#1", 10.0, 170.0, 14.0))
        append(PanelDraw.barChart(lengths, 0.0, 0.0, 11.0, 180.0, 798.0, 110.0, 3.0, 2.0, modColors, 60.0, 6.0, null, reverse = true))
        append(PanelDraw.barChart(stars, 0.0, 0.0, 11.0, 150.0, 798.0, 110.0, 3.0, 2.0, rankColors, 5.0, 6.0, null))
        append(Fonts.poppinsBold.textPath("Mods / Length", 804.0, 288.0, 12.0, "right baseline"))
        append(Fonts.poppinsBold.textPath("Ranks / Star Rating", 805.0, 22.0, 12.0, "right baseline"))
    }

    private fun ppChart(pp: List<Double>, hue: Int): String = buildString {
        val max = pp.maxOrNull() ?: 0.0
        val min = pp.minOrNull() ?: 0.0
        val average = Numbers.jsRound(pp.average()).toLong()
        append(base("PP", 490.0, 180.0, hue))
        append(Fonts.poppinsBold.textPath("#1", 35.0, 170.0, 14.0))
        append(Fonts.poppinsBold.textPath("#100", 257.5, 170.0, 14.0, "center baseline"))
        append(Fonts.poppinsBold.textPath("#200", 480.0, 170.0, 14.0, "right baseline"))
        append(Fonts.poppinsBold.textPath(Numbers.floor(max, 1, -1), 15.0, 48.0, 14.0))
        append(Fonts.poppinsBold.textPath(Numbers.floor((max + min) / 2, 1, -1), 15.0, 101.0, 14.0))
        append(Fonts.poppinsBold.textPath(Numbers.floor(min, 1, -1), 15.0, 154.0, 14.0))
        append(PanelDraw.lineChart(pp, 0.0, 0.0, 50.0, 155.0, 415.0, 115.0, "#fc2", strokeWidth = 4.0))
        append(Fonts.poppinsBold.textPath("Average: $average PP", 475.0, 27.0, 18.0, "right baseline"))
    }

    private fun timeChart(times: List<Double>, dist: List<Int>, pp: List<Double>, ranks: List<String>, hue: Int): String = buildString {
        val max = dist.maxOrNull() ?: 0
        val index = dist.lastIndexOf(max).coerceAtLeast(0)
        append(base("Time Distribution", 490.0, 190.0, hue))
        append(Fonts.poppinsBold.textPath("Max: ${max}x [${index * 3}-${(index + 1) * 3}]", 475.0, 27.0, 18.0, "right baseline"))
        for (i in 0..8) {
            append(Fonts.poppinsBold.textPath((i * 3).toString(), 13.0 + i * (460.0 / 8), 180.0, 14.0, "center baseline"))
        }
        val colors = listOf("#0075A9", "#00736D", "#007130", "#0D7D25", "#648C0C", "#B7AB00", "#AD6B00", "#A84200")
        append(PanelDraw.barChart(dist.map { it.toDouble() }, 0.0, 0.0, 15.0, 160.0, 460.0, 120.0, 4.0, 4.0, colors, floor = 2.0))
        append(PanelJ2Components.scatter(15.0, 40.0, 460.0, 120.0, 4.0, times, pp, ranks.map { Colors.getRankColor(it) }, 0.0, 24.0, pp.minOrNull() ?: 0.0, pp.maxOrNull() ?: 0.0))
    }

    @Suppress("UNCHECKED_CAST")
    private fun <T> readList(body: Map<String, Any?>, key: String): List<T> {
        return when (val value = body[key]) {
            null -> emptyList()
            is List<*> -> value as List<T>
            is Array<*> -> value.toList() as List<T>
            is IntArray -> value.toList() as List<T>
            else -> throw IllegalArgumentException("J2 字段 $key 类型不正确: ${value.javaClass.name}")
        }
    }
}
