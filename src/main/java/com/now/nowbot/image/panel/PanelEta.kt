package com.now.nowbot.image.panel

import com.now.nowbot.image.card.CardA3
import com.now.nowbot.image.component.profile.MascotAssets
import com.now.nowbot.image.draw.GradientColor
import com.now.nowbot.image.draw.ImageAssets
import com.now.nowbot.image.draw.Mods
import com.now.nowbot.image.draw.PanelDraw
import com.now.nowbot.image.draw.avatar
import com.now.nowbot.image.draw.mapBackground
import com.now.nowbot.image.font.FontFace
import com.now.nowbot.image.font.Fonts
import com.now.nowbot.image.font.TextPart
import com.now.nowbot.image.font.Typography.multipleTextPath
import com.now.nowbot.image.svg.Svg
import com.now.nowbot.image.svg.Svg.rect
import com.now.nowbot.image.util.ColorArray
import com.now.nowbot.image.util.Colors
import com.now.nowbot.image.util.GameModes
import com.now.nowbot.image.util.Numbers
import com.now.nowbot.image.util.Numbers.floor
import com.now.nowbot.image.util.PanelColor
import com.now.nowbot.image.util.Texts
import com.now.nowbot.image.util.TimeFormat
import com.now.nowbot.model.osu.Beatmapset
import com.now.nowbot.model.osu.Covers
import com.now.nowbot.model.osu.LazerMod
import com.now.nowbot.model.osu.LazerMod.Companion.toLazerMod
import com.now.nowbot.util.JacksonUtil
import kotlin.math.abs

private const val LEFT = "left baseline"
private const val CENTER = "center baseline"
private const val RIGHT = "right baseline"
private const val DARK = "#2A2226"
private const val BLUE = "#8DCFF4"
private const val GREEN = "#79C471"
private const val YELLOW = "#FEF668"
private const val PINK = "#ED6C9E"
private const val GRAY = "#A1A1A1"
private const val NAVY = "#5E8AC6"

private fun Map<*, *>.number(key: String) = this[key]?.toString()?.toDoubleOrNull() ?: 0.0
private fun rounded(value: Double) = if (value.isFinite()) Numbers.jsRound(value).toLong().toString() else value.toString()

internal class PanelEta(body: Map<String, Any?>, private val assets: ImageAssets) {
    private val data = JacksonUtil.mapper.convertValue(body, Map::class.java)
    private val score = requireNotNull(data["score"] as? Map<*, *>) { "Eta 缺少 score" }
    private val beatmap = requireNotNull(score["beatmap"] as? Map<*, *>) { "Eta 缺少 score.beatmap" }
    private val mapset = score["beatmapset"] as? Map<*, *> ?: emptyMap<String, Any>()
    private val user = data["user"] as? Map<*, *> ?: emptyMap<String, Any>()
    private val attr = data["attributes"] as? Map<*, *> ?: emptyMap<String, Any>()
    private val stats = score["statistics"] as? Map<*, *> ?: emptyMap<String, Any>()
    private val mode = GameModes.getGameMode(score["mode"])
    private val rank = score["legacy_rank"]?.toString() ?: "F"
    private val total = score.number(if (score["is_lazer"] == true) "total_score" else "legacy_total_score").toLong()
    private val accuracy = score.number("accuracy") * 100
    private val combo = score.number("max_combo").toInt()
    private val maxCombo = beatmap.number("max_combo").toInt()
    private val pp = score.number("pp")
    private val full = attr.number("full_pp")
    private val perfect = attr.number("perfect_pp")
    private val star = beatmap.number("difficulty_rating")
    private val difficulty = listOf(0.1, 2.0, 2.8, 4.0, 5.3, 6.5, 8.0).count { star >= it }
    private val name = user["username"]?.toString().orEmpty()
    private val mods = (score["mods"] as? List<*>).orEmpty().map {
        if (it is String) it.toLazerMod() else JacksonUtil.mapper.convertValue(it, LazerMod::class.java)
    }
    private val bold = Fonts.poppinsBold
    private val torus = Fonts.torus
    private val regular = Fonts.torusRegular
    private val request = run {
        val time = (score["ended_at"] ?: score["started_at"])?.toString()
        val stamp = TimeFormat.formatted(time).replaceInvalidTime()
        val delta = TimeFormat.difference(time).let { if (it == "-") "now" else it }
        "score time: $stamp ($delta) // request time: ${TimeFormat.nowTimestamp()}"
    }

