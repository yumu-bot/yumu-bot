package com.now.nowbot.image.panel

import com.now.nowbot.image.card.CardA1
import com.now.nowbot.image.component.LabelE5
import com.now.nowbot.image.component.LabelE5Data
import com.now.nowbot.image.component.LabelSpec
import com.now.nowbot.image.component.j2.J2LabelData
import com.now.nowbot.image.component.j2.PanelJ2Components
import com.now.nowbot.image.component.profile.CardD2
import com.now.nowbot.image.component.profile.CardD2Data
import com.now.nowbot.image.draw.ImageAssets
import com.now.nowbot.image.draw.PanelDraw
import com.now.nowbot.image.draw.RemoteImageSource
import com.now.nowbot.image.draw.RenderReport
import com.now.nowbot.image.draw.avatar
import com.now.nowbot.image.draw.randomBanner
import com.now.nowbot.image.font.Fonts
import com.now.nowbot.image.maimai.maiImageAssets
import com.now.nowbot.image.resource.RenderResourceLease
import com.now.nowbot.image.scorelist.ScoreListImages
import com.now.nowbot.image.svg.Svg
import com.now.nowbot.image.userlist.UserListCards
import com.now.nowbot.image.util.ColorArray
import com.now.nowbot.image.util.ColorInterpolator
import com.now.nowbot.image.util.Colors
import com.now.nowbot.image.util.GameModes
import com.now.nowbot.image.util.Numbers
import com.now.nowbot.image.util.PanelColor
import com.now.nowbot.image.util.Texts
import com.now.nowbot.image.util.TimeFormat
import com.now.nowbot.model.enums.OsuGenre
import com.now.nowbot.model.enums.OsuLanguage
import com.now.nowbot.model.osu.ActivityEvent
import com.now.nowbot.model.osu.OsuUser
import com.now.nowbot.service.messageServiceImpl.GuestDifficultyService.GuestDifficultyOwner
import com.now.nowbot.service.messageServiceImpl.IMapperService.MostPopularBeatmapset
import com.now.nowbot.service.messageServiceImpl.IMapperService.RecentlyRankedBeatmapset
import kotlin.math.min

data class M2RenderResult(val svg: String, val report: RenderReport)

object PanelM2 {
    private val ratingColor = ColorInterpolator(
        listOf(1.0, 3.5, 6.0, 6.5, 7.0, 7.5, 8.0, 8.5, 9.0, 9.3, 9.6),
        listOf("#000000", "#18158e", "#6563de", "#c645b8", "#ff4e6f", "#ff6868", "#f6f05c", "#7cff4f", "#4ffffd", "#4fc0ff", "#4290fb"),
        minBound = 1.0, minColor = "#000",
    )
    private val categories = listOf(
        "#AAA", "#EC6841", "#F19149", "#F7B551", "#FFF45C", "#B3D465", "#7FC269", "#31B16C",
        "#12B4B1", "#00B7EE", "#1456EB", "#1D39EB", "#7E30E1", "#EA68A2",
    )
    private val languageAbbr = listOf("unspecified", "en", "ja", "zh", "inst", "ko", "fr", "de", "sw", "es", "it", "ru", "pl", "other")

    fun toSvg(body: Map<String, Any?>, lease: RenderResourceLease, remote: RemoteImageSource? = null): String =
        render(body, lease, remote).svg

    fun render(body: Map<String, Any?>, lease: RenderResourceLease, remote: RemoteImageSource? = null): M2RenderResult {
        val report = RenderReport()
        val assets = maiImageAssets(lease, remote, report)
        return M2RenderResult(render(body, assets, report), report)
    }

