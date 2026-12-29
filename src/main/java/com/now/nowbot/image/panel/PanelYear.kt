package com.now.nowbot.image.panel

import com.now.nowbot.image.draw.ImageAssets
import com.now.nowbot.image.draw.RemoteImageSource
import com.now.nowbot.image.font.Fonts
import com.now.nowbot.image.font.Typography
import com.now.nowbot.image.resource.RenderResourceLease
import com.now.nowbot.image.svg.Svg
import com.now.nowbot.image.util.Numbers
import com.now.nowbot.model.YearActivity
import com.now.nowbot.model.YearModeSummary
import com.now.nowbot.model.YearStory
import com.now.nowbot.model.YearStoryCategory
import com.now.nowbot.model.YearStoryType.*
import com.now.nowbot.model.YearSummary
import com.now.nowbot.model.YearSummaryEvidenceScore
import java.math.BigDecimal
import java.math.RoundingMode
import java.text.NumberFormat
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt

internal class PanelYear(private val summary: YearSummary, remote: RemoteImageSource, assets: ImageAssets) {
    init {
        require(summary.modes.size <= 4 && summary.scores.size <= 10000) { "Year 模式或成绩过多" }
        for (mode in summary.modes) {
            require(mode.mode.toInt() in 0..3 && mode.selectedStories.size <= 6) { "Year 模式无效或故事过多" }
        }
    }

    private val scores = summary.scores.associateBy { it.scoreID }
    private val images = YearImages(summary.avatarUrl, summary.modes.flatMap { it.selectedStories }
        .flatMap { evidence(it) }.mapNotNullTo(linkedSetOf()) { YearImages.coverUrl(it.beatmap) }, remote, assets)
    private val integer = NumberFormat.getIntegerInstance(Locale.US)
    private var svgBytes = 0L

    private fun evidence(story: YearStory): List<YearSummaryEvidenceScore> {
        val ids = story.evidenceScoreIDs
        return (if (ids.size > 2) listOf(ids.first(), ids.last()) else ids).mapNotNull(scores::get)
    }

    fun toSvg(mode: YearModeSummary, lease: RenderResourceLease): String {
        val svg = Layout(lease).render(mode)
        svgBytes += svg.toByteArray().size
        require(svgBytes <= 8 * 1024 * 1024) { "Year SVG 超过 8 MiB" }
        return svg
    }