    fun render(key: String): String = when (key) {
        "ETA1" -> frame("yf_bmp", rankBackground(), 15, 0.5, eta1())
        "ETA2" -> {
            val background = diffBackground()
            frame("Phira", background, 100, 0.6, eta2(background))
        }
        "ETA3" -> frame("PJSK", rankBackground(), 100, 0.3, eta3())
        "ETA4" -> {
            require(data["attributes"] != null) { "Eta4 缺少 attributes" }
            frame("Aloic", diffBackground(), 10, 0.5, eta4(), light = true)
        }
        else -> error("未知 Eta 面板: $key")
    }

    private fun frame(design: String, background: String?, blur: Int, opacity: Double, content: String, light: Boolean = false): String {
        val hue = (user["profile_hue"] as? Number)?.toInt() ?: 342
        val radius = if (light) 0.0 else 30.0
        val margin = if (light) 10 else 5
        val size = 100 + margin * 2
        val color = if (light) DARK else "#fff"
        val title = "powered by Yumubot v0.6.0 MY // the Myriads of Changes (Not from $design)"
        return buildString {
            append("""<svg xmlns="http://www.w3.org/2000/svg" width="1920" height="1080" viewBox="0 0 1920 1080">
                <defs><clipPath id="eta-bg">${rect(0.0, 0.0, 1920.0, 1080.0, radius)}</clipPath>
                <filter id="eta-blur" height="$size%" width="$size%" x="-$margin%" y="-$margin%" filterUnits="userSpaceOnUse">
                <feGaussianBlur in="userSpaceOnUse" stdDeviation="$blur" result="blur"/></filter></defs>""")
            if (design == "yf_bmp") append(rect(0.0, 0.0, 1920.0, 320.0, 20.0, PanelColor.base(hue)))
            append(rect(0.0, 0.0, 1920.0, 1080.0, radius, if (light) "#fff" else PanelColor.bottom(hue)))
            append("""<g filter="url(#eta-blur)" clip-path="url(#eta-bg)">""")
            append(Svg.image(0.0, 0.0, 1920.0, 1080.0, background.orEmpty(), opacity))
            append("</g>")
            append(content)
            append(torus.textPath(title, 20.0, 26.84, 24.0, LEFT, color))
            append(torus.textPath(request, 1900.0, 26.84, 24.0, RIGHT, color))
            append("</svg>")
        }
    }

    private fun String.replaceInvalidTime() = if (this == "-") "Invalid date" else this

    private fun cover(type: String): String {
        val urls = mapset["covers"] as? Map<*, *>
        val source = Beatmapset(
            beatmapsetID = mapset.number("id").toLong(), ranked = mapset.number("ranked").toInt().toByte(),
            covers = Covers(cover = urls?.get("cover")?.toString().orEmpty(), list2x = urls?.get("list@2x")?.toString().orEmpty()),
        )
        return assets.mapBackground(source, type).orEmpty()
    }

    private fun diffBackground() = assets.diffBackground(((beatmap["id"] ?: score["beatmap_id"]) as? Number)?.toLong() ?: 0L) ?: cover("cover")
    private fun rankBackground(passed: Boolean = score["passed"] != false) = assets.local(GameModes.rankBackgroundFile(rank, passed))
    private fun grade() = assets.local(GameModes.rankImageFile(rank)).orEmpty()
    private fun avatar(): String {
        val url = user["avatar_url"]?.toString()?.takeIf { it.startsWith("https://") || it.startsWith("http://") }
        return assets.avatar(url, (user["id"] as? Number)?.toLong()).orEmpty()
    }
    private fun mascot() = MascotAssets.transparentPath(MascotAssets.name(mode), assets).orEmpty()

    private fun clipped(id: String, shape: String, content: String) =
        """<defs><clipPath id="$id">$shape</clipPath></defs><g clip-path="url(#$id)">$content</g>"""