    fun render(body: Map<String, Any?>, assets: ImageAssets, report: RenderReport = RenderReport()): String {
        val user = body["user"] as? OsuUser ?: throw IllegalArgumentException("M2 需要 user")
        val popular = readList<MostPopularBeatmapset>(body, "most_popular_beatmapset").take(6)
        val recentRanked = readList<RecentlyRankedBeatmapset>(body, "most_recent_ranked_beatmapset").take(6)
        val guests = readList<GuestDifficultyOwner>(body, "guest_owners").take(7)
        val activities = readList<ActivityEvent>(body, "recent_activity").take(10)
        val associated = readList<Long>(body, "associated_bids").toSet()
        val hue = user.profileHue
        val averageLength = (body["average_length"] as? Number)?.toInt() ?: 0
        val averageDifficulty = (body["average_difficulty"] as? Number)?.toDouble() ?: 0.0
        val covers = mutableMapOf<Long, String?>()
        fun cover(id: Long, url: String = ""): String? = covers.getOrPut(id) {
            assets.withFallback {
                assets.remote(url.ifBlank { "https://assets.ppy.sh/beatmaps/$id/covers/list@2x.jpg" }) ?: assets.local("card-default.webp")
            }
        }

        val componentM1 = statistics(user, body, assets)
        val componentM2 = buildString {
            append(base("Most Popular Beatmaps", 490.0, 300.0, hue))
            popular.forEachIndexed { i, item ->
                val rating = item.rating.toString().toDouble()
                val count = Numbers.roundParts(item.playCount, if (item.playCount >= 20_000_000L) 2 else -4)
                val card = CardD2Data(
                    background = cover(item.beatmapsetID, item.covers.list2x),
                    topImage = assets.local(GameModes.mapStatusFile(item.ranked.toInt())),
                    title = count.integer, titleMid = count.decimal, subTitle = "PC",
                    left = Numbers.floor(rating, 1), leftRrectColor = ratingColor(rating),
                    leftColor = if (rating > 8 && rating < 9.2) "#1c1719" else "#fff",
                    rightColor = "none", rightRrectColor = "none",
                    bottomLeft = item.beatmapsetID.toString(), bottomRight = "${Numbers.round(item.favouriteCount, 1)} Fav",
                )
                append(Svg.group(10.0 + i % 3 * 160, 40.0 + i / 3 * 130, CardD2.render(card, card.background)))
            }
        }
        val componentM3 = piePanel(readIntArray(body, "genre"), false, hue, assets)
        val componentM4 = piePanel(readIntArray(body, "language"), true, hue, assets)
        val componentM6 = buildString {
            append(base("Recently Ranked Maps", 330.0, 300.0, hue))
            recentRanked.forEachIndexed { i, set ->
                val title = set.title + if (set.type == "guest") " [${set.creator}]" else ""
                val bars = set.beatmaps.map { Colors.getStarRatingColor(it.starRating) to if (it.beatmapID in associated) 1.0 else 0.4 }
                append(Svg.group(15.0, 40.0 + i * 52, mapLabel(cover(set.beatmapsetID, set.covers.list2x), title, 300.0, hue, bars = bars)))
            }
        }
        val componentM5 = buildString {
            append(base("Recently Activities", 470.0, 300.0, hue))
            val full = activities.size <= 5
            val columns = if (full) 1 else 2
            activities.forEachIndexed { i, event ->
                val set = event.beatmapSet
                val title = set?.title?.split(" - ")?.getOrNull(1)?.trim() ?: "Unknown"
                val action = activity(event)
                val time = TimeFormat.difference(event.createdAt, if (full) 2 else 0)
                val bottom = "$time // ${if (full) action.name else action.abbr}"
                val label = mapLabel(set?.let { cover(it.id) }, title, if (full) 440.0 else 215.0, hue, bottom,
                    action.icon?.let { assets.local("object-beatmap-$it.png") }, action.color)
                append(Svg.group(15.0 + i % columns * 225, 40.0 + i / columns * 52, label))
            }
        }
        val componentM7 = distribution("Difficulty", readIntArray(body, "difficulty_arr"), "${Numbers.round(averageDifficulty, 2)}*",
            listOf("0", "2", "2.8", "4", "5.3", "6.5", "8", "10", "..."), hue)
        val componentM8 = distribution("Length", readIntArray(body, "length_arr"), "${averageLength / 60}:${(averageLength % 60).toString().padStart(2, '0')}",
            listOf("0", "1:00", "1:40", "2:20", "3:00", "3:40", "4:20", "5:00", "..."), hue)
        val componentM9 = cooperation(guests, hue, assets)
        val banner = assets.withFallback { assets.resolveRef(assets.profile(user)?.banner) ?: assets.randomBanner() }
        val background = ScoreListImages.userBackground(user, assets)
        val cardA1 = CardA1.render(UserListCards.mapper(user, assets, background), assets)
        return buildString {
            append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>")
            append("<svg xmlns=\"http://www.w3.org/2000/svg\" xmlns:xlink=\"http://www.w3.org/1999/xlink\" width=\"1920\" height=\"1080\" viewBox=\"0 0 1920 1080\">")
            val bannerBase = PanelDraw.rect(0.0, 0.0, 1920.0, 320.0, 20.0, PanelColor.base(hue))
            append("<defs><clipPath id=\"clippath-PM2-1\">$bannerBase</clipPath></defs>")
            append(bannerBase)
            if (banner != null) append("<g clip-path=\"url(#clippath-PM2-1)\">${Svg.image(0.0, 0.0, 1920.0, 320.0, banner, 0.7)}</g>")
            append(PanelDraw.rect(0.0, 290.0, 1920.0, 790.0, 30.0, PanelColor.bottom(hue)))
            append(Svg.group(1390.0, 740.0, componentM9))
            append(Svg.group(1390.0, 535.0, componentM8))
            append(Svg.group(1390.0, 330.0, componentM7))
            append(Svg.group(1040.0, 740.0, componentM6))
            append(Svg.group(550.0, 740.0, componentM5))
            append(Svg.group(970.0, 330.0, componentM4))
            append(Svg.group(550.0, 330.0, componentM3))
            append(Svg.group(40.0, 740.0, componentM2))
            append(Svg.group(40.0, 330.0, componentM1))
            append(Svg.group(40.0, 40.0, cardA1))
            append(PanelDraw.rect(510.0, 40.0, 195.0, 60.0, 15.0, PanelColor.middle(hue)))
            append(PanelBatchSupport.panelName("I'm Mapper v2", "IM"))
            append("</svg>")
        }
    }

