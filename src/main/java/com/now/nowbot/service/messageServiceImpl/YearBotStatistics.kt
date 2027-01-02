package com.now.nowbot.service.messageServiceImpl

import com.now.nowbot.model.YearBotCall
import com.now.nowbot.model.YearBotBidUsage
import com.now.nowbot.model.YearBotServiceUsage
import com.now.nowbot.model.YearBotStory
import com.now.nowbot.model.YearBotStoryType
import com.now.nowbot.model.YearBotUsage
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale
import kotlin.math.ln
import kotlin.math.max

data class YearBotSummaryResult(
    val usage: YearBotUsage = YearBotUsage(),
    val stories: List<YearBotStory> = emptyList(),
    val summary: YearBotStory? = null,
)

/**
 * 全 Bot 范围内玩家之间的最高纪录, 用于年度总结与个人数据对照.
 */
data class YearBotRecords(
    val maxServiceCalls: Int = 0,
    val maxDailyCalls: Int = 0,
    val maxNightCalls: Int = 0,
    val maxSessionCalls: Int = 0,
    val maxUserCalls: Int = 0,
    val maxActiveDays: Int = 0,
    val maxStreakDays: Int = 0,
    val maxServices: Int = 0,
    val maxOneTimeServices: Int = 0,
    val maxSessions: Int = 0,
    val maxGapDays: Int = 0,
    val maxPeakHourCalls: Int = 0,
    val maxMonthlyCalls: Int = 0,
)

/**
 * 把当年的 service_call_stat 轻量记录聚合成年度总结可展示的 Bot 使用统计.
 *
 * 这里只做纯计算, 方便单独测试; 数据读取由 YearSummaryRepository 负责.
 */
object YearBotStatistics {
    private val ZONE = ZoneId.of("Asia/Shanghai")
    private val DATE_FORMAT = DateTimeFormatter.ofPattern("yyyy-MM-dd")
    private val TIME_FORMAT = DateTimeFormatter.ofPattern("HH:mm")

    fun summarize(calls: List<YearBotCall>, start: Instant, cutoff: Instant): YearBotSummaryResult {
        val annual = calls.filter { it.time in start..<cutoff }
        if (annual.isEmpty()) return YearBotSummaryResult()

        val sorted = annual.sortedWith(compareBy<YearBotCall> { it.time }.thenBy { it.name })
        val total = sorted.size
        val serviceGroups = sorted.groupBy { it.name }
        val sessionGroups = sorted.filter { it.groupID != -1L }.groupBy { it.groupID }
        val dayGroups = sorted.groupBy { it.time.atZone(ZONE).toLocalDate() }

        val monthCount = cutoff.minusNanos(1).atZone(ZONE).monthValue.coerceIn(1, 12)
        val monthlyCounts = IntArray(monthCount)
        val hourlyCounts = IntArray(24)
        dayGroups.keys.forEach { day ->
            monthlyCounts[day.monthValue - 1] += dayGroups.getValue(day).size
        }
        sorted.forEach { call ->
            hourlyCounts[call.time.atZone(ZONE).hour]++
        }

        val topServices = serviceGroups.entries
            .map { (name, values) ->
                YearBotServiceUsage(name, values.size, averageDuration(values))
            }
            .sortedWith(compareByDescending<YearBotServiceUsage> { it.count }.thenBy { it.name })

        val bids = annual.flatMap { it.bids }
        val bidCounts = bids.groupingBy { it }.eachCount()
        val topBids = bidCounts.entries
            .sortedWith(compareByDescending<Map.Entry<Long, Int>> { it.value }.thenBy { it.key })
            .take(10)
            .map { YearBotBidUsage(it.key, it.value) }

        val days = dayGroups.keys.sorted()
        val busiestDay = dayGroups.entries
            .sortedWith(compareByDescending<Map.Entry<LocalDate, List<YearBotCall>>> { it.value.size }.thenBy { it.key })
            .first()
        val streak = longestStreak(days)
        val gap = longestGap(days, dayGroups)

        val usage = YearBotUsage(
            totalCalls = total,
            activeDays = days.size,
            busiestDay = busiestDay.key.format(DATE_FORMAT),
            busiestDayCount = busiestDay.value.size,
            longestStreakDays = streak.days,
            streakStart = streak.start?.format(DATE_FORMAT),
            streakEnd = streak.end?.format(DATE_FORMAT),
            averageDurationMs = (totalDuration(sorted) / total),
            distinctServices = serviceGroups.size,
            distinctSessions = sessionGroups.size,
            monthlyCounts = monthlyCounts.toList(),
            hourlyCounts = hourlyCounts.toList(),
            topServices = topServices.take(5),
            totalBids = bids.size,
            distinctBids = bidCounts.size,
            topBids = topBids,
        )

        val botStories = stories(
            annual, dayGroups, serviceGroups, sessionGroups,
            monthlyCounts, hourlyCounts, topServices, streak, gap,
            topBids, usage.totalBids, usage.distinctBids,
        )
        return YearBotSummaryResult(
            usage = usage,
            stories = botStories,
            summary = summaryStory(
                usage, sorted.first().time, sorted.last().time,
                botStories.map { it.type }.toSet(),
            ),
        )
    }

