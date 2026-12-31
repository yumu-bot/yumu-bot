package com.now.nowbot.service.messageServiceImpl

import com.now.nowbot.mapper.TemporaryCacheRepository
import com.now.nowbot.mapper.YearSummaryRepository
import com.now.nowbot.model.YearBotTotals
import org.slf4j.LoggerFactory
import org.springframework.boot.context.event.ApplicationReadyEvent
import org.springframework.context.event.EventListener
import org.springframework.stereotype.Service
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/**
 * 整个 Bot 的年度调用总计, 按年份共享缓存.
 */
@Service
class YearBotTotalsService(
    private val repository: YearSummaryRepository,
    private val cache: TemporaryCacheRepository,
) {
    fun get(year: Int, asOf: Instant = Instant.now()): YearBotTotals {
        val key = year.toString()
        cache.get(TOTALS, key)?.let { return it.decode() }
        return cache.withLock(TOTALS, key) {
            cache.get(TOTALS, key)?.decode<YearBotTotals>()
                ?: compute(year, asOf).also { cache.put(TOTALS, key, it, 86_400L) }
        }
    }

    @EventListener(ApplicationReadyEvent::class)
    fun warmUp() {
        try {
            val now = LocalDate.now(ZONE)
            val year = if (now.monthValue == 1) now.year - 1 else now.year
            val totals = get(year)
            log.info("年度总结：Bot 总计缓存预加载 {} 年, {} 次调用", year, totals.totalCalls)
        } catch (e: Exception) {
            log.warn("年度总结：Bot 总计缓存预加载失败", e)
        }
    }

    private fun compute(year: Int, asOf: Instant): YearBotTotals {
        val start = LocalDate.of(year, 1, 1).atStartOfDay(ZONE).toInstant()
        val end = LocalDate.of(year + 1, 1, 1).atStartOfDay(ZONE).toInstant()
        val cutoff = minOf(end, asOf)
        if (cutoff <= start) return YearBotTotals()
        val calls = repository.findAllBotCalls(start, cutoff)
        val result = YearBotStatistics.summarize(calls, start, cutoff)
        val records = YearBotStatistics.records(calls, start, cutoff)
        val usage = result.usage
        return YearBotTotals(
            totalCalls = usage.totalCalls,
            activeDays = usage.activeDays,
            busiestDay = usage.busiestDay,
            busiestDayCount = usage.busiestDayCount,
            longestStreakDays = usage.longestStreakDays,
            averageDurationMs = usage.averageDurationMs,
            distinctServices = usage.distinctServices,
            distinctSessions = usage.distinctSessions,
            maxServiceCalls = records.maxServiceCalls,
            maxDailyCalls = records.maxDailyCalls,
            maxNightCalls = records.maxNightCalls,
            maxSessionCalls = records.maxSessionCalls,
            maxUserCalls = records.maxUserCalls,
            maxActiveDays = records.maxActiveDays,
            maxStreakDays = records.maxStreakDays,
            maxServices = records.maxServices,
            maxOneTimeServices = records.maxOneTimeServices,
            maxSessions = records.maxSessions,
            maxGapDays = records.maxGapDays,
            maxPeakHourCalls = records.maxPeakHourCalls,
            maxMonthlyCalls = records.maxMonthlyCalls,
            monthlyCounts = usage.monthlyCounts,
            hourlyCounts = usage.hourlyCounts,
            topServices = usage.topServices,
        )
    }

    companion object {
        private const val TOTALS = "year_bot_totals_v2"
        private val ZONE = ZoneId.of("Asia/Shanghai")
        private val log = LoggerFactory.getLogger(YearBotTotalsService::class.java)
    }
}