    private fun base(title: String, width: Double, height: Double, hue: Int): String =
        PanelDraw.rect(0.0, 0.0, width, height, 20.0, PanelColor.middle(hue)) + Fonts.poppinsBold.textPath(title, 15.0, 27.0, 18.0)

    private fun statistics(user: OsuUser, body: Map<String, Any?>, assets: ImageAssets): String = buildString {
        fun count(key: String) = (body[key] as? Number)?.toLong() ?: 0L
        val slot = if (user.isSupporter) 8 + min(user.rankedCount, 12) else 4 + min(user.rankedCount, 4)
        val rating = (body["average_rating"] as? Number)?.toDouble() ?: 0.0
        append(base("Mapping Statistics", 490.0, 390.0, user.profileHue))
        append(PanelDraw.rect(20.0, 368.0, 450.0, 10.0, 5.0, PanelColor.top(user.profileHue)))
        append(PanelDraw.rect(20.0, 368.0, 450.0, 10.0, 5.0, "#854317"))
        append(PanelDraw.rect(20.0, 368.0, 450.0 * Numbers.normalize(rating, 10.0, 0.0), 10.0, 5.0, "#006899"))
        append(Fonts.poppinsBold.textPath("Player Rating: ${Svg.number(Numbers.jsRound(rating * 10) / 10.0)}", 475.0, 27.0, 18.0, "right baseline"))
        fun label(i: Int, name: String, icon: String, colors: List<String>, limit: Double, value: Number, suffix: String = "") {
            val spec = LabelSpec(name, "object-beatmap-$icon.png", colors.first(), colors, 0.0, limit / 2, limit)
            val number = if (i >= 4) Numbers.roundParts(value, -4) else null
            val data = LabelE5Data(spec, "", number?.integer ?: value.toString(), number?.decimal ?: suffix, "",
                Numbers.normalize(value.toDouble(), limit, 0.0), LabelE5.icon(assets, spec))
            val x = if (i < 4) 15.0 + i % 2 * 235 else 15.0
            val y = 45.0 + 80 * (if (i < 4) i / 2 else i - 2)
            append(Svg.group(x, y, LabelE5.render(data, if (i < 4) 215.0 else 450.0)))
        }
        label(0, "Rank", "ranked", ColorArray.cyan, 100.0, user.rankedCount)
        label(1, "Pend", "unranked", ColorArray.gray, slot.toDouble(), user.pendingCount, " [$slot]")
        label(2, "Guest", "uploaded", ColorArray.yellow, 200.0, count("total_guest_ranked"), " [${count("total_guest")}]")
        label(3, "Diff", "restored", ColorArray.purple, 1000.0, count("total_diff"))
        label(4, "Fav", "loved", ColorArray.pink, 5000.0, count("favorite"))
        label(5, "Play", "qualified", ColorArray.green, 10_000_000.0, count("playcount"))
    }

