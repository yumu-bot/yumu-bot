package com.now.nowbot.image.panel

import com.now.nowbot.image.card.CardA1
import com.now.nowbot.image.component.E1Component
import com.now.nowbot.image.component.E3Component
import com.now.nowbot.image.component.E4Component
import com.now.nowbot.image.component.E5StatsComponent
import com.now.nowbot.image.component.E6Component
import com.now.nowbot.image.component.PerformanceValues
import com.now.nowbot.image.component.e6.E6Components
import com.now.nowbot.image.component.e7.E11Data
import com.now.nowbot.image.component.e7.E2Data
import com.now.nowbot.image.component.e7.E7Components
import com.now.nowbot.image.component.e7.E8Data
import com.now.nowbot.image.draw.ImageAssets
import com.now.nowbot.image.draw.Templates
import com.now.nowbot.image.draw.mapBackground
import com.now.nowbot.image.svg.Svg
import com.now.nowbot.image.util.GameModes
import com.now.nowbot.image.util.TimeFormat
import com.now.nowbot.model.enums.OsuMode
import com.now.nowbot.model.enums.OsuMode.Companion.toOsuMode
import com.now.nowbot.model.osu.Beatmap
import com.now.nowbot.model.osu.Beatmapset
import com.now.nowbot.model.osu.LazerMod
import com.now.nowbot.model.osu.LazerMod.Companion.toLazerMod
import com.now.nowbot.model.osu.NanoUser
import com.now.nowbot.service.messageServiceImpl.MapStatisticsService.Expected
import com.now.nowbot.util.JacksonUtil

object PanelE6 {
    private const val MARK_BANNER = "<g style=\"clip-path: url(#clippath-PE-BR);\">"
    private const val MARK_BACKGROUND = "<g filter=\"url(#blur-PE-BG)\" style=\"clip-path: url(#clippath-PE-BG);\">"

    fun render(body: Map<String, Any?>, assets: ImageAssets): String {
        val beatmap = readBeatmap(body["beatmap"])
        val set = beatmap.beatmapset ?: Beatmapset()
        val input = LegacyPanelUser(body["user"])
        val expected = readExpected(body["expected"], beatmap.mode)
        val ruleset = expected.mode.safeModeValue.toInt()
        val original = when (val value = body["original"]) {
            is Beatmap.BeatmapDetails -> value.toMap()
            is Map<*, *> -> value.entries.mapNotNull { (key, item) -> item?.let { key.toString() to it } }.toMap()
            else -> emptyMap()
        }
        val density = legacyCounts(body["density"])
        val pp = body["pp"]?.let { JacksonUtil.mapper.convertValue(it, DoubleArray::class.java) } ?: doubleArrayOf()
        val performance = readPerformance(body["attributes"], beatmap.mode.safeModeValue.toInt(), pp)
        val rank = approximateRank(expected)
        val background = assets.local(GameModes.rankBackgroundFile(rank, true))
        val banner = assets.mapBackground(beatmap, "cover")
        val time = set.rankedDate?.let { "ranked time: ${TimeFormat.formatted(it)} (${TimeFormat.difference(it)})" }
            ?: "updated time: ${TimeFormat.formatted(beatmap.lastUpdated)} (${TimeFormat.difference(beatmap.lastUpdated)})"
        val panelName = PanelBatchSupport.panelName("Map Statistics (!ymm)", "M", "$time // request time: ${TimeFormat.nowTimestamp()}")
        var svg = Svg.setText(Templates.read("Panel_E.svg"), panelName, "<g id=\"Index\">")
        val cardA1Data = CardA1.factory(input.user, null, assets, input.card)
        val cardA1 = CardA1.render(if (input.qq != null) cardA1Data.copy(right1 = "QQ: ${input.qq}") else cardA1Data, assets)
        svg = Svg.setText(svg, Svg.group(40.0, 40.0, cardA1), "<g id=\"Card_A1\">")
        svg = Svg.setTexts(svg, listOf(
            Svg.group(40.0, 330.0, E1Component.render(beatmap, ruleset, emptyList(), originalStar = 0.0)),
            Svg.group(40.0, 500.0, E7Components.e2(E2Data(density, beatmap, rank))),
            Svg.group(40.0, 770.0, E3Component.render(beatmap, ruleset, original, assets, showIndex = false)),
            Svg.group(550.0, 330.0, E4Component.render(beatmap, assets)),
            Svg.group(1280.0, 330.0, E5StatsComponent.render(set.favouriteCount, set.playCount, assets)),
            Svg.group(550.0, 880.0, E6Component.render(withOwnerNames(beatmap), set, banner)),
            Svg.group(1390.0, 330.0, E6Components.performance(beatmap, expected.combo, performance)),
            Svg.group(1390.0, 500.0, E7Components.e8(E8Data(expected.mods), assets)),
            Svg.group(1390.0, 600.0, E6Components.accuracy(expected.accuracy ?: 0.0, expected.combo, beatmap.maxCombo ?: 0)),
            Svg.group(1390.0, 770.0, E6Components.graph(pp, expected.misses)),
            Svg.group(550.0, 290.0, E7Components.e11(E11Data(banner), assets)),
        ), "<g id=\"Card_E1\">")
        svg = Svg.setText(svg, background?.let { Svg.image(0.0, 0.0, 1920.0, 1080.0, it, 0.6) }, MARK_BACKGROUND)
        return Svg.setText(svg, banner?.let { Svg.image(0.0, 0.0, 1920.0, 320.0, it, 0.7) }, MARK_BANNER)
    }