    /**
     * 所有玩家中, 单个玩家对单个功能的最高调用次数, 以及单个玩家单日的最高调用次数.
     * 同时统计单个玩家深夜调用次数和单个群聊/单聊调用次数的最高值.
     */
    fun records(calls: List<YearBotCall>, start: Instant, cutoff: Instant): YearBotRecords {
        val annual = calls.filter { it.time in start..<cutoff && it.userID >= 0L }
        if (annual.isEmpty()) return YearBotRecords()
        val maxServiceCalls = annual.groupBy { it.userID to it.name }.values.maxOf { it.size }
        val maxDailyCalls = annual
            .groupBy { it.userID to it.time.atZone(ZONE).toLocalDate() }
            .values.maxOf { it.size }
        val maxNightCalls = annual
            .filter {
                val hour = it.time.atZone(ZONE).hour
                hour !in 6..<18
            }
            .groupBy { it.userID }
            .values.maxOfOrNull { it.size } ?: 0
        val maxSessionCalls = annual
            .filter { it.groupID != -1L }
            .groupBy { it.userID to it.groupID }
            .values.maxOfOrNull { it.size } ?: 0
        var maxUserCalls = 0
        var maxActiveDays = 0
        var maxStreakDays = 0
        var maxServices = 0
        var maxOneTimeServices = 0
        var maxSessions = 0
        var maxGapDays = 0
        var maxPeakHourCalls = 0
        var maxMonthlyCalls = 0
        annual.groupBy { it.userID }.values.forEach { userCalls ->
            maxUserCalls = max(maxUserCalls, userCalls.size)

            val dayGroups = userCalls.groupBy { it.time.atZone(ZONE).toLocalDate() }
            maxActiveDays = max(maxActiveDays, dayGroups.size)
            val days = dayGroups.keys.sorted()
            maxStreakDays = max(maxStreakDays, longestStreak(days).days)
            maxGapDays = max(maxGapDays, longestGap(days, dayGroups)?.days?.toInt() ?: 0)

            val services = userCalls.groupBy { it.name }
            maxServices = max(maxServices, services.size)
            maxOneTimeServices = max(maxOneTimeServices, services.values.count { it.size == 1 })
            maxSessions = max(maxSessions, userCalls.filter { it.groupID != -1L }
                .map { it.groupID }.distinct().size)
            maxPeakHourCalls = max(maxPeakHourCalls,
                userCalls.groupBy { it.time.atZone(ZONE).hour }.values.maxOf { it.size })
            maxMonthlyCalls = max(maxMonthlyCalls,
                userCalls.groupBy { it.time.atZone(ZONE).monthValue }.values.maxOf { it.size })
        }
        return YearBotRecords(
            maxServiceCalls = maxServiceCalls,
            maxDailyCalls = maxDailyCalls,
            maxNightCalls = maxNightCalls,
            maxSessionCalls = maxSessionCalls,
            maxUserCalls = maxUserCalls,
            maxActiveDays = maxActiveDays,
            maxStreakDays = maxStreakDays,
            maxServices = maxServices,
            maxOneTimeServices = maxOneTimeServices,
            maxSessions = maxSessions,
            maxGapDays = maxGapDays,
            maxPeakHourCalls = maxPeakHourCalls,
            maxMonthlyCalls = maxMonthlyCalls,
        )
    }