    private fun piePanel(values: IntArray, language: Boolean, hue: Int, assets: ImageAssets): String = buildString {
        val total = values.sum().coerceAtLeast(1)
        val entries = values.indices.filter { values[it] != 0 }.sortedByDescending { values[it] }
        val columns = when { values.size <= 2 -> 1; values.size <= 4 -> 2; else -> 3 }
        val width = 390.0 / columns - 10.0
        append(base(if (language) "Language" else "Genre", 400.0, 390.0, hue))
        var start = 0.0
        for (index in entries) {
            val end = start + values[index].toDouble() / total
            if (end - start >= 1.0) append(PanelDraw.circle(200.0, 136.0, 95.0, categories[index]))
            else append(PanelJ2Components.pie(200.0, 136.0, 95.0, start, end, categories[index]))
            start = end
        }
        assets.local("object-piechart-overlay2.png")?.let { append(Svg.image(105.0, 41.0, 190.0, 190.0, it)) }
        entries.take(6).forEachIndexed { i, index ->
            val count = values[index]
            val percent = count.toDouble() / total
            val name = if (language) OsuLanguage.entries[index].formalName else OsuGenre.entries[index].formalName
            val remark = Numbers.jsRound(percent * 100).toLong().toString() + if (language) " %" else "%"
            val label = J2LabelData(name, if (language) languageAbbr[index] else name, remark,
                count.toString().padStart(3, '0'), percent, categories[index], width)
            append(PanelJ2Components.labelJ4(label, 10.0 + i % columns * (width + 10), 250.0 + i / columns * 70, hue))
        }
    }

    private data class Action(val name: String, val abbr: String, val icon: String?, val color: String)

    private fun activity(event: ActivityEvent): Action = when (event.type) {
        ActivityEvent.EventType.BeatmapsetApprove -> when (event.approval) {
            "ranked" -> Action("Ranked", "Rank", "ranked", "#4fc3f7")
            "qualified" -> Action("Qualified", "Qua", "qualified", "#aeea00")
            else -> Action("Approved", "App", null, "#4caf50")
        }
        ActivityEvent.EventType.BeatmapsetDelete -> Action("Delete", "Del", "deleted", "#DB567E")
        ActivityEvent.EventType.BeatmapsetRevive -> Action("Revive", "Rev", "restored", "#8964CD")
        ActivityEvent.EventType.BeatmapsetUpdate -> Action("Update", "Upd", "uploaded", "#ff9800")
        ActivityEvent.EventType.BeatmapsetUpload -> Action("Upload", "Upl", "submitted", "#ffff00")
        else -> Action("", "", null, "#fff")
    }

    private fun mapLabel(cover: String?, title: String, width: Double, hue: Int, bottom: String = "",
                         icon: String? = null, color: String = "", bars: List<Pair<String, Double>> = emptyList()): String = buildString {
        val id = Texts.random(8)
        val textWidth = width - if (icon == null) 76 else 116
        val font = Fonts.torusBold
        if (icon != null) {
            append("<defs><mask id=\"mask-$id\">${Svg.image(width - 37, 5.0, 30.0, 30.0, icon)}</mask></defs>")
            append(PanelDraw.rect(width - 80, 0.0, 80.0, 40.0, 20.0, color))
        }
        append(PanelDraw.rect(0.0, 0.0, if (icon == null) width else width - 40, 40.0, 20.0, PanelColor.top(hue)))
        if (icon != null) append("<g mask=\"url(#mask-$id)\">${PanelDraw.rect(width - 80, 0.0, 80.0, 40.0, 20.0, PanelColor.base(hue))}</g>")
        if (cover != null) append(clipped(cover, 60.0, 40.0, 20.0))
        append(font.textPath(font.cutStringTail(title, 16.0, textWidth), 68.0, 16.0, 16.0))
        append(font.textPath(font.cutStringTail(bottom, 16.0, textWidth), 68.0, 34.0, 16.0))
        for ((index, bar) in bars.withIndex()) {
            if (index * 11 > textWidth + 3) break
            append(PanelDraw.rect(68.0 + index * 11, 22.0, 8.0, 14.0, 4.0, bar.first, bar.second))
        }
    }

