package com.now.nowbot.model

import com.fasterxml.jackson.annotation.JsonFormat
import com.fasterxml.jackson.annotation.JsonProperty
import com.now.nowbot.model.osu.OsuUser
import com.now.nowbot.model.osu.LazerScore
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
    val dailyMaxIncreases: YearDailyMaxIncreases = YearDailyMaxIncreases(),
    val dailyTips: Map<String, List<String>> = emptyMap(),
    val scores: List<LazerScore> = emptyList(),
    val bestScores: YearBestScores = YearBestScores(),
    val bot: YearBotUsage = YearBotUsage(),
    val botStories: List<YearBotStory> = emptyList(),
    val botSummary: YearBotStory? = null,
    val botTotals: YearBotTotals = YearBotTotals(),
    val user: OsuUser? = null,
)

@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy::class)
data class YearSummarySkippedMode(val mode: Byte, val scoreCount: Int, val reason: String)

/**
 * 玩家当年使用 Bot 的轻量统计, 数据来自 service_call_stat (新表) 中 user_id 为调用者的记录.
 */
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy::class)
data class YearBotUsage(
    val totalCalls: Int = 0,
    val activeDays: Int = 0,
    val busiestDay: String? = null,
    val busiestDayCount: Int = 0,
    val longestStreakDays: Int = 0,
    val streakStart: String? = null,
    val streakEnd: String? = null,
    val averageDurationMs: Long = 0,
    val distinctServices: Int = 0,
    val distinctSessions: Int = 0,
    val monthlyCounts: List<Int> = emptyList(),
    val hourlyCounts: List<Int> = emptyList(),
    val topServices: List<YearBotServiceUsage> = emptyList(),
    /** 全年所有调用参数里出现过的 bid 总次数 (同一个 bid 在多次调用/同一次调用里重复出现都会累计). */
    val totalBids: Int = 0,
    /** 出现过的不同 bid 数量. */
    val distinctBids: Int = 0,
    /** 出现次数最多的前 10 个 bid. */
    val topBids: List<YearBotBidUsage> = emptyList(),
)

@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy::class)
data class YearBotServiceUsage(
    val name: String,
    val count: Int,
    val averageDurationMs: Long,
)

@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy::class)
data class YearBotBidUsage(
    @get:JsonProperty("beatmap_id")
    val beatmapID: Long,
    val count: Int,
    /** 谱面信息, 供绘图模块绘制 BP 卡片; 获取失败时为 null. */
    val beatmap: YearSummaryBeatmap? = null,
)

/**
 * 整个 Bot 的年度总计. 只保留最高/最常用的聚合数据, 不包含首次、末次成绩等时序信息.
 */
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy::class)
data class YearBotTotals(
    val totalCalls: Int = 0,
    val activeDays: Int = 0,
    val busiestDay: String? = null,
    val busiestDayCount: Int = 0,
    val longestStreakDays: Int = 0,
    val averageDurationMs: Long = 0,
    val distinctServices: Int = 0,
    val distinctSessions: Int = 0,
    /** 所有玩家中, 单个玩家对单个功能年调用次数的最高值. */
    val maxServiceCalls: Int = 0,
    /** 所有玩家中, 单个玩家单日调用次数的最高值. */
    val maxDailyCalls: Int = 0,
    /** 所有玩家中, 单个玩家深夜 (18 点至次日 6 点) 调用次数的最高值. */
    val maxNightCalls: Int = 0,
    /** 所有玩家中, 单个玩家单个群聊/单聊 (会话) 调用次数的最高值. */
    val maxSessionCalls: Int = 0,
    /** 所有玩家中, 单个玩家全年调用次数的最高值. */
    val maxUserCalls: Int = 0,
    /** 所有玩家中, 单个玩家活跃天数的最高值. */
    val maxActiveDays: Int = 0,
    /** 所有玩家中, 单个玩家最长连续使用天数的最高值. */
    val maxStreakDays: Int = 0,
    /** 所有玩家中, 单个玩家使用功能种数的最高值. */
    val maxServices: Int = 0,
    /** 所有玩家中, 单个玩家只使用过一次的功能种数的最高值. */
    val maxOneTimeServices: Int = 0,
    /** 所有玩家中, 单个玩家使用群聊/单聊个数的最高值. */
    val maxSessions: Int = 0,
    /** 所有玩家中, 单个玩家最长停用间隔天数的最高值. */
    val maxGapDays: Int = 0,
    /** 所有玩家中, 单个玩家单小时调用次数的最高值. */
    val maxPeakHourCalls: Int = 0,
    /** 所有玩家中, 单个玩家单月调用次数的最高值. */
    val maxMonthlyCalls: Int = 0,
    val monthlyCounts: List<Int> = emptyList(),
    val hourlyCounts: List<Int> = emptyList(),
    val topServices: List<YearBotServiceUsage> = emptyList(),
)