    private inner class Layout(private val lease: RenderResourceLease) {
        private val parts = mutableListOf<String>()
        private val facts = mutableListOf<String>()
        private val registered = mutableMapOf<ByteArray, String>()
        private var textLength = 0
        private var y = 48.0

        private fun imageUrl(bytes: ByteArray): String {
            val url = registered.getOrPut(bytes) { Svg.escape(lease.registerImage(bytes).url) }
            // JS 的 SVG 限额按每次内嵌 PNG 的 data URI 计, 不是按资源 URL 计.
            svgBytes += "data:image/png;base64,".length + (bytes.size + 2) / 3 * 4 - url.toByteArray().size
            return url
        }

        fun render(mode: YearModeSummary): String {
            paragraph("${summary.year} 年度总结", 42, PINK, 48, 864)
            y = 132.0
            parts += Svg.rect(48.0, y, 112.0, 112.0, 24.0, "#514751")
            parts += """<circle cx="104" cy="172" r="19" fill="#aaa0aa"/><path d="M69 226 Q69 194 104 194 Q139 194 139 226" fill="#aaa0aa"/>"""
            images.avatar?.let {
                val url = imageUrl(it)
                parts += """<image x="48" y="132" width="112" height="112" clip-path="url(#avatar)" href="$url"/>"""
            }
            paragraph(summary.username, 34, "#fff", 184, 728)
            paragraph("ID ${summary.userID} / ${MODES[mode.mode.toInt()]}", 22, MUTED, 184, 728)
            y = maxOf(y + 18, 276.0)
            overview(mode)
            for (story in mode.selectedStories) storyCard(story)
            if (mode.comment.isNotBlank() && !repeatsFacts(mode.comment, facts.joinToString("\n"))) {
                val start = parts.size
                val top = y
                y += 18
                paragraph("统计概况", 28, PINK)
                paragraph(mode.comment, 25)
                y += 30
                parts.add(start, Svg.rect(48.0, top, 864.0, y - top, 20.0, "#433341"))
                y += 24
            }
            val height = ceil(y + 40).toInt()
            require(height <= MAX_HEIGHT) { "Year 图片过高" }
            return buildString {
                append("""<svg xmlns="http://www.w3.org/2000/svg" width="960" height="$height" viewBox="0 0 960 $height">""")
                append("""<defs><clipPath id="avatar"><rect x="48" y="132" width="112" height="112" rx="24"/></clipPath></defs>""")
                append(Svg.rect(0.0, 0.0, 960.0, height.toDouble(), 0.0, "#241e24"))
                parts.forEach { append(it) }
                append("</svg>")
            }
        }

        private fun paragraph(value: String, size: Int, color: String = TEXT, x: Int = 76, width: Int = 808) {
            if (value.isEmpty()) return
            textLength += value.length
            require(value.length <= 4096 && textLength <= 24000) { "Year 文字超出限制" }
            facts += value
            val fontSize = size.toDouble()
            fun line(text: String) {
                y += fontSize * 1.45
                require(y + 40 <= MAX_HEIGHT) { "Year 图片过高" }
                parts += Fonts.puHuiTi.textPath(text, x.toDouble(), y, fontSize, fill = color)
            }
            for (paragraph in value.lines()) {
                var start = 0
                var index = 0
                var used = 0.0
                while (index < paragraph.length) {
                    val char = Character.toString(paragraph.codePointAt(index))
                    val advance = Fonts.puHuiTi.width(char, fontSize)
                    if (index > start && used + advance > width) {
                        line(paragraph.substring(start, index))
                        start = index
                        used = 0.0
                    }
                    index += char.length
                    used += advance
                }
                line(paragraph.substring(start))
            }
        }

        private fun overview(mode: YearModeSummary) {
            val top = y
            y += 18
            paragraph(listOf(
                mode.scoreCount to "条成绩", mode.beatmapCount to "张谱面", mode.activeDays to "个活跃日",
                mode.passedCount to "次通关", mode.sessionCount to "段游玩", mode.retrySessionCount to "段 RE",
            ).joinToString("   /   ") { (count, label) -> "${integer.format(count)} $label" }, 24)
            activity(mode.activity)
            y += 28
            parts.add(0, Svg.rect(48.0, top, 864.0, y - top, 20.0, CARD))
            y += 24
        }

        private fun activity(activity: YearActivity) {
            val counts = activity.monthlyCounts
            if (counts.size !in 1..12 || counts.any { it < 0 }) return
            val peak = maxOf(1, counts.max())
            y += 16
            paragraph("每月成绩数", 22, MUTED)
            y += 152
            counts.forEachIndexed { i, count ->
                val x = 76 + (i + 0.5) * 808 / counts.size
                val height = if (count == 0) 0 else maxOf(2, (count.toDouble() / peak * 108).roundToInt())
                val color = if (count == peak) PINK else BLUE
                if (count > 0) parts += Svg.rect(x - 22, y - height, 44.0, height.toDouble(), 5.0, color)
                parts += Fonts.puHuiTi.textPath(count, x, y - height - 8, 17.0, "center baseline", color)
                parts += Fonts.puHuiTi.textPath("${i + 1}月", x, y + 25, 18.0, "center baseline", MUTED)
            }
            y += 44
            paragraph("单日最多: ${activity.busiestDay}, ${activity.busiestDayCount} 条成绩", 22)
            val range = if (activity.streakDays > 1) " (${activity.streakStart} 至 ${activity.streakEnd})" else ""
            paragraph("最长连续活跃: ${activity.streakDays} 天$range", 22)
        }

        private fun storyCard(story: YearStory) {
            val top = y
            val start = parts.size
            val color = when (story.category) {
                YearStoryCategory.PERSISTENCE -> PINK
                YearStoryCategory.BREAKTHROUGH -> "#96d9c4"
                YearStoryCategory.REGRET -> "#e9bd81"
                YearStoryCategory.TIME -> "#b3b1ed"
                YearStoryCategory.RECORD -> BLUE
            }
            y += 18
            paragraph(story.title, 30, color)
            paragraph(metrics(story), 32, "#fff")
            paragraph(story.description, 25)
            for (score in evidence(story)) scoreRow(score)
            y += 28
            parts.add(start, Svg.rect(48.0, top, 864.0, y - top, 20.0, CARD))
            parts.add(start + 1, Svg.rect(48.0, top + 24, 5.0, 42.0, 2.0, color))
            y += 20
        }

        private fun scoreRow(score: YearSummaryEvidenceScore) {
            val top = y + 20
            val start = parts.size
            y = top + 12
            val map = score.beatmap
            val cover = YearImages.coverUrl(map)?.let(images.covers::get)?.let(::imageUrl)
            val x = if (cover == null) 92 else 244
            val width = if (cover == null) 776 else 624
            if (cover != null) parts += """<image x="92" y="${Svg.number(top + 18)}" width="132" height="96" href="$cover"/>"""
            paragraph("BID ${map.beatmapID}", 20, MUTED, x, width)
            val name = listOfNotNull(map.artist, map.title).filter { it.isNotEmpty() }.joinToString(" - ")
            val version = map.version?.takeIf { it.isNotEmpty() }?.let { "[$it]" }.orEmpty()
            val heading = listOf(name, version).filter { it.isNotEmpty() }.joinToString(" ").replace(SPACE, " ")
            paragraph(Fonts.puHuiTi.cutStringTail(heading, 23.0, width * 2.0 - 24), 23, "#fff", x, width)
            val metadata = buildList {
                if (!map.creator.isNullOrEmpty()) add("谱师 ${map.creator}")
                map.starRating?.takeIf { it.isFinite() }?.let { add("${fixed(it)} 星") }
            }
            paragraph(metadata.joinToString(" / "), 18, "#b7a8b4", x, width)
            val values = buildList {
                if (!score.passed) add("未通关") else if (score.perfect) add("FC")
                add("Mods " + if (score.mods.isEmpty()) "NM" else score.mods.joinToString(" "))
                score.pp?.takeIf { it.isFinite() }?.let { add("${fixed(it)} PP") }
                score.accuracy?.takeIf { it.isFinite() }?.let { add("${fixed(it * 100)}% 准确率") }
                add("${score.combo}x Combo")
                score.misses?.let { add("$it Miss") }
            }
            paragraph(values.joinToString(" / "), 21, TEXT, x, width)
            paragraph("成绩结束: ${DATE.format(score.endedAt)}", 18, "#b7a8b4", x, width)
            y = maxOf(y + 20, top + if (cover == null) 40 else 132)
            parts.add(start, Svg.rect(76.0, top, 808.0, y - top, 12.0, "#2c252e"))
        }
    }

