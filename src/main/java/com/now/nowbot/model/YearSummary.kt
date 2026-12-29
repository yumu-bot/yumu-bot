package com.now.nowbot.model

import com.fasterxml.jackson.annotation.JsonFormat
import com.fasterxml.jackson.annotation.JsonProperty
import tools.jackson.databind.PropertyNamingStrategies
import tools.jackson.databind.annotation.JsonNaming
import java.time.Instant

@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy::class)
data class YearSummary(
    @get:JsonProperty("user_id")
    val userID: Long,
    val username: String,
    val avatarUrl: String?,
    val year: Int,
    val timeZone: String,
    @get:JsonFormat(shape = JsonFormat.Shape.STRING)
    val cutoff: Instant,
    val ruleVersion: Int,
    val modes: List<YearModeSummary>,
    val skippedModes: List<YearSummarySkippedMode>,
    val scores: List<YearSummaryEvidenceScore> = emptyList(),
)

@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy::class)
data class YearSummarySkippedMode(val mode: Byte, val scoreCount: Int, val reason: String)

@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy::class)
data class YearModeSummary(
    val mode: Byte,
    val scoreCount: Int,
    val passedCount: Int,
    val beatmapCount: Int,
    val activeDays: Int,
    val sessionCount: Int,
    val retrySessionCount: Int,
    val comment: String,
    val activity: YearActivity,
    val selectedStories: List<YearStory>,
    val notes: List<String>,
)

@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy::class)
data class YearActivity(
    val monthlyCounts: List<Int>,
    val busiestDay: String,
    val busiestDayCount: Int,
    val streakDays: Int,
    val streakStart: String,
    val streakEnd: String,
)

enum class YearStoryCategory {
    PERSISTENCE, BREAKTHROUGH, REGRET, TIME, RECORD,
}

enum class YearStoryType(val title: String, val category: YearStoryCategory) {
    MOST_PLAYED("游玩次数最多", YearStoryCategory.PERSISTENCE),
    MOST_RETRIES("连续重试最多", YearStoryCategory.PERSISTENCE),
    LATEST_PLAY("最晚游玩时间", YearStoryCategory.TIME),
    MOST_REGRETFUL("高 PP 少 Miss 成绩", YearStoryCategory.REGRET),
    BEST_PP_DAY("单日谱面 PP 提升", YearStoryCategory.BREAKTHROUGH),
    CLOCK_OUT("结束前刷新纪录", YearStoryCategory.BREAKTHROUGH),
    IMMEDIATE_RETRY("少 Miss 后重试", YearStoryCategory.PERSISTENCE),
    COMEBACK("连续游玩提升", YearStoryCategory.BREAKTHROUGH),
    LAST_TRY_BEST("最后一次准确率最高", YearStoryCategory.PERSISTENCE),
    REVENGE("间隔后首次通过", YearStoryCategory.BREAKTHROUGH),
    FORMER_LIMIT("间隔后准确率提升", YearStoryCategory.BREAKTHROUGH),
    PP_STREAK("连续刷新 PP 纪录", YearStoryCategory.BREAKTHROUGH),
    FINAL_STEP("达标前尝试次数", YearStoryCategory.PERSISTENCE),
    BARELY_CROSSED("首次达到 PP 档位", YearStoryCategory.RECORD),
    TWO_SELVES("单日准确率提升", YearStoryCategory.BREAKTHROUGH),
    UNBROKEN_RECORD("未刷新的 PP 纪录", YearStoryCategory.REGRET),
    SHORTEST_RECORD("刷新纪录最短间隔", YearStoryCategory.RECORD),
    INVISIBLE_PROGRESS("准确率提升与 Miss 减少", YearStoryCategory.BREAKTHROUGH),
    REPEATED_MISS("相同 Miss 次数", YearStoryCategory.REGRET),
}

@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy::class)
data class YearStory(
    val type: YearStoryType,
    @get:JsonProperty("beatmap_id")
    val beatmapID: Long?,
    @get:JsonFormat(shape = JsonFormat.Shape.STRING)
    val firstScoreEndedAt: Instant,
    @get:JsonFormat(shape = JsonFormat.Shape.STRING)
    val lastScoreEndedAt: Instant,
    @get:JsonProperty("evidence_score_ids")
    val evidenceScoreIDs: List<Long>,
    val metrics: Map<String, Double>,
    val description: String,
    val quality: Double,
    val sessionKey: Long? = null,
    val notes: List<String> = emptyList(),
) {
    val title: String get() = type.title
    val category: YearStoryCategory get() = type.category
}

@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy::class)
data class YearSummaryEvidenceScore(
    @get:JsonProperty("score_id")
    val scoreID: Long,
    @get:JsonProperty("beatmap_id")
    val beatmapID: Long,
    val mode: Byte,
    @get:JsonFormat(shape = JsonFormat.Shape.STRING)
    val endedAt: Instant,
    val mods: List<String>,
    val pp: Double?,
    val accuracy: Double?,
    val combo: Int,
    val misses: Int?,
    val passed: Boolean,
    val perfect: Boolean,
    val beatmap: YearSummaryBeatmap,
)

@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy::class)
data class YearSummaryBeatmap(
    @get:JsonProperty("beatmap_id")
    val beatmapID: Long,
    @get:JsonProperty("beatmapset_id")
    val beatmapsetID: Long?,
    val title: String?,
    val artist: String?,
    val version: String?,
    val creator: String?,
    val starRating: Double?,
    val coverUrl: String?,
    val url: String,
)