enum class YearBotStoryType(val title: String, val category: YearStoryCategory) {
    BOT_USAGE("机器人调用概况", YearStoryCategory.PERSISTENCE),
    MOST_USED_SERVICE("最常调用的功能", YearStoryCategory.PERSISTENCE),
    BUSIEST_BOT_DAY("最活跃的调用日", YearStoryCategory.RECORD),
    BOT_STREAK("连续调用最长天数", YearStoryCategory.PERSISTENCE),
    BOT_ACTIVE_DAYS("总调用天数", YearStoryCategory.PERSISTENCE),
    BOT_PEAK_HOUR("最常用的时段", YearStoryCategory.TIME),
    BOT_NIGHT_OWL("最晚用的时刻", YearStoryCategory.TIME),
    BOT_SERVICE_EXPLORER("调用过的功能数", YearStoryCategory.BREAKTHROUGH),
    BOT_SESSION_COMPANION("最常调用的单聊或群聊", YearStoryCategory.PERSISTENCE),
    BOT_RETURN_AFTER_GAP("长时间停用后的回归", YearStoryCategory.PERSISTENCE),
    BOT_MONTHLY_CHAMPION("最活跃的调用月份", YearStoryCategory.RECORD),
    BOT_BIDS("查过的谱面", YearStoryCategory.PERSISTENCE),
}

@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy::class)
data class YearBotStory(
    val type: YearBotStoryType,
    val description: String,
    val metrics: Map<String, Double>,
    val quality: Double,
    val metricUnit: String? = null,
    /** 绘图模块右侧指标文案, 由服务端下发, 避免在前端硬编码. */
    val metricLabel: String? = null,
    @get:JsonFormat(shape = JsonFormat.Shape.STRING)
    val firstCallAt: Instant? = null,
    @get:JsonFormat(shape = JsonFormat.Shape.STRING)
    val lastCallAt: Instant? = null,
) {
    val title: String get() = type.title
    val category: YearStoryCategory get() = type.category
}

/**
 * 单次 Bot 功能调用所需的最小字段, 不加载 param JSONB.
 */
data class YearBotCall(
    val name: String,
    val time: Instant,
    val duration: Long,
    val groupID: Long,
    val userID: Long = -1L,
    /** 本次调用的 param 中记录的 bids, 没有记录时为空. */
    val bids: List<Long> = emptyList(),
)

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
    val daily: List<YearDailyStats> = emptyList(),
)

/**
 * 年度总结中某一天的历史快照.
 *
 * 数据来自 user_statistics / user_rank / user_rank_percent, 日期使用数据库中的
 * 每日快照日期 (UTC). 当天没有数据时对应字段为 null, 表示该天该项数据不可用.
 */
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy::class)
data class YearDailyStats(
    val date: String,
    val pp: Double?,
    val playCount: Long?,
    val playTime: Long?,
    val globalRank: Long?,
    val countryRank: Long?,
    val globalRankPercent: Double?,
)

/**
 * 某个每日指标在全年中的最大单日变化: value 为变化量, date 为变化发生的那一天.
 * 没有任何可用数据时两者都为 null; 有数据但没有正向变化时 value 为 0.
 */
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy::class)
data class YearDailyDelta(
    val value: Double? = null,
    val date: String? = null,
)

/**
 * 每日 PP、游玩次数、游玩时长与全球排名的最大单日变化, 供绘图模块直接展示.
 * 排名使用名次数值减少量 (提升), 其余指标使用数值增加量.
 */
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy::class)
data class YearDailyMaxIncreases(
    val pp: YearDailyDelta = YearDailyDelta(),
    val playCount: YearDailyDelta = YearDailyDelta(),
    val playTime: YearDailyDelta = YearDailyDelta(),
    val globalRank: YearDailyDelta = YearDailyDelta(),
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
    MOST_REGRETFUL("高表现分低失误成绩", YearStoryCategory.REGRET),
    CLOCK_OUT("结束前刷新纪录", YearStoryCategory.BREAKTHROUGH),
    IMMEDIATE_RETRY("立刻重试", YearStoryCategory.PERSISTENCE),
    COMEBACK("连续游玩提升", YearStoryCategory.BREAKTHROUGH),
    LAST_TRY_BEST("收官成绩", YearStoryCategory.PERSISTENCE),
    REVENGE("攻克困难谱面", YearStoryCategory.BREAKTHROUGH),
    FORMER_LIMIT("准确率提升", YearStoryCategory.BREAKTHROUGH),
    PP_STREAK("连续刷新表现分纪录", YearStoryCategory.BREAKTHROUGH),
    FINAL_STEP("再创辉煌", YearStoryCategory.PERSISTENCE),
    BARELY_CROSSED("首次达到表现分要求", YearStoryCategory.RECORD),
    TWO_SELVES("单日准确率提升", YearStoryCategory.BREAKTHROUGH),
    UNBROKEN_RECORD("难以撼动的表现分纪录", YearStoryCategory.REGRET),
    SHORTEST_RECORD("刷新记录的西部快枪手", YearStoryCategory.RECORD),
    INVISIBLE_PROGRESS("稳步提升的底力", YearStoryCategory.BREAKTHROUGH),
    REPEATED_MISS("不同成绩也有相同的失误个数", YearStoryCategory.REGRET),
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
    val metricUnit: String? = null,
    /** 绘图模块右侧指标文案, 由服务端下发, 避免在前端硬编码. */
    val metricLabel: String? = null,
) {
    val title: String get() = type.title
    val category: YearStoryCategory get() = type.category
}

/**
 * 年度总结里的「今年新增最佳成绩」章节.
 *
 * 成绩来自 score API 的当前个人最佳, 只保留目标年内取得的成绩, 按 PP 降序取前 20 条.
 */
@JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy::class)
data class YearBestScores(
    val title: String = "今年新增最佳成绩",
    val description: String = "一年内获得的最佳成绩。此处只展示前 20 个。",
    val count: Int = 0,
    val metricUnit: String? = null,
    val metricLabel: String? = null,
    val scores: List<LazerScore> = emptyList(),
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