    private fun title(
        font: FontFace, size: Double, width: Double, x: Double, y: Double, color: String,
        secondary: String = color, measured: Double = size, totalWidth: Double = width,
    ): String {
        val title = mapset["title"]?.toString().orEmpty()
        val unicode = mapset["title_unicode"]?.toString().orEmpty()
        val second = if (Texts.isAscii(unicode)) font else Fonts.puHuiTi
        val text = font.cutStringTail(title, measured, width)
        val remaining = totalWidth - font.width(text, measured)
        val subtitle = if (title == unicode) "" else second.cutStringTail(unicode, 24.0, remaining)
        return multipleTextPath(listOf(TextPart("$text ", font, size, color), TextPart(subtitle, second, 24.0, secondary)), x, y, LEFT)
    }

    private data class Judge(val key: String, val label: String, val short: String, val color: String)

    private fun judges(): List<Judge> {
        val great = Judge("great", "Great", "GR", BLUE)
        val ok = Judge("ok", "Ok", "OK", GREEN)
        val meh = Judge("meh", "Meh", "MH", YELLOW)
        val miss = Judge("miss", "Miss", "MS", PINK)
        return when (mode) {
            "osu" -> listOf(great, ok, meh, miss)
            "taiko" -> listOf(great, ok, miss)
            "catch" -> listOf(great, Judge("large_tick_hit", "Large Droplet", "L", GREEN),
                Judge("small_tick_hit", "Small Droplet", "S", YELLOW), Judge("small_tick_miss", "Miss Droplet", "MD", GRAY), miss)
            "mania" -> listOf(Judge("perfect", "Perfect", "PF", BLUE), great.copy(color = YELLOW),
                Judge("good", "Good", "GD", GREEN), ok.copy(color = NAVY), meh.copy(color = GRAY), miss)
            else -> emptyList()
        }
    }

    private fun eta1() = buildString {
        append(Svg.group(40.0, 290.0, eta1Result()))
        append(Svg.group(40.0, 40.0, buildString {
            append(rect(0.0, 0.0, 1840.0, 210.0, 30.0, "#382e32", 0.5))
            append(clipped("cover", rect(0.0, 0.0, 300.0, 210.0, 30.0), Svg.image(0.0, 0.0, 300.0, 210.0, cover("list@2x"))))
            append(bold.textPath("GG4U.", 1760.0, 165.0, 24.0, RIGHT, "#666"))
            append(bold.textPath("b/${score["beatmap_id"]}   *${floor(star, 2)}", 1760.0, 85.0, 36.0, RIGHT, "#aaa"))
            val version = bold.cutStringTail(beatmap["version"], 48.0, 460.0)
            val info = listOf("bpm", "cs", "ar", "od", "hp").joinToString("") {
                "    ${it.uppercase()} ${floor(beatmap.number(it), if (it == "bpm") 2 else 1)}"
            }
            append(multipleTextPath(listOf(TextPart(version, bold, 48.0), TextPart(info, bold, 36.0, "#aaa")), 340.0, 165.0, LEFT))
            append(title(bold, 72.0, 1080.0, 340.0, 85.0, "#fff"))
        }))
        append(Svg.image(1520.0, 708.0, 242.0, 216.0, assets.local("object-hexagon.png").orEmpty(), 0.4))
        append(bold.textPath("Designed by yf_apng", 1880.0, 1035.0, 30.0, RIGHT, "#666"))
        append(Fonts.puHuiTi.textPath("基于抄袭制作\uFF0C完全不确保可用性", 1880.0, 985.0, 30.0, RIGHT, "#666"))
        append(bold.textPath("No Diagram Here", 1630.0, 830.0, 48.0, CENTER, "#666"))
        append(Svg.image(1360.0, 210.0, 560.0, 560.0, grade()))
    }

