package com.now.nowbot.image.panel

import com.now.nowbot.image.card.CardA1
import com.now.nowbot.image.component.IM1Component
import com.now.nowbot.image.component.IM1Data
import com.now.nowbot.image.component.j2.PanelJ2Components
import com.now.nowbot.image.component.m.MapperComponents
import com.now.nowbot.image.draw.ImageAssets
import com.now.nowbot.image.draw.PanelDraw
import com.now.nowbot.image.draw.Templates
import com.now.nowbot.image.draw.avatar
import com.now.nowbot.image.draw.randomBanner
import com.now.nowbot.image.font.Fonts
import com.now.nowbot.image.scorelist.ScoreListImages
import com.now.nowbot.image.svg.Svg
import com.now.nowbot.image.userlist.UserListCards
import com.now.nowbot.image.util.Numbers
import com.now.nowbot.image.util.TimeFormat
import com.now.nowbot.model.osu.ActivityEvent
import com.now.nowbot.model.osu.Beatmapset
import com.now.nowbot.model.osu.OsuUser
import com.now.nowbot.util.JacksonUtil
import java.time.Instant
import java.time.temporal.ChronoUnit

object PanelM {
    private const val MARK_BANNER = "<g style=\"clip-path: url(#clippath-PM1-1);\">"
    private const val MARK_PIE = "<g style=\"clip-path: url(#clippath-PM1-2);\">"
    private val font get() = Fonts.torus
    private val genreNames = listOf(
        "unspecified", "video game", "anime", "rock", "pop", "other", "novelty", "hip hop", "electronic", "metal", "classical", "folk", "jazz",
    )
    private val genreColors = listOf(
        "#AAA", "#D56E4B", "#DD8D52", "#E6AD59", "#FFF767", "#ADCE6D", "#88BD6F", "#62AE70", "#5EB0AB", "#55B1EF", "#587EC2", "#5867AF", "#75569E",
    )

    fun render(body: Map<String, Any?>, assets: ImageAssets): String {
        val input = LegacyPanelUser(body["user"])
        val user = requireNotNull(input.user) { "M 需要 user" }
        val panelName = PanelBatchSupport.panelName("I'm Mapper (!ymim)", "IM")
        val cardA1 = CardA1.render(UserListCards.mapper(user, assets, input.card), assets)
        val fallback = assets.localBanner()
        val info = IM1Data(
            background = assets.withFallback { assets.resolveRef(user.coverUrl.ifEmpty { user.cover?.url }) ?: fallback },
            avatar = assets.avatar(user.avatarUrl, user.userID),
            name = user.username.ifEmpty { if (user.userID != 0L) "ID: ${user.userID}" else "Unknown" },
            groups = user.groups,
        )
        val popular = items(body["most_popular_beatmap"]).take(6).map(::readSet)
        val activities = items(body["recent_activity"]).take(7)
        val host = readSet(body["most_recent_ranked_beatmap"])
        val guest = readSet(body["most_recent_ranked_guest_diff"])
        val genres = legacyCounts(body["genre"])
        ScoreListImages.prefetchCovers(popular.filterNotNull(), assets, compact = true)
        var svg = Svg.setText(Templates.read("Panel_M.svg"), panelName, "<g id=\"Index_PM\">")
        svg = Svg.setTexts(svg, titles(user), "<g id=\"Index_PM\">")
        svg = Svg.setText(svg, Svg.group(40.0, 40.0, cardA1), "<g id=\"Me_Card_A1\">")
        svg = Svg.setText(svg, Svg.group(60.0, 350.0, IM1Component.render(info, assets)), "<g id=\"Me_PM\">")
        val popularCards = if (popular.isEmpty()) {
            assets.local("sticker_qiqi_oh.png")?.let { Svg.image(867.5, 410.0, 185.0, 185.0, it) }
        } else popular.mapIndexed { i, set ->
            Svg.group(510.0 + i % 3 * 305, 380.0 + i / 3 * 145, MapperComponents.im2(set, assets, i.toString()))
        }.joinToString("")
        svg = Svg.setText(svg, popularCards, "<g id=\"Popular_PM\">")
        svg = Svg.setText(svg, chart(body["difficulty_arr"], 525.0, "#E6AD59"), "<g id=\"Difficulty_PM\">")
        svg = Svg.setText(svg, chart(body["length_arr"], 775.0, "#88BD6F"), "<g id=\"Length_PM\">")
        svg = Svg.setText(svg, genrePie(genres, assets), MARK_PIE)
        svg = Svg.setText(svg, genreLabels(genres), "<g id=\"Genre_PM\">")
        svg = Svg.setText(svg, activityCards(activities, assets), "<g id=\"Activity_PM\">")
        ScoreListImages.prefetchCovers(listOfNotNull(host, guest), assets, compact = true)
        val recent = Svg.group(1120.0, 745.0, MapperComponents.im2(host, assets, "host")) +
            Svg.group(1120.0, 890.0, MapperComponents.im2(guest, assets, "guest", guest = true))
        svg = Svg.setText(svg, recent, "<g id=\"Recent_PM\">")
        svg = statistics(svg, user, body)
        return Svg.setText(svg, assets.randomBanner()?.let { Svg.image(0.0, 0.0, 1920.0, 320.0, it, 0.7) }, MARK_BANNER)
    }