    /**
     * 生成供绘图模块直接展示的 Bot 使用概况.
     *
     * 已经由故事卡片或月度图展示的数据不再重复写进概况.
     */
    private fun summaryStory(
        usage: YearBotUsage,
        firstCallAt: Instant,
        lastCallAt: Instant,
        selectedTypes: Set<YearBotStoryType>,
    ): YearBotStory {
        val lines = mutableListOf<String>()
        val overview = mutableListOf<String>()
        if (YearBotStoryType.BOT_ACTIVE_DAYS !in selectedTypes) {
            overview += "${count(usage.activeDays)} 天活跃"
        }
        if (YearBotStoryType.BOT_STREAK !in selectedTypes) {
            overview += "最长连续 ${count(usage.longestStreakDays)} 天"
        }
        overview += "平均耗时 ${formatDuration(usage.averageDurationMs)}"
        if (YearBotStoryType.BOT_SERVICE_EXPLORER !in selectedTypes) {
            overview += "${count(usage.distinctServices)} 种功能"
        }
        if (YearBotStoryType.BOT_SESSION_COMPANION !in selectedTypes) {
            overview += "${count(usage.distinctSessions)} 个单聊或群聊"
        }
        lines += overview.joinToString("，") + "。"

        usage.busiestDay?.takeIf { YearBotStoryType.BUSIEST_BOT_DAY !in selectedTypes }?.let { day ->
            lines += "最多调用日期：$day（${count(usage.busiestDayCount)} 次）。"
        }
        if (YearBotStoryType.BOT_STREAK !in selectedTypes &&
            usage.streakStart != null && usage.streakEnd != null
        ) {
            lines += "最长连续调用：${usage.streakStart} 至 ${usage.streakEnd}。"
        }
        if (YearBotStoryType.MOST_USED_SERVICE !in selectedTypes && usage.topServices.isNotEmpty()) {
            lines += "常用功能：" + usage.topServices.take(5)
                .joinToString("，") { "${it.name} ${count(it.count)} 次" } + "。"
        }
        if (YearBotStoryType.BOT_PEAK_HOUR !in selectedTypes) {
            val hours = usage.hourlyCounts.asSequence().withIndex()
                .filter { it.value > 0 }
                .sortedWith(compareByDescending<IndexedValue<Int>> { it.value }.thenBy { it.index })
                .take(4)
                .map { "${String.format(Locale.ROOT, "%02d", it.index)} 时 ${count(it.value)} 次" }.toList()
            if (hours.isNotEmpty()) lines += "高峰时段：" + hours.joinToString("，") + "。"
        }

        return YearBotStory(
            type = YearBotStoryType.BOT_USAGE,
            description = lines.joinToString("\n"),
            metrics = mapOf("total_calls" to usage.totalCalls.toDouble()),
            quality = 100.0,
            firstCallAt = firstCallAt,
            lastCallAt = lastCallAt,
        )
    }