    private fun eta1Result() = buildString {
        append(rect(0.0, 0.0, 1320.0, 750.0, 30.0, "#382e32", 0.5))
        append(clipped("mascot", rect(0.0, 0.0, 1320.0, 750.0, 30.0), Svg.image(-650.0, 0.0, 1822.0, 750.0, mascot())))
        append("""<g transform="translate(290 20)" opacity="0.5">""")
        append(rect(0.0, 0.0, 370.0, 290.0, 20.0, "#382e32"))
        append(bold.textPath("PLAYER 01", 24.0, 48.0, 30.0))
        append(bold.textPath(name.ifEmpty { "Unknown" }, 185.0, 265.0, 30.0, CENTER))
        append(Svg.image(100.0, 60.0, 170.0, 170.0, avatar()))
        append("</g>")
        val (status, color) = when {
            mods.any { it.acronym == "NF" } || score["rank"] == "F" -> "PLAYED" to PINK
            score["perfect"] == true || mode == "taiko" && score["rank"]?.toString() in listOf("X", "XH") -> "PERFECT" to YELLOW
            (stats["count_miss"] as? Number)?.toDouble() == 0.0 -> "NOMISS" to GREEN
            else -> "CLEAR" to BLUE
        }
        val compare = if (full - pp > 0 && full - pp < 2) "${rounded(perfect)} SS" else "${rounded(full)} FC"
        append(bold.get2SizeTextPath("/ ", compare, 24.0, 36.0, 1290.0, 720.0, RIGHT, color))
        append(bold.textPath(rounded(pp), 1290.0, 676.0, 90.0, RIGHT, color))
        append(bold.textPath(status, 1290.0, 582.0, 60.0, RIGHT, color))
        val sc = Numbers.floorParts(total, -4)
        val acc = Numbers.roundParts(accuracy, 2)
        append(bold.get2SizeTextPath(sc.integer, sc.decimal, 60.0, 48.0, 1290.0, 474.0, RIGHT))
        append(bold.get2SizeTextPath(acc.integer, acc.decimal + "%", 60.0, 48.0, 1290.0, 384.0, RIGHT))
        append(bold.get2SizeTextPath("/ ", maxCombo, 24.0, 30.0, 1290.0, 332.0, RIGHT, "#aaa"))
        append(bold.get2SizeTextPath(combo, "x", 60.0, 48.0, 1290.0, 294.0, RIGHT))
        append(rect(794.0, 24.0, 6.0, 180.0, 3.0, "#666", 0.5))
        append(rect(690.0, 224.0, 600.0, 6.0, 3.0, "#666", 0.5))
        append(rect(690.0, 504.0, 600.0, 6.0, 3.0, "#666", 0.5))
        judges().forEachIndexed { i, judge ->
            val row = when (mode) {
                "mania" -> i / 2
                "catch" -> (i + 1) / 2
                else -> i.coerceAtMost(2)
            }
            val right = mode == "mania" && i % 2 == 1 || judge.key == "miss" && mode != "taiko"
            val leftValue = when (mode) {
                "mania" -> i % 2 == 0
                "catch" -> i % 2 == 1
                "osu" -> i == 2
                else -> false
            }
            val y = 66.0 + 64 * row
            append(bold.textPath(judge.short, if (right) 1110.0 else 870.0, y, 48.0, CENTER, judge.color))
            append(bold.textPath(stats[judge.key], if (leftValue) 1050.0 else 1290.0, y, 48.0, RIGHT))
        }
        for ((label, y) in listOf("JUD." to 52, "COMBO" to 282, "ACC." to 372, "SCORE" to 462, "STATUS" to 572, "PP" to 632)) {
            append(bold.textPath(label, 700.0, y.toDouble(), 30.0))
        }
    }

    private fun eta2(background: String) = buildString {
        append(clipped("avatar", Svg.circle(1816.0, 124.0, 64.0, "#fff"), Svg.image(1752.0, 60.0, 128.0, 128.0, avatar())))
        append(torus.textPath("${rounded(user.number("pp"))} PP", 1720.0, 148.0, 36.0, RIGHT, "#aaa"))
        append(torus.textPath(name.ifEmpty { "Unknown" }, 1720.0, 104.0, 48.0, RIGHT))
        append(Svg.group(330.0, 225.0, eta2Result()))
        append(clipped("cover", rect(330.0, 225.0, 260.0, 630.0, 40.0), Svg.image(330.0, 225.0, 260.0, 630.0, background, 0.7)))
        val index = listOf("--", "EZ", "NM", "HD", "IN", "AT", "SP", "SP+")[difficulty]
        append(torus.textPath("$index SR. ${floor(star, 2)}", 350.0, 834.0, 40.0))
    }

