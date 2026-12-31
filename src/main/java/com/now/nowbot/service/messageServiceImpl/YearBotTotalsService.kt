package com.now.nowbot.service.messageServiceImpl

import com.github.benmanes.caffeine.cache.Cache
import com.github.benmanes.caffeine.cache.Caffeine
import com.now.nowbot.mapper.YearSummaryRepository
import com.now.nowbot.model.YearBotTotals
import org.slf4j.LoggerFactory
import org.springframework.boot.context.event.ApplicationReadyEvent
import org.springframework.context.event.EventListener
import org.springframework.stereotype.Service
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.concurrent.TimeUnit

/**
 * 整个 Bot 的年度调用总计. 结果按年份缓存在 Caffeine 中, 启动完成后预加载当前年度.
 */
@Service
class YearBotTotalsService(
    private val repository: YearSummaryRepository,
) {
    private val cache: Cache<Int, YearBotTotals> = Caffeine.newBuilder()
        .maximumSize(8)
        .expireAfterWrite(1, TimeUnit.DAYS)
        .build()

    fun get(year: Int, asOf: Instant = Instant.now()): YearBotTotals {
        return cache.get(year) { compute(year, asOf) }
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
            monthlyCounts = usage.monthlyCounts,
            hourlyCounts = usage.hourlyCounts,
            topServices = usage.topServices,
        )
    }

    companion object {
        private val ZONE = ZoneId.of("Asia/Shanghai")
        private val log = LoggerFactory.getLogger(YearBotTotalsService::class.java)
    }
}