    private fun stories(
        calls: List<YearBotCall>,
        dayGroups: Map<LocalDate, List<YearBotCall>>,
        serviceGroups: Map<String, List<YearBotCall>>,
        sessionGroups: Map<Long, List<YearBotCall>>,
        monthlyCounts: IntArray,
        hourlyCounts: IntArray,
        topServices: List<YearBotServiceUsage>,
        streak: Streak,
        gap: Gap?,
        topBids: List<YearBotBidUsage>,
        totalBids: Int,
        distinctBids: Int,
    ): List<YearBotStory> {
        val candidates = mutableListOf<YearBotStory>()
        val total = calls.size

        fun add(
            type: YearBotStoryType,
            evidence: List<YearBotCall>,
            metrics: Map<String, Double>,
            description: String,
            quality: Double,
        ) {
            if (evidence.isEmpty()) return
            val ordered = evidence.sortedBy { it.time }
            candidates += YearBotStory(
                type = type,
                description = description,
                metrics = metrics,
                quality = quality.coerceIn(0.0, 100.0),
                firstCallAt = ordered.first().time,
                lastCallAt = ordered.last().time,
            )
        }

        val topService = topServices.firstOrNull()
        if (topService != null) {
            val share = topService.count.toDouble() / total
            add(
                YearBotStoryType.MOST_USED_SERVICE,
                serviceGroups.getValue(topService.name),
                mapOf("calls" to topService.count.toDouble(), "share" to share),
                "最爱用的服务是 ${topService.name}，调用了 ${count(topService.count)} 次，占全年总调用数的 ${
                    number(share * 100)
                }%。",
                45 + strength(topService.count.toDouble(), 100.0) * 30 + share * 15,
            )
        }