    private fun items(value: Any?): List<*> = when (value) {
        is List<*> -> value
        is Array<*> -> value.toList()
        else -> emptyList<Any>()
    }

    private fun readSet(value: Any?): Beatmapset? = when (value) {
        null -> null
        is Beatmapset -> value
        else -> JacksonUtil.mapper.convertValue(value, Beatmapset::class.java)
    }

    private fun titles(user: OsuUser): List<String> {
        fun title(text: String, x: Double, y: Double) = font.textPath(text, x, y, 30.0, "left baseline", "#fff")
        val kudosu = Numbers.floor(user.kudosu?.total ?: 0, 2)
        return listOf(
            font.textPath("  0       2       2.8      4       5.3      6.5       8       10      ...", 1450.0, 550.0, 18.0, "left baseline", "#fff"),
            font.textPath("  0    1:00   1:40   2:20   3:00   3:40   4:20   5:00    ...", 1450.0, 800.0, 18.0, "left baseline", "#fff"),
            title("Most Popular Beatmap", 510.0, 365.0), title("Difficulty", 1470.0, 365.0), title("Length", 1470.0, 615.0),
            title("Genre", 60.0, 730.0), title("Recent Activity", 510.0, 730.0), title("Recent Host/Guest", 1120.0, 730.0),
            font.textPath("$kudosu kds", 1410.0, 362.0, 24.0, "right baseline", "#aaa"),
        )
    }

    private fun chart(value: Any?, y: Double, color: String): String = PanelDraw.barChart(
        legacyCounts(value).map { it.toDouble() }, x = 1460.0, y = y, width = 410.0, height = 145.0,
        radius = 4.0, gap = 4.0, color = color, floor = 2.0,
    )

    private fun genrePie(counts: IntArray, assets: ImageAssets): String = buildString {
        val sum = counts.sum()
        if (sum <= 0) return@buildString
        var previous = 0.0
        counts.forEachIndexed { index, value ->
            val current = previous + value.toDouble() / sum
            val color = genreColors.getOrElse(index) { "#fff" }
            if (value == sum) append(PanelDraw.circle(150.0, 825.0, 100.0, color))
            else append(PanelJ2Components.pie(150.0, 825.0, 100.0, previous, current, color))
            previous = current
        }
        assets.local("object-piechart-overlay2.png")?.let { append(Svg.image(80.0, 755.0, 140.0, 140.0, it)) }
    }

    private fun genreLabels(counts: IntArray): String = buildString {
        val order = genreNames.indices.sortedByDescending { counts.getOrNull(it) }
        order.take(10).forEachIndexed { i, index ->
            val x = if (i < 8) 260.0 else 60.0
            val y = if (i < 8) 710.0 + 40 * i else 950.0 + 40 * (i - 8)
            append(Svg.group(x, y, MapperComponents.im3(genreNames[index], counts.getOrNull(index), genreColors[index])))
        }
        append(Svg.group(60.0, 910.0, MapperComponents.im3("Total", counts.sum(), "#AAA")))
    }