    private fun eta2Result() = buildString {
        append(rect(0.0, 0.0, 1260.0, 630.0, 40.0, "#382e32"))
        append(clipped("rank", rect(0.0, 0.0, 1260.0, 630.0, 40.0), Svg.image(0.0, 0.0, 1260.0, 630.0, rankBackground(true).orEmpty(), 0.2)))
        val ratio = if (pp == 0.0) "0" else rounded(pp / perfect * 100)
        append(torus.textPath("PP", 910.0, 435.0, 30.0, LEFT, "#aaa"))
        append(torus.get2SizeTextPath(rounded(pp), " / ${rounded(perfect)} ($ratio%)", 48.0, 30.0, 910.0, 485.0, LEFT))
        append(torus.textPath("Combo", 910.0, 335.0, 30.0, LEFT, "#aaa"))
        append(torus.get2SizeTextPath(combo, " / $maxCombo", 48.0, 30.0, 910.0, 385.0, LEFT))
        val judgements = judges()
        judgements.forEachIndexed { i, judge ->
            val column = if (mode == "mania") i % 2 else i / 3
            val row = if (mode == "mania") i / 2 else if (column == 1) i - judgements.size + 3 else i
            val x = 310.0 + column * 300
            val y = 335.0 + row * 100
            append(torus.textPath(judge.label, x, y, 30.0, LEFT, "#aaa"))
            append(torus.textPath(stats[judge.key], x, y + 50, 48.0))
        }
        append(Mods.drawLazerMods(mods, 1220.0, 529.0, 70.0, 470.0, "left", 6.0, assets = assets).svg)
        append(torus.textPath(GameModes.getGameMode(mode, 2), 310.0, 280.0, 36.0))
        val sc = Numbers.floorParts(total, -4, 1)
        append(multipleTextPath(listOf(
            TextPart(sc.integer, torus, 96.0), TextPart(sc.decimal + " ", torus, 72.0),
            TextPart(floor(accuracy, 2), torus, 60.0, "#aaa"), TextPart("% ($rank)", torus, 48.0, "#aaa"),
        ), 310.0, 220.0, LEFT))
        append(title(torus, 60.0, 940.0, 310.0, 85.0, "#fff", "#aaa"))
    }

    private fun eta3() = buildString {
        append("""<g clip-path="url(#eta-bg)">""")
        append(Svg.image(460.0, 290.0, 1920.0, 790.0, mascot()))
        append("</g>")
        append(bold.textPath("RESULT", 0.0, 250.0, 300.0, LEFT, "#fff", 0.1))
        for (row in 0..2) append(rect(213.0, 728.0 + row * 130, 380.0, 58.0, 20.0, "#46393F", 0.5))
        append(rect(640.0, 860.0, 360.0, 186.0, 20.0, "#46393F", 0.5))
        judges().forEachIndexed { i, judge ->
            if (mode == "mania" && judge.key == "meh") return@forEachIndexed
            val y = if (judge.key == "miss" && mode != "osu") 1030.0 else 770.0 + i * 65
            if (mode == "mania" && judge.key == "ok") {
                append(multipleTextPath(listOf(TextPart("OK&", bold, 40.0, NAVY), TextPart("MEH", bold, 40.0, GRAY)), 235.0, y, LEFT))
                append(padded((stats.number("ok") + stats.number("meh")).toInt(), 560.0, y, 40.0))
            } else {
                val color = when {
                    mode == "mania" && judge.key == "great" -> GREEN
                    mode == "mania" && judge.key == "good" -> YELLOW
                    else -> judge.color
                }
                append(bold.textPath(judge.label.uppercase().replace("DROPLET", "D."), 235.0, y, 40.0, LEFT, color))
                append(padded(stats[judge.key] ?: 0, 560.0, y, 40.0))
            }
        }
        append(eta3Performance())
        append(padded(combo, 960.0, 1016.0, 36.0))
        append(bold.get2SizeTextPath("/ ", rounded(perfect), 30.0, 36.0, 1000.0, 826.0, RIGHT))
        append(padded(rounded(pp), 1000.0, 784.0, 72.0))
        append(multipleTextPath(listOf(TextPart(floor(accuracy, 2), bold, 48.0), TextPart("%", bold, 30.0)), 1000.0, 576.0, RIGHT))
        append(padded(total, 1000.0, 500.0, 120.0, 8, "#F06B87"))
        append(Mods.drawLazerMods(mods, 1000.0, 620.0, 70.0, 1000.0, "right", 6.0, assets = assets).svg)
        append(bold.textPath("SCORE", 360.0, 484.0, 72.0, RIGHT))
        append(bold.textPath("ACC.", 360.0, 572.0, 48.0, RIGHT))
        append(bold.textPath("PP.", 650.0, 772.0, 40.0))
        append(bold.textPath("COMBO", 670.0, 1016.0, 36.0))
        append(Svg.group(180.0, 40.0, eta3Header()))
    }

