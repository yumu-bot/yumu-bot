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
    val candidates: List<YearStory>,
    val selectedStories: List<YearStory>,
    val notes: List<String>,
)

enum class YearStoryCategory {
    PERSISTENCE, BREAKTHROUGH, REGRET, TIME, RECORD,
}

enum class YearStoryType(val title: String, val category: YearStoryCategory) {
    MOST_PLAYED("打得最多", YearStoryCategory.PERSISTENCE),
    MOST_RETRIES("年度 RE", YearStoryCategory.PERSISTENCE),
    LATEST_PLAY("最晚还在玩", YearStoryCategory.TIME),
    MOST_REGRETFUL("最可惜的成绩", YearStoryCategory.REGRET),
    BEST_PP_DAY("单日谱面纪录 pp 提升", YearStoryCategory.BREAKTHROUGH),
    CLOCK_OUT("年度收工之战", YearStoryCategory.BREAKTHROUGH),
    IMMEDIATE_RETRY("不甘心的重开", YearStoryCategory.PERSISTENCE),
    COMEBACK("年度逆袭", YearStoryCategory.BREAKTHROUGH),
    LAST_TRY_BEST("最后一次才是结局", YearStoryCategory.PERSISTENCE),
    REVENGE("回来报仇的一天", YearStoryCategory.BREAKTHROUGH),
    FORMER_LIMIT("曾经的极限", YearStoryCategory.BREAKTHROUGH),
    PP_STREAK("年度 pp 连击", YearStoryCategory.BREAKTHROUGH),
    FINAL_STEP("最漫长的最后一步", YearStoryCategory.PERSISTENCE),
    BARELY_CROSSED("压线突破", YearStoryCategory.RECORD),
    TWO_SELVES("同一天的两个自己", YearStoryCategory.BREAKTHROUGH),
    UNBROKEN_RECORD("年度白月光", YearStoryCategory.REGRET),
    SHORTEST_RECORD("最短的纪录寿命", YearStoryCategory.RECORD),
    INVISIBLE_PROGRESS("进步不一定是 pp", YearStoryCategory.BREAKTHROUGH),
    REPEATED_MISS("年度命运数字", YearStoryCategory.REGRET),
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