    private fun readBeatmap(value: Any?): Beatmap = when (value) {
        is Beatmap -> value
        is Map<*, *> -> JacksonUtil.mapper.convertValue(value, Beatmap::class.java).also {
            if (value["retries"] != null || value["fails"] != null) {
                it.failTimes = Beatmap.FailTimesData(legacyCounts(value["retries"]), legacyCounts(value["fails"]))
            }
        }
        else -> throw IllegalArgumentException("E6 需要 beatmap")
    }

    private fun withOwnerNames(beatmap: Beatmap): Beatmap {
        val owners = beatmap.owners ?: return beatmap
        if (owners.none { it.username.isEmpty() }) return beatmap
        return beatmap.copy(owners = owners.map { owner ->
            if (owner.username.isNotEmpty()) owner else NanoUser(owner.userID, "U${owner.userID.takeIf { it != 0L } ?: "?"}")
        })
    }

    private data class Prediction(
        val mode: OsuMode, val accuracy: Double?, val combo: Int, val mods: List<LazerMod>,
        val miss: Int, val misses: Int,
    )

    private fun readExpected(value: Any?, fallback: OsuMode): Prediction {
        // E6 uses miss for the rank but misses for the graph.
        if (value is Expected) return Prediction(value.mode, value.accuracy, value.combo, value.mods, 0, value.misses)
        val data = value as? Map<*, *> ?: emptyMap<Any, Any>()
        val mode = when (val raw = data["mode"]) {
            is OsuMode -> raw
            else -> raw?.toString().toOsuMode(fallback)
        }
        val mods = when (val raw = data["mods"]) {
            is List<*> -> raw
            is Array<*> -> raw.toList()
            else -> emptyList<Any>()
        }.mapNotNull { mod ->
            when (mod) {
                null -> null
                is LazerMod -> mod
                is String -> mod.toLazerMod()
                else -> JacksonUtil.mapper.convertValue(mod, LazerMod::class.java)
            }
        }
        return Prediction(mode, (data["accuracy"] as? Number)?.toDouble(), (data["combo"] as? Number)?.toInt() ?: 0, mods,
            (data["miss"] as? Number)?.toInt() ?: 0, (data["misses"] as? Number)?.toInt() ?: 0)
    }

    private fun readPerformance(value: Any?, ruleset: Int, pp: DoubleArray): PerformanceValues {
        val attributes = when (value) {
            is PerformanceValues -> value
            is Map<*, *> -> {
                fun number(key: String) = (value[key] as? Number)?.toDouble() ?: 0.0
                PerformanceValues(
                    pp = number("pp"), aimPp = number("pp_aim"), speedPp = number("pp_speed"),
                    accuracyPp = number("pp_accuracy"), flashlightPp = number("pp_flashlight"), difficultyPp = number("pp_difficulty"),
                )
            }
            else -> PerformanceValues.from(value, ruleset)
        }
        return attributes.copy(fullPp = pp.getOrElse(0) { 0.0 }, perfectPp = pp.getOrElse(1) { 0.0 })
    }

    private fun approximateRank(expected: Prediction): String {
        val accuracy = expected.accuracy ?: 1.0
        val mode = expected.mode.safeModeValue.toInt()
        val thresholds = when (mode) {
            0 -> listOf(0.9317, 0.8333, 0.75, 0.6)
            1 -> listOf(0.95, 0.90, 0.80, 0.60)
            2 -> listOf(0.98, 0.94, 0.90, 0.85)
            else -> listOf(0.95, 0.90, 0.80, 0.70)
        }
        val index = thresholds.indexOfFirst { if (mode == 2) accuracy > it else accuracy >= it }
        val rank = when {
            accuracy == 1.0 -> "X"
            index < 0 -> "D"
            mode <= 1 && expected.miss > 0 -> "ABCC"[index].toString()
            else -> "SABC"[index].toString()
        }
        val silver = expected.mods.any { it.acronym in listOf("HD", "FI", "FL", "BL") }
        return if (silver && (rank == "X" || rank == "S")) rank + "H" else rank
    }
}