    private fun padded(value: Any, x: Double, y: Double, size: Double, digits: Int = 4, color: String = "#fff"): String {
        val text = value.toString()
        val zeros = "0".repeat((digits - text.length).coerceAtLeast(0))
        return multipleTextPath(listOf(TextPart(zeros, bold, size, "#aaa"), TextPart(text, bold, size, color)), x, y, RIGHT)
    }

    private fun ppParts() = when (mode) {
        "osu" -> listOf("AIM" to attr.number("pp_aim"), "SPD" to attr.number("pp_speed"), "ACC" to attr.number("pp_accuracy"))
        "taiko" -> listOf("DIFF" to attr.number("pp_difficulty"), "ACC" to attr.number("pp_accuracy"))
        "mania" -> listOf("DIFF" to attr.number("pp_difficulty"))
        else -> emptyList()
    }

    private fun eta3Performance() = buildString {
        val parts = ppParts()
        val sum = parts.sumOf { it.second }
        append(PanelDraw.linearGradientRect(670.0, 915.0, 290.0, 40.0, 20.0, ColorArray.yellow))
        if (sum > 0 && parts.size > 1) {
            val green = Numbers.jsRound(parts.dropLast(1).sumOf { it.second } / sum * 290)
            append(PanelDraw.linearGradientRect(670.0, 915.0, green, 40.0, 20.0, ColorArray.lightGreen))
            if (parts.size == 3) {
                val cyan = Numbers.jsRound(parts.first().second / sum * 290)
                append(PanelDraw.linearGradientRect(670.0, 915.0, cyan, 40.0, 20.0, ColorArray.cyan))
            }
        }
        parts.forEachIndexed { i, (title, value) ->
            val (x, anchor, color) = when {
                i == parts.lastIndex -> Triple(960.0, RIGHT, YELLOW)
                i == 0 -> Triple(670.0, LEFT, if (mode == "osu") BLUE else GREEN)
                else -> Triple(815.0, CENTER, GREEN)
            }
            append(bold.textPath(rounded(value), x.coerceIn(690.0, 940.0), 947.0, 30.0, anchor))
            append(bold.textPath(title, x, 904.0, 30.0, anchor, color))
        }
    }

    private fun eta3Header() = buildString {
        val srColor = Colors.getStarRatingColor(star)
        append(rect(0.0, 0.0, 1560.0, 180.0, 40.0, "#fff", 0.6))
        append(rect(200.0, 100.0, 380.0, 55.0, 10.0, srColor))
        append(rect(20.0, 15.0, 150.0, 150.0, 20.0, srColor))
        append(rect(1385.0, 0.0, 120.0, 180.0, 0.0, DARK))
        append(rect(833.0, 77.0, 530.0, 30.0, 15.0, DARK))
        append(rect(390.0, 100.0, 190.0, 55.0, 10.0, DARK))
        append(clipped("cover", rect(25.0, 20.0, 140.0, 140.0, 15.0), Svg.image(25.0, 20.0, 140.0, 140.0, cover("list@2x"))))
        val gradient = PanelDraw.gradientRect(833.0, 77.0, 530.0, 30.0, 15.0, listOf(
            GradientColor("0%", "#9922EE"), GradientColor("55%", "#7FCEF4"), GradientColor("70%", "#7FC269"),
            GradientColor("85%", "#F7B551"), GradientColor("100%", "#FFFF00"),
        ))
        append(clipped("progress", rect(833.0, 77.0, progressWidth(), 30.0, 15.0), gradient))
        append(Svg.image(1365.0, 0.0, 160.0, 160.0, grade()))
        append(multipleTextPath(listOf(TextPart("樂曲", Fonts.puHuiTi), TextPart("SR. ", bold), TextPart(floor(star, 2), bold, 36.0)), 485.0, 140.0))
        val index = listOf("NEW", "EASY", "NORMAL", "HARD", "INSANE", "EXPERT", "APPEND", "APPEND+")[difficulty]
        append(bold.textPath(index, 295.0, 140.0, 36.0, CENTER))
        append(title(bold, 48.0, 530.0, 200.0, 70.0, DARK, measured = 60.0, totalWidth = 750.0))
        "CBAS".forEachIndexed { i, label ->
            val x = 1070.0 + 80 * i
            append(rect(x - 3, 72.0, 6.0, 40.0, 3.0))
            append(bold.textPath(label, x, 54.0, 24.0, CENTER))
        }
        append(bold.textPath("SCORERANK", 1445.0, 165.0, 14.0, CENTER, Colors.getRankColor(rank)))
    }