    private fun activityCards(events: List<*>, assets: ImageAssets): String = buildString {
        if (events.isEmpty()) {
            assets.local("sticker_qiqi_fallen.png")?.let { append(Svg.image(692.5, 770.0, 185.0, 185.0, it)) }
            return@buildString
        }
        // Unlike E6, panel_M passes the local wall clock to getTimeDifference.
        val now = Instant.now().plus(8, ChronoUnit.HOURS)
        events.forEachIndexed { index, event ->
            val activity = event as? ActivityEvent
            val data = event as? Map<*, *>
            val set = data?.get("beatmapset") as? Map<*, *>
            val covers = set?.get("covers") as? Map<*, *>
            val sid = activity?.beatmapSet?.id ?: (set?.get("id") as? Number)?.toLong()
            val url = (covers?.get("list@2x") as? String)?.takeIf { it.isNotEmpty() }
                ?: sid?.let { "https://assets.ppy.sh/beatmaps/$it/covers/list@2x.jpg" }
            val type = activity?.type?.name ?: data?.get("type")?.toString().orEmpty()
            val approval = activity?.approval ?: data?.get("approval") as? String
            val title = activity?.beatmapSet?.title ?: set?.get("title") as? String ?: return@forEachIndexed
            val time = activity?.createdAt?.let { TimeFormat.difference(it, now = now) }
                ?: TimeFormat.difference(data?.get("created_at")?.toString(), now = now)
            append(Svg.group(510.0, 750.0 + 40 * index, MapperComponents.im4(type, approval, title, time, url, index, assets)))
        }
    }

    private fun statistics(base: String, user: OsuUser, body: Map<String, Any?>): String {
        fun label(text: String, x: Double, y: Double) = font.textPath(text, x, y, 24.0, "center baseline", "#aaa")
        fun number(value: String, x: Double, y: Double) = font.textPath(value, x, y, 42.0, "center baseline", "#fff")
        val slots = if (user.isSupporter) 8 + minOf(user.rankedCount, 12) else 4 + minOf(user.rankedCount, 4)
        var svg = Svg.setTexts(base, listOf(
            number(user.rankedCount.toString(), 120.0, 616.0),
            font.get2SizeTextPath(user.pendingCount, "/$slots", 42.0, 30.0, 255.0, 616.0),
            number(user.guestCount.toString(), 390.0, 616.0),
        ), "<g id=\"Difficulty_PM\">")
        svg = Svg.setTexts(svg, listOf(
            label("Ranked", 120.0, 648.0), label("Pending", 255.0, 648.0), label("Guest", 390.0, 648.0),
        ), "<g id=\"Recent_PM\">")
        val favorite = Numbers.floorParts(body["favorite"] ?: 0, 2)
        val plays = Numbers.floorParts(body["playcount"] ?: 0, 1)
        svg = Svg.setTexts(svg, listOf(
            font.get2SizeTextPath(favorite.integer, favorite.decimal, 42.0, 30.0, 1530.0, 882.0),
            font.get2SizeTextPath(plays.integer, plays.decimal, 42.0, 30.0, 1665.0, 882.0),
            number(Numbers.floor(user.commentsCount, -4), 1800.0, 882.0),
            number(Numbers.floor(user.nominatedCount, -4), 1530.0, 978.0),
            number(Numbers.floor(user.lovedCount, -4), 1665.0, 978.0),
            number(Numbers.floor(user.graveyardCount, -4), 1800.0, 978.0),
        ), "<g id=\"Activity_PM\">")
        return Svg.setTexts(svg, listOf(
            label("Favorite", 1530.0, 916.0), label("Play Count", 1665.0, 916.0), label("Comment", 1800.0, 916.0),
            label("Nominated", 1530.0, 1012.0), label("Loved", 1665.0, 1012.0), label("Graveyard", 1800.0, 1012.0),
        ), "<g id=\"Length_PM\">")
    }
}