    private fun metrics(story: YearStory): String {
        val values = mutableListOf<String>()
        fun metric(key: String, label: String, format: (Double) -> String = ::fixed) {
            val value = story.metrics[key]?.takeIf { it.isFinite() } ?: return
            val formatted = format(value)
            val tokens = listOf(Typography.preprocess(value), fixed(value), formatted.substringBefore(' '))
            if (tokens.any { Regex("(^|[^0-9.])${Regex.escape(it)}([^0-9.]|$)").containsMatchIn(story.description) }) return
            values += "$formatted $label"
        }
        fun count(key: String, label: String) = metric(key, label) { integer.format(Numbers.jsRound(it)) }
        when (story.type) {
            MOST_PLAYED -> {
                count("attempts", "次挑战")
                count("days", "个不同的日子")
            }
            MOST_RETRIES -> {
                count("attempts", "次连续挑战")
                metric("elapsedMinutes", "分钟")
            }
            LATEST_PLAY -> metric("localSecondOfDay", "成绩结束时间") {
                val seconds = floor(it).toInt()
                listOf(seconds / 3600, seconds / 60 % 60, seconds % 60).joinToString(":") { n -> n.toString().padStart(2, '0') }
            }
            MOST_REGRETFUL -> {
                metric("pp", "pp")
                metric("accuracy", "准确率") { "${fixed(it * 100)}%" }
                count("misses", "个 Miss")
            }
            BEST_PP_DAY -> metric("unweightedRecordPpGain", "pp 未加权谱面纪录提升")
            CLOCK_OUT -> metric("recordPpGain", "pp 同图同 Mod 纪录提升")
            IMMEDIATE_RETRY -> metric("estimatedRestartSeconds", "秒 估算重开间隔")
            COMEBACK, FORMER_LIMIT, TWO_SELVES, INVISIBLE_PROGRESS ->
                metric("accuracyGain", "准确率提升") { "${fixed(it * 100)} 个百分点" }
            LAST_TRY_BEST -> count("attempts", "次挑战")
            REVENGE -> count("daysAway", "天后回访")
            PP_STREAK -> count("recordCount", "张连续刷新纪录的谱面")
            FINAL_STEP -> {
                count("attemptsAfterNear", "次后达成 FC")
                count("passedAttemptsAfterNear", "次有效 pp 通关")
            }
            BARELY_CROSSED -> metric("targetPp", "pp 档位")
            UNBROKEN_RECORD -> count("daysUnbroken", "天未打破")
            SHORTEST_RECORD -> metric("ppGain", "pp 纪录提升")
            REPEATED_MISS -> count("repetitions", "次相同 Miss 数")
        }
        return values.joinToString(" / ")
    }

    private companion object {
        const val MAX_HEIGHT = 8192
        const val PINK = "#f4a9c5"
        const val BLUE = "#92c9ea"
        const val MUTED = "#c4b6c1"
        const val TEXT = "#eee7eb"
        const val CARD = "#382e38"
        val MODES = listOf("osu!", "osu!taiko", "osu!catch", "osu!mania")
        val DATE: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss").withZone(ZoneId.of("Asia/Shanghai"))
        val SPACE = Regex("""[\s\p{Z}\uFEFF]+""")
        val NUMBER = Regex("""\d+(?:\.\d+)?""")

        fun fixed(value: Double): String {
            val rounded = BigDecimal(value).setScale(2, RoundingMode.HALF_UP)
            return if (value < 0 && rounded.signum() == 0) "-0.00" else rounded.toPlainString()
        }

        fun repeatsFacts(comment: String, facts: String): Boolean {
            fun numbers(value: String) = NUMBER.findAll(value.replace(",", "")).map { it.value.toDouble() }
            val existing = numbers(facts).toSet()
            return numbers(comment).any { it in existing } || facts.contains(comment.trim())
        }
    }
}