    private fun progressWidth() = when (rank) {
        "XH", "X" -> 530.0
        "SH", "S" -> 477 + Numbers.normalize(accuracy, 100.0, 95.0, 53.0)
        "A" -> 397 + Numbers.normalize(accuracy, 95.0, 90.0, 80.0)
        "B" -> 317 + Numbers.normalize(accuracy, 90.0, 80.0, 80.0)
        "C" -> 237 + Numbers.normalize(accuracy, 80.0, 70.0, 80.0)
        "F" -> Numbers.normalize(accuracy, 100.0, 0.0, 40.0)
        else -> Numbers.normalize(accuracy, 70.0, 0.0, 237.0)
    }

    private fun eta4() = buildString {
        append(eta4Result())
        ppParts().forEachIndexed { i, (label, value) ->
            val x = 1200.0 + 250 * i
            val title = when {
                label == "SPD" -> "SPEED"
                mode == "osu" && label == "ACC" -> "ACCURACY"
                else -> label
            }
            append(bold.textPath(rounded(value).padStart(4, '0'), x, 356.0, 30.0, LEFT, DARK))
            append(regular.textPath("$title PP", x, 326.0, 24.0, LEFT, DARK))
        }
        append(rect(1200.0, 300.0, 660.0, 1.0, 0.0, DARK))
        append(bold.get2SizeTextPath(rounded(pp), " PP", 168.0, 128.0, 1560.0, 225.0, CENTER, "#EA68A2"))
        append(bold.textPath("Details", 1200.0, 300.0, 40.0, LEFT, DARK))
        append(Svg.image(420.0, 60.0, 160.0, 160.0, avatar()))
        append(regular.textPath("${rounded(full)} PP", 518.0, 300.0, 40.0, LEFT, DARK))
        val achieved = TimeFormat.formatted(score["ended_at"]?.toString())
            .removeSuffix(" +8").replaceFirst(" ", "         ").replaceInvalidTime().replace('-', '/')
        append(bold.textPath(achieved, 660.0, 205.0, 24.0, LEFT, DARK))
        append(bold.textPath(name, 660.0, 140.0, 60.0, LEFT, DARK))
        append(rect(660.0, 86.0, 400.0, 1.0, 0.0, DARK))
        append(rect(660.0, 180.0, 400.0, 1.0, 0.0, DARK))
        append(rect(420.0, 300.0, 660.0, 1.0, 0.0, DARK))
        append(bold.textPath("Player Name", 660.0, 84.0, 24.0, LEFT, DARK))
        append(bold.textPath("Achieved Time", 660.0, 178.0, 24.0, LEFT, DARK))
        append(bold.textPath("IFFC", 420.0, 300.0, 40.0, LEFT, DARK))
        append(eta4Map())
    }