        val busiestDay = dayGroups.entries
            .sortedWith(compareByDescending<Map.Entry<LocalDate, List<YearBotCall>>> { it.value.size }.thenBy { it.key })
            .first()
        add(
            YearBotStoryType.BUSIEST_BOT_DAY,
            busiestDay.value,
            mapOf("calls" to busiestDay.value.size.toDouble()),
            "最经常调用机器人的日期是 ${busiestDay.key.format(DATE_FORMAT)}，一天内调用了 ${
                count(busiestDay.value.size)
            } 次。",
            45 + strength(busiestDay.value.size.toDouble(), 20.0) * 30,
        )

        if (streak.days >= 2 && streak.start != null && streak.end != null) {
            val evidence = dayGroups
                .filterKeys { !it.isBefore(streak.start) && !it.isAfter(streak.end) }
                .values.flatten()
            add(
                YearBotStoryType.BOT_STREAK,
                evidence,
                mapOf("days" to streak.days.toDouble()),
                "从 ${streak.start.format(DATE_FORMAT)} 到 ${
                    streak.end.format(DATE_FORMAT)
                } 持续使用机器人。它已经成为了你称手的工具。",
                50 + strength(streak.days.toDouble(), 30.0) * 30,
            )
        }
        add(
            YearBotStoryType.BOT_ACTIVE_DAYS,
            calls,
            mapOf("days" to dayGroups.size.toDouble()),
            "这一年里，你有 ${count(dayGroups.size)} 天使用过机器人。断断续续，也算常来。",
            40 + strength(dayGroups.size.toDouble(), 200.0) * 40,
        )

        val peakHour = hourlyCounts.indices.maxByOrNull { hourlyCounts[it] } ?: 0
        if (hourlyCounts[peakHour] > 0) {
            val peakCalls = calls.filter { it.time.atZone(ZONE).hour == peakHour }
            val share = peakCalls.size.toDouble() / total
            add(
                YearBotStoryType.BOT_PEAK_HOUR,
                peakCalls,
                mapOf("hour" to peakHour.toDouble(), "calls" to peakCalls.size.toDouble(), "share" to share),
                "在 $peakHour 点前后，调用机器人的次数最多。这个时间段内，共调用了 ${count(peakCalls.size)} 次。",
                40 + strength(peakCalls.size.toDouble(), 30.0) * 25 + strength(share, 0.3) * 15,
            )
        }

        val nightCalls = calls.filter {
            val hour = it.time.atZone(ZONE).hour
            hour !in 6..<18
        }
        if (nightCalls.isNotEmpty()) {
            val share = nightCalls.size.toDouble() / total
            val latestNight = nightCalls.maxByOrNull {
                (it.time.atZone(ZONE).toLocalTime().toSecondOfDay() + 64800) % 86400
            }
            add(
                YearBotStoryType.BOT_NIGHT_OWL,
                nightCalls,
                mapOf("calls" to nightCalls.size.toDouble(), "share" to share),
                "最晚调用在 ${
                    latestNight?.time?.atZone(ZONE)?.format(TIME_FORMAT) ?: "--:--"
                }。也许在入睡之前，查一次成绩能睡得更舒心。",
                45 + strength(nightCalls.size.toDouble(), 30.0) * 25 + strength(share, 0.3) * 20,
            )
        }

        if (serviceGroups.size >= 2) {
            val oneTimers = serviceGroups.values.count { it.size == 1 }
            add(
                YearBotStoryType.BOT_SERVICE_EXPLORER,
                calls,
                mapOf(
                    "services" to serviceGroups.size.toDouble(),
                    "oneTimeServices" to oneTimers.toDouble(),
                ),
                "你使用过机器人的 ${count(serviceGroups.size)} 种功能，其中 ${count(oneTimers)} 种功能今年只调用过一次。",
                40 + strength(serviceGroups.size.toDouble(), 20.0) * 30 +
                        (oneTimers.toDouble() / serviceGroups.size) * 15,
            )
        }

        val topSession = sessionGroups.entries.maxByOrNull { it.value.size }
        if (topSession != null) {
            add(
                YearBotStoryType.BOT_SESSION_COMPANION,
                topSession.value,
                mapOf(
                    "sessions" to sessionGroups.size.toDouble(),
                    "callsInTopSession" to topSession.value.size.toDouble(),
                ),
                "你在不同的 ${count(sessionGroups.size)} 个单聊或者群聊里调用过机器人。最经常调用的单聊或群聊中，你调用了 ${
                    count(topSession.value.size)
                } 次。",
                40 + strength(sessionGroups.size.toDouble(), 5.0) * 20 +
                        strength(topSession.value.size.toDouble(), 50.0) * 20,
            )
        }

        if (gap != null && gap.days >= 14) {
            add(
                YearBotStoryType.BOT_RETURN_AFTER_GAP,
                listOf(gap.previous, gap.current),
                mapOf("gapDays" to gap.days.toDouble()),
                "从 ${gap.previous.time.atZone(ZONE).format(DATE_FORMAT)} 之后，连续 ${
                    gap.days
                } 天没有调用机器人。直到 ${gap.current.time.atZone(ZONE).format(DATE_FORMAT)} 这天，才重新想起它。",
                50 + strength(gap.days.toDouble(), 60.0) * 30,
            )
        }

        val peakMonth = (1..12).maxByOrNull { monthOf(calls, it) } ?: 1
        val monthCalls = calls.filter { it.time.atZone(ZONE).monthValue == peakMonth }
        if (monthCalls.isNotEmpty()) {
            val share = monthCalls.size.toDouble() / total
            add(
                YearBotStoryType.BOT_MONTHLY_CHAMPION,
                monthCalls,
                mapOf("month" to peakMonth.toDouble(), "calls" to monthCalls.size.toDouble(), "share" to share),
                "你在 $peakMonth 月的调用最多，总计 ${count(monthCalls.size)} 次，看着自己稳步提升，心情也会变得舒畅。",
                40 + strength(monthCalls.size.toDouble(), 100.0) * 25 + share * 15,
            )
        }

        if (distinctBids > 0 && topBids.isNotEmpty()) {
            add(
                YearBotStoryType.BOT_BIDS,
                calls,
                mapOf(
                    "distinctBids" to distinctBids.toDouble(),
                    "totalBids" to totalBids.toDouble(),
                ),
                "一年内，你总共查询过 ${count(totalBids)} 次谱面，即 ${count(distinctBids)} 张不重复的谱面。",
                40 + strength(distinctBids.toDouble(), 50.0) * 25 +
                        strength(totalBids.toDouble(), 200.0) * 15,
            )
        }

        val ordered = candidates
            .filter { it.quality >= 40 && it.type != YearBotStoryType.BOT_ACTIVE_DAYS }
            .sortedWith(compareByDescending<YearBotStory> { it.quality }.thenBy { it.type.ordinal })
        val selected = mutableListOf<YearBotStory>()
        // 最常用功能、最活跃的一天和查过的谱面是 Bot 使用统计的核心, 优先保留.
        listOf(
            YearBotStoryType.MOST_USED_SERVICE,
            YearBotStoryType.BUSIEST_BOT_DAY,
            YearBotStoryType.BOT_BIDS,
        ).forEach { type ->
            ordered.firstOrNull { it.type == type }?.let { selected += it }
        }
        val remaining = ordered.filter { it.type !in selected.map { chosen -> chosen.type } }.toMutableList()
        while (selected.size < 6 && remaining.isNotEmpty()) {
            val chosen = remaining.maxByOrNull { candidate ->
                candidate.quality + if (selected.none { it.type.category == candidate.type.category }) 12.0 else 0.0
            } ?: break
            remaining.remove(chosen)
            selected += chosen
        }
        // 使用天数固定放在连续使用天数下方.
        candidates.firstOrNull { it.type == YearBotStoryType.BOT_ACTIVE_DAYS }?.let { activeDays ->
            if (selected.none { it.type == YearBotStoryType.BOT_ACTIVE_DAYS }) selected += activeDays
            selected.remove(activeDays)
            val streakIndex = selected.indexOfFirst { it.type == YearBotStoryType.BOT_STREAK }
            if (streakIndex >= 0) selected.add(streakIndex + 1, activeDays) else selected.add(activeDays)
        }
        return selected
    }

    private fun monthOf(calls: List<YearBotCall>, month: Int): Int =
        calls.count { it.time.atZone(ZONE).monthValue == month }

    private data class Streak(val days: Int, val start: LocalDate?, val end: LocalDate?)

    private fun longestStreak(days: List<LocalDate>): Streak {
        if (days.isEmpty()) return Streak(0, null, null)
        var best = 1
        var bestStart = days.first()
        var bestEnd = days.first()
        var current = 1
        var start = days.first()
        for (index in 1 until days.size) {
            val day = days[index]
            if (ChronoUnit.DAYS.between(days[index - 1], day) == 1L) {
                current++
            } else {
                current = 1
                start = day
            }
            if (current > best) {
                best = current
                bestStart = start
                bestEnd = day
            }
        }
        return Streak(best, bestStart, bestEnd)
    }

    private data class Gap(val previous: YearBotCall, val current: YearBotCall, val days: Long)

    private fun longestGap(days: List<LocalDate>, dayGroups: Map<LocalDate, List<YearBotCall>>): Gap? {
        if (days.size < 2) return null
        var best: Gap? = null
        for (index in 1 until days.size) {
            val previousDay = days[index - 1]
            val day = days[index]
            val gap = ChronoUnit.DAYS.between(previousDay, day) - 1
            val previousBest = best
            if (gap > 0 && (previousBest == null || gap > previousBest.days)) {
                val previous = dayGroups.getValue(previousDay).maxBy { it.time }
                val current = dayGroups.getValue(day).minBy { it.time }
                best = Gap(previous, current, gap)
            }
        }
        return best
    }

    private fun totalDuration(calls: List<YearBotCall>): Long =
        calls.sumOf { it.duration.coerceAtLeast(0L) }

    private fun averageDuration(calls: List<YearBotCall>): Long =
        if (calls.isEmpty()) 0 else totalDuration(calls) / calls.size

    private fun count(value: Number): String = String.format(Locale.US, "%,d", value.toLong())

    private fun formatDuration(ms: Long): String =
        String.format(Locale.ROOT, "%.2f 秒", max(0L, ms) / 1000.0)

    private fun strength(value: Double, reference: Double) =
        (ln(1 + max(value, 0.0)) / ln(1 + max(reference, 0.01))).coerceIn(0.0, 1.0)

    private fun number(value: Double) = String.format(Locale.ROOT, "%.2f", value)
}