    private fun clipped(image: String, width: Double, height: Double, radius: Double): String {
        val id = "clip-M2-${Texts.random(8)}"
        val rect = PanelDraw.rect(0.0, 0.0, width, height, radius, "none")
        return "<defs><clipPath id=\"$id\">$rect</clipPath></defs><g clip-path=\"url(#$id)\">${Svg.image(0.0, 0.0, width, height, image)}</g>"
    }

    private fun distribution(name: String, values: IntArray, average: String, ticks: List<String>, hue: Int): String = buildString {
        append(base("$name Distribution", 490.0, 185.0, hue))
        append(PanelDraw.barChart(values.map { it.toDouble() }, 0.0, 0.0, 15.0, 160.0, 460.0, 115.0, 4.0, 4.0, ColorArray.rating, 0.0, 2.0, null, 0.8))
        append(Fonts.poppinsBold.textPath("Average: $average", 475.0, 27.0, 18.0, "right baseline"))
        ticks.forEachIndexed { i, tick -> append(Fonts.poppinsBold.textPath(tick, 13.0 + i * 57.5, 175.0, 14.0, "center baseline")) }
    }

    private fun cooperation(guests: List<GuestDifficultyOwner>, hue: Int, assets: ImageAssets): String = buildString {
        append(base("Most In-depth Cooperation GDer", 490.0, 300.0, hue))
        val font = Fonts.poppinsBold
        guests.forEachIndexed { i, g ->
            val size = if (i == 0) 85.0 else 55.0
            val radius = if (i == 0) 20.0 else 10.0
            val image = assets.avatar(null, g.user.userID)
            val avatar = PanelDraw.rect(0.0, 0.0, size, size, radius, PanelColor.top(hue)) + image?.let { clipped(it, size, size, radius) }.orEmpty()
            if (i == 0) {
                val sent = g.sentRanked.toString()
                val suffix = " / ${g.sent} Sent"
                val width = 370.0 - font.width(sent, 30.0) - font.width(suffix, 24.0)
                append(font.get2SizeTextPath(sent, suffix, 30.0, 24.0, 380.0, 94.0, "right baseline"))
                append(font.get2SizeTextPath(g.receivedRanked.toString(), " / ${g.received} Received", 30.0, 24.0, 380.0, 60.0, "right baseline"))
                append(font.get2SizeTextPath("#", "1", 20.0, 30.0, 15.0, 60.0, "left baseline"))
                append(font.textPath(font.cutStringTail(g.user.username, 22.0, width), 15.0, 94.0, 36.0))
                append(Svg.group(390.0, 15.0, avatar))
            } else {
                append(Svg.group(10.0 + (i - 1) % 2 * 235, 105.0 + (i - 1) / 2 * 65, buildString {
                    append(font.textPath("${g.receivedRanked}/${g.received} [${g.sentRanked}/${g.sent}]", 225.0, 20.0, 16.0, "right baseline"))
                    append(font.textPath("#${i + 1}", 65.0, 20.0, 18.0))
                    append(font.textPath(font.cutStringTail(g.user.username, 22.0, 160.0), 65.0, 46.0, 22.0))
                    append(avatar)
                }))
            }
        }
    }

    private fun readIntArray(body: Map<String, Any?>, key: String): IntArray = when (val value = body[key]) {
        is IntArray -> value
        else -> readList<Number>(body, key).map { it.toInt() }.toIntArray()
    }

    @Suppress("UNCHECKED_CAST")
    private fun <T> readList(body: Map<String, Any?>, key: String): List<T> = when (val value = body[key]) {
        null -> emptyList()
        is Collection<*> -> value.toList() as List<T>
        is Sequence<*> -> value.toList() as List<T>
        is Array<*> -> value.toList() as List<T>
        else -> throw IllegalArgumentException("M2 字段 $key 类型不正确: ${value.javaClass.name}")
    }
}
