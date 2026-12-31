package com.now.nowbot.image.panel

import com.now.nowbot.image.card.CardA1
import com.now.nowbot.image.card.CardC
import com.now.nowbot.image.draw.ImageAssets
import com.now.nowbot.image.font.Fonts
import com.now.nowbot.image.scorelist.ScoreListGenerate
import com.now.nowbot.image.scorelist.ScoreListImages
import com.now.nowbot.image.scorelist.ScoreListLayout
import com.now.nowbot.image.svg.Svg
import com.now.nowbot.image.util.Numbers
import com.now.nowbot.model.YearActivity
import com.now.nowbot.model.YearBotStory
import com.now.nowbot.model.YearBotStoryType
import com.now.nowbot.model.YearStory
import com.now.nowbot.model.YearStoryCategory
import com.now.nowbot.model.YearSummary
import com.now.nowbot.model.osu.LazerScore
import com.now.nowbot.model.osu.OsuUser
import kotlin.math.ceil

internal object PanelZ {
    private const val PINK = "#f4a9c5"
    private const val BLUE = "#92c9ea"
    private const val MUTED = "#c4b6c1"
    private const val MAX_HEIGHT = 8192
    private const val MAX_BYTES = 8 * 1024 * 1024

    fun render(summary: YearSummary, assets: ImageAssets): String {
        require(summary.modes.size <= 4 && summary.scores.size <= 10000) { "Z 模式或成绩过多" }
        require(summary.modes.all { it.mode.toInt() in 0..3 && it.selectedStories.size <= 6 }) { "Z 模式无效或故事过多" }
        require(summary.botStories.size <= 6 && summary.bestScores.scores.size <= 20) { "Z Bot 故事或最佳成绩过多" }

        val user = summary.user ?: OsuUser(summary.userID).apply {
            username = summary.username
            avatarUrl = summary.avatarUrl.orEmpty()
        }
        val banner = ScoreListImages.userBackground(user, assets)
        val card = CardA1.render(user, null, assets, banner)
        val layout = Layout(summary, assets)
        layout.render()
        val height = ceil(layout.cursor).toInt()
        require(height <= MAX_HEIGHT) { "Z 图片过高" }
        var svg = ScoreListLayout.panelA4(height, height - 290)
        val title = ScoreListLayout.panelName("Year Summary ${summary.year}", "Z")
        svg = Svg.setText(svg, title, ScoreListLayout.MARK_INDEX)
        svg = Svg.setText(svg, Svg.group(40.0, 40.0, card), ScoreListLayout.MARK_ME)
        val background = banner ?: ScoreListImages.randomBanner(assets)
        svg = Svg.setText(svg, ScoreListLayout.bannerSvg(background), ScoreListLayout.MARK_BANNER_A4)
        svg = Svg.setText(svg, layout.body.toString(), ScoreListLayout.MARK_LIST)
        require(svg.toByteArray().size <= MAX_BYTES) { "Z SVG 超过 8 MiB" }
        return svg
    }

    private class Layout(private val summary: YearSummary, private val assets: ImageAssets) {
        val body = StringBuilder()
        var cursor = 330.0
            private set
        private val botMonths = summary.bot.monthlyCounts.takeIf { validMonths(it) }
        private val covers = mutableMapOf<Long, LazerScore>()

        fun render() {
            val scores = summary.scores.associateBy { it.scoreID }
            val stories = summary.modes.flatMap { it.selectedStories }.map { story ->
                val evidence = story.evidenceScoreIDs.distinct().mapNotNull(scores::get)
                story to if (evidence.size > 2) listOf(evidence.first(), evidence.last()) else evidence
            }
            val best = summary.bestScores
            for (score in stories.flatMap { it.second } + best.scores) {
                val id = score.beatmapset.beatmapsetID
                if (id > 0) covers.putIfAbsent(id, score)
            }
            ScoreListImages.prefetchCovers(covers.values.map { it.beatmapset }, assets)

            summary.modes.firstOrNull()?.activity?.let { activity ->
                if (validMonths(activity.monthlyCounts)) monthly("每月成绩数", activity.monthlyCounts, activityText(activity))
            }
            val start = cursor
            for ((story, evidence) in stories) {
                header(story.title, story.category, story.metric(evidence), story.description)
                cards(evidence, story, story.description.isNotBlank())
            }
            if (best.scores.isNotEmpty()) {
                val count = best.count.takeIf { it > 0 } ?: best.scores.size
                header(
                    best.title.trim().ifEmpty { "今年新增最佳成绩" }, YearStoryCategory.BREAKTHROUGH,
                    YearMetric("新增最佳成绩(个)", yearCount(count)), best.description,
                )
                cards(best.scores, null, best.description.isNotBlank())
            }

            val hasModeStories = cursor > start
            val hasBotStories = summary.botSummary != null || summary.botStories.isNotEmpty()
            if (!hasBotStories) botMonths?.let { monthly("每月调用数", it) }
            val daily = YearDailyCharts(summary)
            for (section in daily.sections) {
                if (cursor > start) divider()
                header(section.title, YearStoryCategory.PERSISTENCE, section.metric, daily.description(section))
                body.append(daily.render(section, cursor + 20))
                cursor += 20 + YearDailyCharts.HEIGHT + 40
            }
            if (hasBotStories) {
                if (hasModeStories) divider()
                botStories()
            }
        }

        private fun divider() {
            body.append(Svg.rect(40.0, cursor - 1, 1840.0, 2.0, 0.0, "#fff", 0.2))
            cursor += 40
        }

