package com.now.nowbot.image.panel

import com.now.nowbot.image.card.CardCData
import com.now.nowbot.image.util.NumberParts
import com.now.nowbot.image.util.Numbers
import com.now.nowbot.model.YearBotStory
import com.now.nowbot.model.YearBotStoryType.*
import com.now.nowbot.model.YearBotTotals
import com.now.nowbot.model.YearStory
import com.now.nowbot.model.YearStoryType.*
import com.now.nowbot.model.osu.LazerScore
import java.util.Locale
import kotlin.math.abs
import kotlin.math.floor

internal data class YearMetric(val label: String, val big: String, val small: String = "", val suffix: String = "")

internal fun yearCount(value: Number): String = String.format(Locale.US, "%,d", Numbers.jsRound(value.toDouble()).toLong())

private fun decimal(label: String, value: Double): YearMetric {
    val parts = Numbers.roundParts(value, 2)
    return YearMetric(label, parts.integer, parts.decimal)
}

private fun percent(value: Double): NumberParts {
    val parts = Numbers.roundParts(value * 100, 2)
    return parts.copy(decimal = parts.decimal + "%")
}

private fun Map<String, Double>.fallbackMetric(): YearMetric? = entries.firstOrNull { it.value.isFinite() }
    ?.let { decimal(it.key, it.value) }

internal fun YearStory.metric(evidence: List<LazerScore>): YearMetric? {
    fun value(key: String) = metrics[key]?.takeIf { it.isFinite() }
    fun count(key: String, label: String) = value(key)?.let { YearMetric(label, yearCount(it)) }
    fun number(key: String, label: String) = value(key)?.let { decimal(label, it) }
    fun accuracy(label: String, ratio: Double): YearMetric {
        val parts = percent(ratio)
        return YearMetric(label, parts.integer, parts.decimal)
    }

    return when (type) {
        MOST_PLAYED -> count("attempts", "游玩次数(次)") ?: count("days", "游玩天数(天)")
        MOST_RETRIES -> count("attempts", "连续重试次数(次)") ?: number("elapsedMinutes", "连续重试时长(分钟)")
        LATEST_PLAY -> value("localSecondOfDay")?.let {
            val seconds = floor(it).toInt()
            val time = String.format(Locale.ROOT, "%02d:%02d:%02d", seconds / 3600, seconds / 60 % 60, seconds % 60)
            YearMetric("成绩结束时间", time.take(5), time.drop(5))
        }
        MOST_REGRETFUL -> number("pp", "谱面 PP") ?: value("accuracy")?.let { accuracy("准确率", it) }
            ?: count("misses", "Miss 数")
        CLOCK_OUT -> number("recordPpGain", "同图同 Mod PP 提升")
        IMMEDIATE_RETRY -> number("estimatedRestartSeconds", "估算重开间隔(秒)")
        COMEBACK, FORMER_LIMIT, TWO_SELVES, INVISIBLE_PROGRESS -> value("accuracyGain")?.let { gain ->
            val difference = if (abs(gain * 100) < 0.005 && evidence.size == 2) {
                (evidence.last().accuracy * 100 - evidence.first().accuracy * 100).takeIf { it.isFinite() && abs(it) >= 0.005 }
            } else null
            accuracy("准确率提升", difference?.div(100) ?: gain)
        }
        LAST_TRY_BEST -> count("attempts", "挑战次数(次)")
        REVENGE -> count("daysAway", "回访间隔(天)")
        PP_STREAK -> count("recordCount", "连续刷新纪录谱面数(张)")
        FINAL_STEP -> count("attemptsAfterNear", "达成 FC 所需次数(次)") ?: count("passedAttemptsAfterNear", "有效 PP 通关次数(次)")
        BARELY_CROSSED -> number("targetPp", "PP 档位")
        UNBROKEN_RECORD -> count("daysUnbroken", "纪录保持天数(天)")
        SHORTEST_RECORD -> number("ppGain", "PP 纪录提升")
        REPEATED_MISS -> count("repetitions", "相同 Miss 数")
    } ?: metrics.fallbackMetric()
}

internal fun YearBotStory.metric(totals: YearBotTotals): YearMetric? {
    fun count(key: String, label: String, total: Int): YearMetric? {
        val value = metrics[key]?.takeIf { it.isFinite() } ?: return null
        val suffix = if (total > 0 && abs(total - value) >= 0.005) " / ${yearCount(total)}" else ""
        return YearMetric(label, yearCount(value), suffix = suffix)
    }
    fun share(label: String): YearMetric? {
        val ratio = metrics["share"]?.takeIf { it.isFinite() } ?: return null
        val parts = percent(ratio)
        return YearMetric(label, parts.integer, parts.decimal)
    }
    return when (type) {
        BOT_USAGE -> count("total_calls", "全年调用(次)", totals.totalCalls)
        MOST_USED_SERVICE -> count("calls", "全年调用(次)", totals.maxServiceCalls) ?: share("调用占比")
        BUSIEST_BOT_DAY -> count("calls", "单日调用(次)", totals.maxDailyCalls)
        BOT_STREAK -> count("days", "连续使用(天)", totals.activeDays)
        BOT_PEAK_HOUR -> count("hour", "最常用时段(时)", totals.hourlyCounts.size.takeIf { it > 0 } ?: 24)
            ?: count("calls", "该时段调用(次)", totals.totalCalls) ?: share("该时段占比")
        BOT_NIGHT_OWL -> count("calls", "凌晨调用(次)", totals.maxNightCalls) ?: share("凌晨占比")
        BOT_SERVICE_EXPLORER -> count("services", "使用功能(种)", totals.distinctServices)
            ?: count("oneTimeServices", "只使用一次(种)", totals.distinctServices)
        BOT_SESSION_COMPANION -> count("callsInTopSession", "最活跃群聊/单聊调用(次)", totals.maxSessionCalls)
            ?: count("sessions", "使用群聊/单聊(个)", totals.distinctSessions)
        BOT_RETURN_AFTER_GAP -> count("gapDays", "停用间隔(天)", totals.activeDays)
        BOT_MONTHLY_CHAMPION -> count("month", "最活跃月份(月)", totals.monthlyCounts.size.takeIf { it > 0 } ?: 12)
            ?: count("calls", "当月调用(次)", totals.totalCalls) ?: share("当月占比")
    } ?: metrics.fallbackMetric()
}

internal fun CardCData.withYearMetric(score: LazerScore, story: YearStory?): CardCData {
    return when (story?.type) {
        MOST_PLAYED -> {
            val attempts = Numbers.jsRound(story.metrics["attempts"] ?: 0.0).toLong().coerceAtLeast(0)
            copy(indexB = attempts.toString(), indexM = "PC", indexL = "")
        }
        COMEBACK, FORMER_LIMIT, TWO_SELVES, INVISIBLE_PROGRESS -> {
            val parts = percent(score.accuracy)
            copy(indexB = parts.integer, indexM = parts.decimal, indexL = "")
        }
        FINAL_STEP, REPEATED_MISS -> copy(indexB = score.statistics.miss.coerceAtLeast(0).toString(), indexM = "Miss", indexL = "")
        else -> if (score.pp >= 10000) {
            val parts = Numbers.roundParts(score.pp, -4)
            copy(indexB = parts.integer.trim(), indexM = parts.decimal.trim() + "PP")
        } else this
    }
}