    private fun eta4Result() = buildString {
        val columns = if (mode == "osu" || mode == "taiko") 2 else 3
        judges().forEachIndexed { i, judge ->
            val x = 420.0 + (i % columns) * 300
            val y = 440.0 + (i / columns) * 150
            val label = judge.label.uppercase()
            // Eta4 的 mania 后四格依次读取 ok, meh, miss, miss.
            val key = if (mode == "mania") listOf("perfect", "great", "ok", "meh", "miss", "miss")[i] else judge.key
            append(rect(x, y, bold.width(label, 30.0) + 40, 40.0, 20.0, judge.color))
            append(bold.textPath(label, x + 20, y + 30, 30.0))
            append(bold.textPath(stats[key], x + 2, y + 98, 60.0, LEFT, "#1C1719"))
            append(bold.textPath(stats[key], x, y + 96, 60.0))
        }
        val ratio = rounded(combo.toDouble() / maxCombo * 100)
        append(bold.get2SizeTextPath(combo, "x / ${maxCombo}x [$ratio%]", 72.0, 48.0, 420.0, 1000.0, LEFT, DARK))
        val acc = Numbers.roundParts(accuracy, 2)
        append(bold.get2SizeTextPath(acc.integer, acc.decimal + "%", 72.0, 60.0, 420.0, 828.0, LEFT, DARK))
        append(Mods.drawLazerMods(mods, 1770.0, 924.0, 70.0, 530.0, "right", 6.0, assets = assets).svg)
        val sc = Numbers.floorParts(total, -4, 1)
        append(bold.get2SizeTextPath(sc.integer, sc.decimal, 72.0, 60.0, 1600.0, 785.0, CENTER, DARK))
        append(rect(1200.0, 300.0, 660.0, 1.0, 0.0, DARK))
        append(regular.textPath("Accuracy", 420.0, 750.0, 40.0, LEFT, DARK))
        append(regular.textPath("Combo", 420.0, 918.0, 40.0, LEFT, DARK))
        append(bold.textPath("Enabled Modifiers:", 1380.0, 900.0, 40.0, LEFT, DARK))
        append(Svg.image(1420.0, 400.0, 360.0, 360.0, grade()))
    }

    private fun eta4Map() = buildString {
        append(rect(0.0, 0.0, 360.0, 1920.0, 0.0, "#EEE"))
        val owners = mapset["owners"] as? List<*>
        val mapper = if (owners.isNullOrEmpty()) mapset["creator"] else owners.joinToString(", ") {
            (it as? Map<*, *>)?.get("username")?.toString().orEmpty()
        }
        val values = listOf(mapset["title"], mapset["artist"], mapper, beatmap["version"])
        listOf("Title", "Artist", "Mapper", "Difficulty", "Map Infos").forEachIndexed { i, label ->
            val y = if (i == 0) 78.0 else 98.0 + i * 60
            append(rect(60.0, y + 2, 240.0, 1.0, 0.0, DARK))
            append(bold.textPath(label, 60.0, y, 30.0, LEFT, DARK))
            if (i < values.size) append(regular.textPath(regular.cutStringTail(values[i], 24.0, 260.0), 60.0, y + 22, 24.0, LEFT, DARK))
        }
        val difficultyName = GameModes.getDifficultyIndex(beatmap["version"]?.toString(), star, GameModes.rulesetId(mode), mods)
        append(regular.textPath("Star Rating", 60.0, 382.0, 30.0, LEFT, DARK))
        append(regular.get2SizeTextPath(floor(star, 2), " / $difficultyName", 40.0, 24.0, 60.0, 420.0, LEFT, DARK))
        append(regular.textPath("Bid", 60.0, 492.0, 20.0, LEFT, DARK))
        append(regular.textPath(score["beatmap_id"] ?: 0, 60.0, 510.0, 20.0, LEFT, DARK))
        val length = beatmap.number("total_length")
        listOf("BPM", "Length", "CS", "AR", "OD", "HP").forEachIndexed { i, label ->
            val key = label.lowercase()
            val x = 60.0 + i % 2 * 150
            val y = 570.0 + i / 2 * 60
            val stat = beatmap.number(key)
            val original = (attr[key] as? Number)?.toDouble() ?: stat
            val text = when (label) {
                "BPM" -> floor(stat)
                "Length" -> "${length.toInt() / 60}:${rounded(length % 60).padStart(2, '0')}"
                else -> floor(stat, 1) + if (abs(original - stat) > 0.1) " [${floor(original, 1)}]" else ""
            }
            append(regular.textPath(label, x, y, 20.0, LEFT, DARK))
            append(regular.textPath(text, x, y + 30, 32.0, LEFT, DARK))
        }
        val ranked = beatmap.number("ranked").toInt()
        val status = CardA3.mapStatusName(ranked).uppercase()
        append(rect(60.0, 900.0, bold.width(status, 24.0) + 20, 50.0, 25.0, CardA3.mapStatusColor(ranked)))
        append(bold.textPath(status, 70.0, 932.0, 24.0, LEFT, if (ranked == -2) "#fff" else DARK))
        append(regular.textPath(GameModes.getGameMode(mode, 2), 60.0, 1036.0, 24.0, LEFT, DARK))
    }
}