        private fun header(title: String, category: YearStoryCategory, metric: YearMetric?, description: String) {
            val font = Fonts.puHuiTi
            val bold = Fonts.torusBold
            val y = cursor + 48
            var width = 1840.0
            if (metric != null) {
                val bigWidth = bold.width(metric.big, 52.0)
                val smallWidth = bold.width(metric.small, 32.0)
                val valueX = 1880 - (bigWidth + smallWidth + bold.width(metric.suffix, 24.0))
                val labelX = valueX - 12 - font.width(metric.label, 24.0)
                width = labelX - 80
                body.append(font.textPath(metric.label, labelX, y, 24.0, fill = "#b7a8b4"))
                body.append(bold.textPath(metric.big, valueX, y, 52.0))
                if (metric.small.isNotEmpty()) body.append(bold.textPath(metric.small, valueX + bigWidth, y, 32.0))
                if (metric.suffix.isNotEmpty()) body.append(bold.textPath(metric.suffix, valueX + bigWidth + smallWidth, y, 24.0))
            }
            if (width > 0) {
                val text = font.cutStringTail(title, 40.0, width, true)
                body.append(font.textPath(text, 40.0, y, 40.0, fill = category.yearColor()))
            }
            cursor += 60
            if (description.isNotBlank()) {
                cursor += 12
                wrapYearText(description.trim(), 24.0, 1840.0) { line ->
                    cursor += 24 * 1.45
                    require(cursor <= MAX_HEIGHT) { "Z 图片过高" }
                    body.append(font.textPath(line, 40.0, cursor, 24.0, fill = MUTED))
                }
            }
        }

        private fun cards(scores: List<LazerScore>, story: YearStory?, hasDescription: Boolean) {
            var count = 0
            for ((index, score) in scores.withIndex()) {
                val source = covers[score.beatmapset.beatmapsetID] ?: score
                val list = ScoreListImages.scoreBackground(source, "list@2x", assets)
                val cover = ScoreListImages.scoreBackground(source, "cover", assets)
                val card = try {
                    val data = ScoreListGenerate.score2CardC(score, index + 1, assets, list, cover)
                    CardC.render(data.withYearMetric(score, story), assets)
                } catch (_: IllegalArgumentException) {
                    // 单条成绩无效时跳过该卡, 保留后续成绩的原编号.
                    continue
                }
                if (count == 0) cursor += if (hasDescription) 28 else 20
                body.append(Svg.group(40.0 + count % 2 * 940, cursor + count / 2 * 150, card))
                count++
            }
            cursor += if (count == 0) 40 else ((count + 1) / 2) * 150
        }

        private fun botStories() {
            fun story(bot: YearBotStory, description: String) {
                header(bot.title.replace("会话", "群聊/单聊"), bot.category, bot.metric(summary.botTotals), description)
                cursor += 40
            }
            val descriptions = summary.botStories.map { bot ->
                val sessions = bot.metrics["sessions"]
                if (bot.type == YearBotStoryType.BOT_SESSION_COMPANION && sessions != null && sessions.isFinite()) {
                    "总计群聊/单聊: ${Numbers.jsRound(sessions).toLong()} 个."
                } else bot.description.replace("会话", "群聊/单聊")
            }
            summary.botSummary?.let { bot ->
                fun clean(line: String) = line.trim().trimEnd { it.isWhitespace() || it in "\u3002\uff1b;\uff0c,." }
                val repeated = descriptions.flatMap { it.lines() }.map(::clean).filter { it.isNotEmpty() }
                val text = bot.description.replace("会话", "群聊/单聊").lines().filterNot { line ->
                    val value = clean(line)
                    (repeated.isNotEmpty() && botMonths != null && value.startsWith("月度分布")) ||
                        (value.isNotEmpty() && repeated.any { it.contains(value) })
                }
                story(bot, text.joinToString("\n"))
            }
            botMonths?.let { monthly("每月调用数", it) }
            summary.botStories.forEachIndexed { i, bot -> story(bot, descriptions[i]) }
        }

        private fun activityText(activity: YearActivity) = buildList {
            if (activity.busiestDay.isNotEmpty()) add("单日最多: ${activity.busiestDay}, ${yearCount(activity.busiestDayCount)} 条成绩.")
            val range = if (activity.streakDays > 1 && activity.streakStart.isNotEmpty() && activity.streakEnd.isNotEmpty()) {
                "(${activity.streakStart} 至 ${activity.streakEnd})"
            } else ""
            add("最长连续活跃: ${activity.streakDays} 天$range.")
        }.joinToString("\n")

        private fun validMonths(counts: List<Int>) = counts.size in 1..12 && counts.all { it >= 0 }

        private fun monthly(title: String, counts: List<Int>, description: String = "") {
            header(title, YearStoryCategory.PERSISTENCE, null, description)
            val peak = maxOf(1, counts.max())
            val y = cursor + 20 + 152
            body.append(Svg.rect(40.0, cursor + 20, 1840.0, 208.0, 20.0, "#382e38"))
            counts.forEachIndexed { i, count ->
                val x = 80 + (i + 0.5) * 1760 / counts.size
                val height = if (count == 0) 0.0 else maxOf(2.0, Numbers.jsRound(count.toDouble() / peak * 108))
                val color = if (count == peak) PINK else BLUE
                if (count > 0) body.append(Svg.rect(x - 36, y - height, 72.0, height, 8.0, color))
                body.append(Fonts.puHuiTi.textPath(count, x, y - height - 8, 20.0, "center baseline", color))
                body.append(Fonts.puHuiTi.textPath("${i + 1} 月", x, y + 30, 20.0, "center baseline", MUTED))
            }
            cursor = y + 56 + 40
        }
    }
}
