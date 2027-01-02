package com.now.nowbot.service.messageServiceImpl

import com.now.nowbot.mapper.YearSummaryMapKey
import com.now.nowbot.mapper.YearSummaryRepository
import com.now.nowbot.mapper.YearSummaryScore
import com.now.nowbot.model.*
import com.now.nowbot.model.enums.OsuMode
import com.now.nowbot.model.enums.OsuMode.Companion.toOsuMode
import com.now.nowbot.model.osu.Beatmap
import com.now.nowbot.model.osu.LazerScore
import com.now.nowbot.service.osuApiService.OsuCalculateApiService
import com.now.nowbot.service.osuApiService.OsuBeatmapApiService
import com.now.nowbot.service.osuApiService.OsuScoreApiService
import com.now.nowbot.service.osuApiService.OsuUserApiService
import com.now.nowbot.throwable.botRuntimeException.NoSuchElementException
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.*
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min

private typealias YearStorySink = (YearStoryType, List<YearSummaryScore>, Map<String, Double>, String, Double, Long?) -> Unit

@Service
class YearSummaryService(
    private val repository: YearSummaryRepository,
    private val userApi: OsuUserApiService,
    private val botTotalsService: YearBotTotalsService,
    private val calculateApiService: OsuCalculateApiService,
    private val scoreApiService: OsuScoreApiService,
    private val beatmapApiService: OsuBeatmapApiService,
) {
    private val log = LoggerFactory.getLogger(YearSummaryService::class.java)

    fun summarize(
        userID: Long,
        year: Int = LocalDate.now(ZONE).year,
        asOf: Instant = Instant.now(),
        mode: OsuMode? = null,
        contactID: Long? = null,
    ): YearSummary {
        require(userID > 0) { "userID must be positive" }
        require(mode == null || mode.modeValue.toInt() in 0..3) { "mode must be explicit" }
        val requestedModes = mode?.let { listOf(it.modeValue) } ?: (0..3).map { it.toByte() }
        require(year in 2007..asOf.atZone(ZONE).year) { "year must be between 2007 and the cutoff year" }
        val profile = userApi.getOsuUser(userID, mode ?: OsuMode.DEFAULT)
        if (profile.userID != userID || profile.username.isBlank()) {
            throw NoSuchElementException.Player(userID.toString())
        }
        val start = LocalDate.of(year, 1, 1).atStartOfDay(ZONE).toInstant()
        val end = LocalDate.of(year + 1, 1, 1).atStartOfDay(ZONE).toInstant()
        val cutoff = minOf(end, asOf)
        val timeline =
            repository.findScores(userID, start.minusSeconds(86400), minOf(end.plusSeconds(REST_SECONDS), asOf))
                .filter { it.mode.toInt() in 0..3 }
                .distinctBy { it.id }
                .sortedWith(SCORE_ORDER)
        val annual = timeline.filter { it.endedAt in start..<cutoff }
        val eligibleModes = requestedModes.filter { requested -> annual.count { it.mode == requested } >= MIN_SCORES }
        val keys =
            annual.filter { it.mode in eligibleModes }.map { YearSummaryMapKey(it.beatmapID, it.mode) }.distinct()
        val history = if (keys.isEmpty()) emptyList() else repository.findHistory(userID, start, keys)
        val previousTop = if (keys.isEmpty()) emptyMap() else repository.findPreviousTopPp(userID, start)
        val sessions = split(timeline, false)
        val retries = split(timeline, true)
        val dailyByMode = eligibleModes.associateWith { mode ->
            repository.findDailyStats(
                userID, mode,
                LocalDate.of(year, 1, 1),
                LocalDate.of(year, 12, 31),
            ).map { snapshot ->
                YearDailyStats(
                    date = snapshot.date.toString(),
                    pp = snapshot.pp,
                    playCount = snapshot.playCount,
                    playTime = snapshot.playTime,
                    globalRank = snapshot.globalRank,
                    countryRank = snapshot.countryRank,
                    globalRankPercent = snapshot.globalRankPercent,
                )
            }
        }
        val modes = eligibleModes.map { mode ->
            calculateMode(
                mode, annual.filter { it.mode == mode }, history.filter { it.mode == mode },
                timeline, sessions, retries, start, cutoff, asOf, previousTop[mode] ?: 0.0,
                dailyByMode[mode] ?: emptyList(),
            )
        }
        val evidenceIDs = modes.flatMap { it.selectedStories }.flatMap { it.evidenceScoreIDs }.toHashSet()
        // 证据成绩必须全部来自当年, 历史成绩只用于纪录等基线计算.
        val evidence = annual.asSequence()
            .filter { it.id in evidenceIDs }.distinctBy { it.id }.toList()
        // 只补算即将展出的证据成绩缺失的 PP; 故事选择和统计仍使用库内 PP, 不改变整体计算成本.
        val evidenceScores = evidence.map { it.toLazerScore() }
        extendMissingBeatmaps(evidenceScores)
        calculateApiService.applyPPToScores(evidenceScores)
        val (bestScoreCount, bestScores) = fetchBestScores(userID, eligibleModes, start, cutoff)
        // 绘图模块会展示谱面别名, 传出去的 LazerScore 需要先补上 alias.
        beatmapApiService.applyAlias(evidenceScores)
        beatmapApiService.applyAlias(bestScores)
        // Bot 使用记录按调用者账号 (QQ/频道联系人) 统计, 与 osu! 账号无关.
        val botSummary = if (contactID == null) {
            YearBotStatistics.summarize(emptyList(), start, cutoff)
        } else {
            YearBotStatistics.summarize(repository.findBotCalls(contactID, start, cutoff), start, cutoff)
        }
        val botUsage = botSummary.usage.copy(
            topBids = enrichBotBidBeatmaps(botSummary.usage.topBids),
        )
        val botTotals = botTotalsService.get(year, asOf)
        val dailyMaxIncreases = dailyMaxIncreases(dailyByMode)
        val dailyDescriptions = dailyTips(dailyByMode)
        val botStories = botSummary.stories.map { story ->
            story.copy(
                metricUnit = botStoryMetricUnit(story.type),
                metricLabel = botStoryMetricLabel(story),
            )
        }
        val botSummaryStory = botSummary.summary?.let { story ->
            story.copy(
                metricUnit = botStoryMetricUnit(story.type),
                metricLabel = botStoryMetricLabel(story),
            )
        }
        return YearSummary(
            userID,
            profile.username,
            profile.avatarUrl.takeIf { it.isNotBlank() },
            year,
            ZONE.id,
            cutoff,
            RULE_VERSION,
            modes,
            requestedModes.filterNot { it in eligibleModes }.map { mode ->
                YearSummarySkippedMode(mode, annual.count { it.mode == mode }, "年内成绩不足 $MIN_SCORES 条")
            },
            dailyMaxIncreases = dailyMaxIncreases,
            dailyTips = dailyDescriptions,
            scores = evidenceScores,
            bestScores = YearBestScores(
                count = bestScoreCount,
                metricUnit = "x",
                metricLabel = "新增最佳成绩",
                scores = bestScores,
            ),
            bot = botUsage,
            botStories = botStories,
            botSummary = botSummaryStory,
            botTotals = botTotals,
            user = profile,
        )
    }

    /**
     * 按绘图模块的展示口径计算四个每日指标的最大单日变化及发生日期.
     *
     * 缺失或为 0 的数据沿用前一个有效值, 因此只比较相邻的有效快照; 开头没有有效值时忽略.
     * 多个模式合并比较, 与绘图模块原先跨所有曲线取最大增量保持一致.
     */
    private fun maxDelta(
        daily: List<YearDailyStats>,
        selector: (YearDailyStats) -> Double?,
        decrease: Boolean,
    ): YearDailyDelta {
        var max: Double? = null
        var date: String? = null
        var hasData = false
        var previous: Double? = null
        val snapshots = daily.associateBy { it.date }.values.sortedBy { it.date }
        for (snapshot in snapshots) {
            val current = selector(snapshot)?.takeIf { it.isFinite() && it > 0.0 } ?: continue
            hasData = true
            val last = previous
            if (last != null) {
                val change = if (decrease) last - current else current - last
                val currentMax = max
                if (change > 0.0 && (currentMax == null || change > currentMax)) {
                    max = change
                    date = snapshot.date
                }
            }
            previous = current
        }
        return if (!hasData) YearDailyDelta() else YearDailyDelta(max ?: 0.0, date)
    }

    private fun dailyMaxIncreases(dailyByMode: Map<Byte, List<YearDailyStats>>): YearDailyMaxIncreases {
        fun maxAcross(selector: (YearDailyStats) -> Double?, decrease: Boolean): YearDailyDelta {
            var max: Double? = null
            var date: String? = null
            var hasData = false
            dailyByMode.values.forEach { daily ->
                val delta = maxDelta(daily, selector, decrease)
                val value = delta.value ?: return@forEach
                hasData = true
                val currentMax = max
                if (value > 0.0 && (currentMax == null || value > currentMax)) {
                    max = value
                    date = delta.date
                }
            }
            return if (!hasData) YearDailyDelta() else YearDailyDelta(max ?: 0.0, date)
        }
        return YearDailyMaxIncreases(
            pp = maxAcross({ it.pp }, false),
            playCount = maxAcross({ it.playCount?.toDouble() }, false),
            playTime = maxAcross({ it.playTime?.takeIf { time -> time > 0 }?.div(3600.0) }, false),
            globalRank = maxAcross({ it.globalRank?.toDouble() }, true),
        )
    }

    private fun dailyTips(dailyByMode: Map<Byte, List<YearDailyStats>>): Map<String, List<String>> {
        val pp = mutableListOf<String>()
        val playCount = mutableListOf<String>()
        val playTime = mutableListOf<String>()
        val globalRank = mutableListOf<String>()

        fun firstValue(snapshots: List<YearDailyStats>, selector: (YearDailyStats) -> Double?): Double? {
            for (snapshot in snapshots) {
                val value = selector(snapshot)?.takeIf { it.isFinite() && it > 0.0 }
                if (value != null) return value
            }
            return null
        }

        fun lastValue(snapshots: List<YearDailyStats>, selector: (YearDailyStats) -> Double?): Double? {
            for (index in snapshots.indices.reversed()) {
                val value = selector(snapshots[index])?.takeIf { it.isFinite() && it > 0.0 }
                if (value != null) return value
            }
            return null
        }

        fun deltaSuffix(delta: YearDailyDelta, verb: String, unit: String): String {
            val value = delta.value ?: return ""
            if (value <= 0.0 || delta.date == null) return ""
            return "，${verb} ${decimalText(value)} $unit（${delta.date}）"
        }

        dailyByMode.forEach { (mode, daily) ->
            if (daily.isEmpty()) return@forEach
            val name = modeName(mode)
            val snapshots = daily.sortedBy { it.date }
            val ppSelector = { snapshot: YearDailyStats -> snapshot.pp }
            val countSelector = { snapshot: YearDailyStats -> snapshot.playCount?.toDouble() }
            val timeSelector = { snapshot: YearDailyStats ->
                snapshot.playTime?.takeIf { time -> time > 0 }?.div(3600.0)
            }
            val rankSelector = { snapshot: YearDailyStats -> snapshot.globalRank?.toDouble() }

            val firstPp = firstValue(snapshots, ppSelector)
            val lastPp = lastValue(snapshots, ppSelector)
            if (firstPp != null && lastPp != null) {
                pp += "$name 的表现分从 ${decimalText(firstPp)} 涨到 ${
                    decimalText(lastPp)
                }${deltaSuffix(maxDelta(daily, ppSelector, false), "单日最多", "表现分")}。"
            }

            val lastCount = lastValue(snapshots, countSelector)
            if (lastCount != null) {
                playCount += "$name 的游玩次数累计到 ${countText(lastCount.toLong())}${
                    deltaSuffix(maxDelta(daily, countSelector, false), "单日最多", "次")
                }。"
            }

            val lastTime = lastValue(snapshots, timeSelector)
            if (lastTime != null) {
                val timeDelta = maxDelta(daily, timeSelector, false)
                val timeDeltaValue = timeDelta.value
                playTime += if (timeDeltaValue != null && timeDeltaValue > 24.0) {
                    "这一天的记录，打破了一天24小时的物理规律。也许是数据有问题..."
                } else {
                    "$name 的游玩时长累计到 ${decimalText(lastTime)} 小时${
                        deltaSuffix(timeDelta, "单日最多", "小时")
                    }。"
                }
            }

            val latestRank = snapshots.lastOrNull {
                (it.globalRank ?: 0L) > 0L || (it.countryRank ?: 0L) > 0L ||
                        (it.globalRankPercent ?: 0.0) > 0.0
            }
            if (latestRank != null) {
                val values = mutableListOf<String>()
                if ((latestRank.globalRank ?: 0L) > 0L) values += "全球 #${countText(latestRank.globalRank!!)}"
                if ((latestRank.countryRank ?: 0L) > 0L) values += "国家 #${countText(latestRank.countryRank!!)}"
                val percent = percentText(latestRank.globalRankPercent ?: 0.0)
                if (percent.isNotEmpty()) values += "前 $percent%"
                if (values.isNotEmpty()) {
                    globalRank += "$name 最新排名：${values.joinToString("，")}${
                        deltaSuffix(maxDelta(daily, rankSelector, true), "单日最多提升", "名")
                    }。"
                }
            }
        }

        return linkedMapOf(
            "pp" to pp,
            "play_count" to playCount,
            "play_time" to playTime,
            "global_rank" to globalRank,
        )
    }

    private fun modeName(mode: Byte): String = when (mode.toInt()) {
        0 -> "osu!"
        1 -> "osu!taiko"
        2 -> "osu!catch"
        3 -> "osu!mania"
        else -> "osu!"
    }

    private fun decimalText(value: Double): String {
        val formatted = String.format(Locale.ROOT, "%,.2f", value)
        return if (formatted.contains('.')) formatted.trimEnd('0').trimEnd('.') else formatted
    }

    private fun countText(value: Long): String = String.format(Locale.US, "%,d", value)

    private fun percentText(value: Double): String {
        if (!value.isFinite() || value <= 0.0) return ""
        val fixed = String.format(Locale.ROOT, if (value >= 1.0) "%.2f" else "%.4f", value)
        return fixed.trimEnd('0').trimEnd('.')
    }

    private fun calculateMode(
        mode: Byte,
        scores: List<YearSummaryScore>,
        history: List<YearSummaryScore>,
        timeline: List<YearSummaryScore>,
        sessions: List<List<YearSummaryScore>>,
        retrySegments: List<List<YearSummaryScore>>,
        start: Instant,
        cutoff: Instant,
        asOf: Instant,
        previousTop: Double,
        daily: List<YearDailyStats>,
    ): YearModeSummary {
        val annualIDs = scores.mapTo(mutableSetOf()) { it.id }
        val candidates = mutableMapOf<YearStoryType, MutableList<YearStory>>()
        val modeSessions =
            sessions.map { segment -> segment.filter { it.mode == mode && it.endedAt >= start && it.endedAt < cutoff } }
                .filter { it.isNotEmpty() }
        val retries =
            retrySegments.map { segment -> segment.filter { it.mode == mode && it.endedAt >= start && it.endedAt < cutoff } }
                .filter { it.size >= 3 }
        val sessionByScore = modeSessions.flatMap { session -> session.map { it.id to session.first().id } }.toMap()
        val records = recordImprovements(scores, history)
        val nextByID = timeline.zipWithNext().associate { it.first.id to it.second }
        val ppThreshold = scores.filter { it.competitive() }.map { it.pp }.sorted().let {
            if (it.isEmpty()) Double.POSITIVE_INFINITY else it[((it.size - 1) * 0.8).toInt()]
        }

        fun add(
            type: YearStoryType,
            evidence: List<YearSummaryScore>,
            metrics: Map<String, Double>,
            description: String,
            quality: Double,
            beatmapID: Long? = evidence.firstOrNull()?.beatmapID,
        ) {
            if (evidence.isEmpty()) return
            // 每项故事的证据都必须是当年成绩, 不能引用跨年历史成绩.
            if (evidence.any { it.id !in annualIDs }) return
            val bucket = candidates.getOrPut(type) { mutableListOf() }
            if (bucket.size == 3 && quality < bucket.minOf { it.quality }) return
            val ordered = evidence.distinctBy { it.id }.sortedWith(SCORE_ORDER)
            val evidenceSessions = ordered.map { sessionByScore[it.id] }.distinct()
            bucket += YearStory(
                type, beatmapID, ordered.first().endedAt, ordered.last().endedAt,
                ordered.map { it.id },
                metrics, description, quality.coerceIn(0.0, 100.0),
                evidenceSessions.singleOrNull(),
            )
            bucket.sortWith(compareByDescending<YearStory> { it.quality }.thenByDescending { storyTieBreak(it) }
                .thenBy { it.lastScoreEndedAt })
            if (bucket.size > 3) bucket.removeAt(bucket.lastIndex)
        }

        scores.groupBy { it.beatmapID }.values.sortedByDescending { it.size }.take(3).forEach { plays ->
            val days = plays.map { it.day() }.distinct().size
            add(
                YearStoryType.MOST_PLAYED, plays, mapOf("attempts" to plays.size.toDouble(), "days" to days.toDouble()),
                "${plays.size} 条成绩，$days 天活跃。",
                25.0 + strength(plays.size.toDouble(), 100.0) * 35 + strength(days.toDouble(), 20.0) * 15
            )
        }
        scores.maxByOrNull { (it.endedAt.atZone(ZONE).toLocalTime().toSecondOfDay() + 64800) % 86400 }?.let { latest ->
            val time = latest.endedAt.atZone(ZONE).toLocalTime()
            val shifted = (time.toSecondOfDay() + 64800) % 86400
            val night = shifted >= 43200
            add(
                YearStoryType.LATEST_PLAY, listOf(latest), mapOf("localSecondOfDay" to time.toSecondOfDay().toDouble()),
                "最晚的一条成绩记录时间：${latest.endedAt.atZone(ZONE).format(TIME_FORMAT)}。",
                if (night) 55.0 + (shifted - 43200) / 43200.0 * 40.0 else 25.0,
            )
        }
        scores.filter { it.competitive() && it.nearFullCombo() && it.pp >= ppThreshold }.forEach { score ->
            add(
                YearStoryType.MOST_REGRETFUL, listOf(score),
                mapOf("misses" to score.misses!!.toDouble(), "pp" to score.pp, "accuracy" to score.accuracy),
                "${number(score.pp)} 表现分，准确率 ${number(score.accuracy * 100)}%，${score.misses} 个失误。",
                60.0 + (4 - score.misses) * 5 + strength(score.pp, max(ppThreshold, 1.0)) * 10,
            )
        }

        retries.forEach { segment ->
            val first = segment.first()
            val last = segment.last()
            val passed = segment.filter { it.validPass() }
            val best = passed.maxWithOrNull(PERFORMANCE_ORDER)
            val minutes = Duration.between(first.endedAt, last.endedAt).seconds / 60.0
            add(
                YearStoryType.MOST_RETRIES, segment,
                mapOf("attempts" to segment.size.toDouble(), "elapsedMinutes" to minutes),
                "${first.endedAt.atZone(ZONE).format(TIME_FORMAT)} 至 ${
                    last.endedAt.atZone(ZONE).format(TIME_FORMAT)
                }，连续 ${segment.size} 条成绩。",
                45 + strength(segment.size.toDouble(), 30.0) * 45
            )
            if (segment.size >= 5 && best?.id == last.id && passed.dropLast(1)
                    .none { PERFORMANCE_ORDER.compare(it, last) >= 0 }
            ) {
                add(
                    YearStoryType.LAST_TRY_BEST, segment, mapOf("attempts" to segment.size.toDouble()),
                    "年内本段 ${segment.size} 条成绩，末次通过准确率 ${number(last.accuracy * 100)}%，为本段通过最高。",
                    60 + strength(segment.size.toDouble(), 30.0) * 35
                )
            }
            if (best != null) {
                val failedBefore = segment.takeWhile { it.id != best.id }.count { !it.passed }
                val gain =
                    if (first.endedAt < best.endedAt) best.accuracy - first.accuracy else 0.0
                if ((!first.passed && failedBefore >= 2) || gain >= 0.02) {
                    val description = if (!first.passed && failedBefore >= 2) {
                        "在连续失败了 $failedBefore 次后，终于刷新了谱面同模组的表现分记录。通过准确率 ${number(best.accuracy * 100)}%。"
                    } else {
                        "准确率提升：${number(first.accuracy * 100)}% -> ${
                            number(
                                best.accuracy * 100
                            )
                        }%。"
                    }
                    add(
                        YearStoryType.COMEBACK, listOf(first, best),
                        mapOf("failedBeforeBest" to failedBefore.toDouble(), "accuracyGain" to gain), description,
                        55 + strength(failedBefore.toDouble(), 10.0) * 20 + strength(gain, 0.08) * 25
                    )
                }
            }
        }

        scores.zipWithNext().forEach { (before, after) ->
            if (before.key() == after.key() && before.nearFullCombo() &&
                nextByID[before.id]?.id == after.id && after.passed && after.durationSeconds() != null
            ) {
                val gap = seconds(before, after) - after.durationSeconds()!!
                if (gap in 0.0..60.0) {
                    add(
                        YearStoryType.IMMEDIATE_RETRY, listOf(before, after),
                        mapOf("estimatedRestartSeconds" to gap, "misses" to before.misses!!.toDouble()),
                        "你先打出了一个 ${before.misses} 失误的成绩，随后又重试并通过了。准确率 ${number(after.accuracy * 100)}%。",
                        60 + (60 - gap) / 6,
                    )
                }
            }
        }

        modeSessions.forEach { session ->
            val last = session.last()
            val next = nextByID[last.id]
            val knownRest = Duration.between(last.endedAt, minOf(asOf, next?.endedAt ?: asOf)).seconds >= REST_SECONDS
            if (last.id in records && session.size >= 3 && knownRest) {
                add(
                    YearStoryType.CLOCK_OUT, session,
                    mapOf("attempts" to session.size.toDouble(), "recordPpGain" to records.getValue(last.id)),
                    "在连续获得 ${session.size} 条成绩后，终于刷新了谱面同模组的表现分记录。然后你就去休息了。",
                    65 + strength(session.size.toDouble(), 30.0) * 25
                )
            }
            val streak = mutableListOf<YearSummaryScore>()
            fun saveStreak() {
                if (streak.size >= 3) {
                    add(
                        YearStoryType.PP_STREAK, streak.toList(), mapOf("recordCount" to streak.size.toDouble()),
                        "在连续获得 ${streak.size} 条成绩后，终于刷新了谱面同模组的表现分记录。",
                        65 + strength(streak.size.toDouble(), 8.0) * 30, beatmapID = null
                    )
                }
            }
            session.forEach { score ->
                if (score.id !in records) {
                    saveStreak()
                    streak.clear()
                } else {
                    val duplicate = streak.indexOfFirst { it.beatmapID == score.beatmapID }
                    if (duplicate >= 0) {
                        saveStreak()
                        streak.subList(0, duplicate + 1).clear()
                    }
                    streak += score
                }
            }
            saveStreak()
        }

        val grouped = (history + scores).distinctBy { it.id }.groupBy { it.key() }
        grouped.values.forEach { values ->
            val plays = values.sortedWith(SCORE_ORDER)
            addLongTermStories(plays, start, cutoff, ::add)
        }
        addDailyStories(scores, ::add)
        addMilestones(scores, previousTop, ::add)
        addShortRecords(scores, history, ::add)

        val retained = candidates.values.flatten()
            .sortedWith(compareByDescending<YearStory> { it.quality }.thenBy { it.type.ordinal }
                .thenByDescending { storyTieBreak(it) }.thenBy { it.lastScoreEndedAt })
        // 先用完整成绩去重, 展示时只保留有代表性的记录.
        val selected = selectStories(retained).map { story ->
            val ids = story.evidenceScoreIDs
            val samples = when (story.type) {
                YearStoryType.CLOCK_OUT, YearStoryType.LAST_TRY_BEST -> listOf(ids.last())
                YearStoryType.COMEBACK, YearStoryType.REVENGE, YearStoryType.FORMER_LIMIT -> ids.takeLast(2)
                else -> if (ids.size > 2) listOf(ids.first(), ids.last()) else ids
            }
            story.copy(
                evidenceScoreIDs = samples,
                metricUnit = storyMetricUnit(story.type),
                metricLabel = storyMetricLabel(story),
            )
        }
        val dailyCounts = scores.groupingBy { it.day() }.eachCount().toSortedMap()
        val beatmapCount = scores.map { it.beatmapID }.distinct().size
        return YearModeSummary(
            mode, scores.size, scores.count { it.passed }, beatmapCount,
            dailyCounts.size, modeSessions.size, retries.size,
            "${scores.size} 条成绩，$beatmapCount 张谱面，${dailyCounts.size} 天活跃。",
            activity(dailyCounts, cutoff), selected,
            daily,
        )
    }

    private fun addLongTermStories(
        plays: List<YearSummaryScore>,
        start: Instant,
        cutoff: Instant,
        add: YearStorySink,
    ) {
        fun annual(score: YearSummaryScore) = score.endedAt in start..<cutoff
        val firstPassIndex = plays.indexOfFirst { it.validPass() }
        if (firstPassIndex >= 0) {
            val firstPass = plays[firstPassIndex]
            val failures = plays.take(firstPassIndex).filter { !it.passed }
            val lastFailure = failures.lastOrNull()
            if (annual(firstPass) && failures.size >= 3 && lastFailure != null) {
                val days = Duration.between(lastFailure.endedAt, firstPass.endedAt).toDays()
                if (days >= 30) emit(
                    add, YearStoryType.REVENGE, listOf(failures.first(), lastFailure, firstPass),
                    mapOf("previousFailures" to failures.size.toDouble(), "daysAway" to days.toDouble()),
                    "在通过这张谱面前，共失败 ${failures.size} 次。距离上一次失败成绩 $days 天，通过成绩的准确率 ${number(firstPass.accuracy * 100)}%。",
                    65 + strength(days.toDouble(), 180.0) * 15 + strength(failures.size.toDouble(), 20.0) * 15
                )
            }
            if (failures.size >= 3) {
                for (index in firstPassIndex + 1 until plays.size) {
                    val comeback = plays[index]
                    val days = Duration.between(plays[index - 1].endedAt, comeback.endedAt).toDays()
                    if (annual(comeback) && days >= 30 && comeback.validPass() && comeback.accuracy >= firstPass.accuracy + 0.005) {
                        emit(
                            add, YearStoryType.FORMER_LIMIT, listOf(failures.first(), firstPass, comeback),
                            mapOf(
                                "initialAttempts" to (firstPassIndex + 1).toDouble(), "daysAway" to days.toDouble(),
                                "accuracyGain" to comeback.accuracy - firstPass.accuracy
                            ),
                            "在失败了 $firstPassIndex 后，第 ${firstPassIndex + 1} 次终于通过了。距离上一次失败成绩 $days 天，通过成绩的准确率 ${
                                number(
                                    firstPass.accuracy * 100
                                )
                            }% -> ${number(comeback.accuracy * 100)}%。",
                            65 + strength(
                                failures.size.toDouble(),
                                20.0
                            ) * 15 + strength(comeback.accuracy - firstPass.accuracy, 0.05) * 15
                        )
                    }
                }
            }
        }

        var closeIndex: Int? = null
        for ((index, score) in plays.withIndex()) {
            if (!score.validPass()) continue
            if (score.perfect) {
                val near = closeIndex
                if (annual(score) && near != null && index - near >= 5) {
                    emit(
                        add, YearStoryType.FINAL_STEP, listOf(plays[near], score),
                        mapOf("attemptsAfterNear" to (index - near).toDouble(), "targetFullCombo" to 1.0),
                        "在打出多个偶现失误的成绩后，第 ${index - near} 条成绩达成全连。",
                        60 + strength((index - near).toDouble(), 40.0) * 35
                    )
                }
                break
            }
            if (closeIndex == null && score.nearFullCombo()) closeIndex = index
        }

        var bestPp: YearSummaryScore? = null
        var challenges = 0
        var lastChallenge: YearSummaryScore? = null
        var accuracyBest: YearSummaryScore? = null
        plays.forEach { score ->
            if (score.competitive()) {
                val previous = bestPp
                if (previous == null || score.pp > previous.pp + EPSILON) {
                    bestPp = score
                    challenges = 0
                    lastChallenge = null
                } else if (annual(score)) {
                    challenges++
                    lastChallenge = score
                }
            } else if (annual(score) && bestPp != null && !score.passed) {
                challenges++
                lastChallenge = score
            }
            if (score.competitive()) {
                val previous = accuracyBest
                if (annual(score) && previous != null && score.accuracy >= previous.accuracy + 0.005 &&
                    score.pp <= previous.pp + EPSILON && previous.misses != null && score.misses != null &&
                    previous.misses - score.misses >= 2
                ) {
                    emit(
                        add, YearStoryType.INVISIBLE_PROGRESS, listOf(previous, score),
                        mapOf(
                            "accuracyGain" to score.accuracy - previous.accuracy,
                            "missesReduced" to (previous.misses - score.misses).toDouble(),
                            "ppChange" to score.pp - previous.pp
                        ),
                        "表现分未增加，失误：${previous.misses} -> ${score.misses} 个，准确率：${number(previous.accuracy * 100)}% -> ${
                            number(
                                score.accuracy * 100
                            )
                        }%。",
                        65 + strength((previous.misses - score.misses).toDouble(), 10.0) * 25
                    )
                }
                if (previous == null || score.accuracy > previous.accuracy) accuracyBest = score
            }
        }
        val record = bestPp
        val last = lastChallenge
        if (record != null && last != null && challenges >= 5 && Duration.between(record.endedAt, last.endedAt)
                .toDays() >= 30
        ) {
            emit(
                add, YearStoryType.UNBROKEN_RECORD, listOf(record, last),
                mapOf(
                    "unsuccessfulChallenges" to challenges.toDouble(), "recordPp" to record.pp,
                    "daysUnbroken" to Duration.between(record.endedAt, last.endedAt).toDays().toDouble()
                ),
                "$challenges 次的后续尝试，均未超过 ${
                    record.endedAt.atZone(ZONE).format(DATE_FORMAT)
                } 打出的 ${number(record.pp)} 表现分纪录。",
                60 + strength(challenges.toDouble(), 40.0) * 30
            )
        }
        plays.filter { annual(it) && it.nearFullCombo() }.groupBy { it.misses }.forEach { (misses, attempts) ->
            if (attempts.size >= 3) emit(
                add, YearStoryType.REPEATED_MISS, attempts,
                mapOf("misses" to misses!!.toDouble(), "repetitions" to attempts.size.toDouble()),
                "同图同 Mod 共 ${attempts.size} 次 $misses miss 通过。",
                50 + strength(attempts.size.toDouble(), 15.0) * 40
            )
        }
    }

    private fun addDailyStories(scores: List<YearSummaryScore>, add: YearStorySink) {
        scores.filter { it.validPass() }.groupBy { it.key() to it.day() }.values.forEach { plays ->
            val worst = plays.minByOrNull { it.accuracy } ?: return@forEach
            val best = plays.maxByOrNull { it.accuracy } ?: return@forEach
            val gain = best.accuracy - worst.accuracy
            if (gain >= 0.03 && worst.endedAt < best.endedAt) {
                emit(
                    add, YearStoryType.TWO_SELVES, listOf(worst, best),
                    mapOf("accuracyGain" to gain, "attemptsThatDay" to plays.size.toDouble()),
                    "同图同 Mod 单日通过准确率 ${number(worst.accuracy * 100)}% -> ${number(best.accuracy * 100)}%。",
                    55 + strength(gain, 0.12) * 35
                )
            }
        }
    }

    private fun addMilestones(scores: List<YearSummaryScore>, previousTop: Double, add: YearStorySink) {
        val competitive = scores.filter { it.competitive() }
        val maximum = competitive.maxOfOrNull { it.pp } ?: return
        val firstTarget = max(100, ((previousTop / 100).toInt() + 1) * 100)
        for (target in firstTarget..min(maximum.toInt(), 10000) step 100) {
            val crossingIndex = competitive.indexOfFirst { it.pp >= target }
            if (crossingIndex < 0) continue
            val crossing = competitive[crossingIndex]
            val excess = crossing.pp - target
            if (excess <= 5.0) {
                emit(
                    add, YearStoryType.BARELY_CROSSED, listOf(crossing),
                    mapOf("targetPp" to target.toDouble(), "excessPp" to excess),
                    "${number(crossing.pp)} 表现分，超出 $target 表现分 ${number(excess)}。",
                    70 + (5 - excess) * 4,
                )
            }
            val nearIndex = competitive.indexOfFirst { it.pp >= target * 0.95 && it.pp < target }
            if (nearIndex in 0 until crossingIndex && crossingIndex - nearIndex >= 10) {
                emit(
                    add, YearStoryType.FINAL_STEP, listOf(competitive[nearIndex], crossing),
                    mapOf(
                        "targetPp" to target.toDouble(),
                        "passedAttemptsAfterNear" to (crossingIndex - nearIndex).toDouble()
                    ),
                    "首次达到 $target 表现分的 95% 后，第 ${crossingIndex - nearIndex} 条通过成绩终于达到 $target 表现分。",
                    60 + strength((crossingIndex - nearIndex).toDouble(), 100.0) * 35,
                    beatmapID = null
                )
            }
        }
    }

    private fun addShortRecords(scores: List<YearSummaryScore>, history: List<YearSummaryScore>, add: YearStorySink) {
        val best =
            history.filter { it.competitive() }.groupBy { it.key() }.mapValues { (_, plays) -> plays.maxOf { it.pp } }
                .toMutableMap()
        val previousRecords = history.filter { it.competitive() }.groupBy { it.key() }
            .mapValues { (_, plays) -> plays.maxBy { it.pp } }.toMutableMap()
        scores.filter { it.competitive() }.forEach { score ->
            val key = score.key()
            val previousPp = best[key]
            if (previousPp == null || score.pp > previousPp + EPSILON) {
                val previous = previousRecords[key]
                if (previous != null && previousPp != null) {
                    val elapsed = seconds(previous, score)
                    if (elapsed in 1.0..1800.0) {
                        emit(
                            add, YearStoryType.SHORTEST_RECORD, listOf(previous, score),
                            mapOf("recordLifetimeSeconds" to elapsed, "ppGain" to score.pp - previous.pp),
                            "和上个同谱面同模组的成绩间隔 ${elapsed.toLong()} 秒，却提高了 ${number(score.pp - previous.pp)} 表现分。",
                            65 + (1 - elapsed / 1800) * 25
                        )
                    }
                }
                previousRecords[key] = score
                best[key] = score.pp
            }
        }
    }

    private fun emit(
        add: YearStorySink,
        type: YearStoryType,
        evidence: List<YearSummaryScore>,
        metrics: Map<String, Double>,
        description: String,
        quality: Double,
        beatmapID: Long? = evidence.firstOrNull()?.beatmapID,
    ) = add(type, evidence, metrics, description, quality, beatmapID)

    /**
     * 年度总结「今年新增最佳成绩」章节的数据.
     *
     * 通过 score API 拉取当前个人最佳, 只保留目标年内取得的成绩, 按 PP 降序取前 20 条.
     * ranking 由 score API 按原始 BP 列表位置固定, 筛选后保持不变.
     */
    private fun fetchBestScores(
        userID: Long,
        modes: List<Byte>,
        start: Instant,
        cutoff: Instant,
    ): Pair<Int, List<LazerScore>> {
        val best = modes.flatMap { mode ->
            runCatching {
                scoreApiService.getBestScores(userID, mode.toOsuMode(), 0, BEST_FETCH_LIMIT)
            }.onFailure {
                log.warn("年度总结获取个人最佳失败: userID={}, mode={}", userID, mode, it)
            }.getOrDefault(emptyList())
                .filter { score ->
                    val endedAt = score.endedTime.toInstant()
                    endedAt in start..<cutoff
                }
        }
            .sortedByDescending { it.pp }
            .distinctBy { it.scoreID }
        return best.size to best
            .take(BEST_SCORE_LIMIT)
    }

    /**
     * 补全年度总结里缺少谱面的成绩.
     *
     * 成绩来自 tachyon_score, 谱面信息由 LEFT JOIN 本地 osu_beatmap / osu_mapset 得到;
     * 本地没有收录过的谱面会整条缺失, 但成绩本身带有 beatmap ID, 可以直接向 osu API 获取.
     * 补全后的谱面会被写回数据库, 下次读取时就不会再缺.
     * best_scores 来自 score API, 谱面必然完整, 不在这里处理.
     */
    private fun extendMissingBeatmaps(scores: Collection<LazerScore>) {
        val missing = scores.filter { score ->
            score.beatmap.beatmapID <= 0L ||
                    score.beatmap.beatmapsetID <= 0L ||
                    score.beatmap.difficultyName.isBlank() ||
                    score.beatmapset.title.isBlank() ||
                    score.beatmapset.covers.cover.isBlank()
        }
        if (missing.isEmpty()) return

        runCatching { beatmapApiService.applyBeatmapExtendFromAPI(missing) }
            .onFailure {
                log.warn(
                    "年度总结：补全缺失谱面失败, beatmapIDs={}",
                    missing.map { score -> score.beatmapID },
                    it,
                )
            }
    }

    private fun split(scores: List<YearSummaryScore>, retry: Boolean): List<List<YearSummaryScore>> {
        val segments = mutableListOf<MutableList<YearSummaryScore>>()
        scores.forEach { score ->
            val previous = segments.lastOrNull()?.last()
            val limit = if (retry) (score.durationSeconds() ?: 0.0) + 180 else (score.durationSeconds() ?: 0.0) + 1800
            if (previous == null || previous.mode != score.mode ||
                (retry && previous.key() != score.key()) || seconds(previous, score) > limit
            ) {
                segments += mutableListOf(score)
            } else {
                segments.last() += score
            }
        }
        return segments
    }

    private fun recordImprovements(scores: List<YearSummaryScore>, history: List<YearSummaryScore>): Map<Long, Double> {
        val best =
            history.filter { it.competitive() }.groupBy { it.key() }.mapValues { (_, plays) -> plays.maxOf { it.pp } }
                .toMutableMap()
        val records = mutableMapOf<Long, Double>()
        scores.filter { it.competitive() }.forEach { score ->
            val previous = best[score.key()]
            if (previous != null && score.pp > previous + EPSILON) records[score.id] = score.pp - previous
            best[score.key()] = max(previous ?: 0.0, score.pp)
        }
        return records
    }

    private fun storyTieBreak(story: YearStory): Double = with(story.metrics) {
        get("attempts") ?: get("repetitions") ?: get("unweightedRecordPpGain") ?: get("pp") ?: get("accuracyGain")
        ?: get("recordCount") ?: get("daysAway") ?: 0.0
    }

    private fun storyMetricUnit(type: YearStoryType): String? = when (type) {
        YearStoryType.MOST_PLAYED,
        YearStoryType.MOST_RETRIES,
        YearStoryType.LAST_TRY_BEST,
        YearStoryType.PP_STREAK,
        YearStoryType.FINAL_STEP,
        -> "x"

        YearStoryType.REVENGE,
        YearStoryType.UNBROKEN_RECORD,
        -> "d"

        YearStoryType.IMMEDIATE_RETRY -> "s"

        else -> null
    }

    private fun botStoryMetricUnit(type: YearBotStoryType): String? = when (type) {
        YearBotStoryType.BOT_USAGE,
        YearBotStoryType.MOST_USED_SERVICE,
        YearBotStoryType.BUSIEST_BOT_DAY,
        YearBotStoryType.BOT_NIGHT_OWL,
        YearBotStoryType.BOT_SERVICE_EXPLORER,
        YearBotStoryType.BOT_SESSION_COMPANION,
        YearBotStoryType.BOT_BIDS,
        -> "x"

        YearBotStoryType.BOT_STREAK,
        YearBotStoryType.BOT_ACTIVE_DAYS,
        YearBotStoryType.BOT_RETURN_AFTER_GAP,
        -> "d"

        YearBotStoryType.BOT_PEAK_HOUR -> "h"

        else -> null
    }

    private fun storyMetricLabel(story: YearStory): String? =
        storyMetricLabels(story.type).firstOrNull { story.metrics.containsKey(it.first) }?.second

    private fun storyMetricLabels(type: YearStoryType): List<Pair<String, String>> = when (type) {
        YearStoryType.MOST_PLAYED -> listOf(
            "attempts" to "游玩次数",
            "days" to "游玩天数",
        )

        YearStoryType.MOST_RETRIES -> listOf(
            "attempts" to "连续重试次数",
            "elapsedMinutes" to "连续重试时长",
        )

        YearStoryType.LATEST_PLAY -> listOf("localSecondOfDay" to "成绩结束时间")
        YearStoryType.MOST_REGRETFUL -> listOf(
            "pp" to "谱面表现分",
            "accuracy" to "准确率",
            "misses" to "失误数",
        )

        YearStoryType.CLOCK_OUT -> listOf("recordPpGain" to "同谱面同模组的表现分提升")
        YearStoryType.IMMEDIATE_RETRY -> listOf("estimatedRestartSeconds" to "重试间隔")
        YearStoryType.COMEBACK -> listOf("accuracyGain" to "准确率提升")
        YearStoryType.LAST_TRY_BEST -> listOf("attempts" to "挑战次数")
        YearStoryType.REVENGE -> listOf("daysAway" to "回访间隔")
        YearStoryType.FORMER_LIMIT -> listOf("accuracyGain" to "准确率提升")
        YearStoryType.PP_STREAK -> listOf("recordCount" to "连续刷新纪录谱面数")
        YearStoryType.FINAL_STEP -> listOf(
            "attemptsAfterNear" to "达成全连所需次数",
            "passedAttemptsAfterNear" to "通过前多次失败的次数",
        )

        YearStoryType.BARELY_CROSSED -> listOf("targetPp" to "目标表现分")
        YearStoryType.TWO_SELVES -> listOf("accuracyGain" to "准确率提升")
        YearStoryType.UNBROKEN_RECORD -> listOf("daysUnbroken" to "纪录保持天数")
        YearStoryType.SHORTEST_RECORD -> listOf("ppGain" to "表现分纪录提升")
        YearStoryType.INVISIBLE_PROGRESS -> listOf("accuracyGain" to "准确率提升")
        YearStoryType.REPEATED_MISS -> listOf("repetitions" to "相同失误数")
    }

    private fun botStoryMetricLabel(story: YearBotStory): String? =
        botStoryMetricLabels(story.type).firstOrNull { story.metrics.containsKey(it.first) }?.second

    private fun botStoryMetricLabels(type: YearBotStoryType): List<Pair<String, String>> = when (type) {
        YearBotStoryType.MOST_USED_SERVICE -> listOf(
            "calls" to "全年调用",
            "share" to "调用占比",
        )

        YearBotStoryType.BUSIEST_BOT_DAY -> listOf("calls" to "单日调用")
        YearBotStoryType.BOT_STREAK -> listOf("days" to "连续使用")
        YearBotStoryType.BOT_ACTIVE_DAYS -> listOf("days" to "使用天数")
        YearBotStoryType.BOT_PEAK_HOUR -> listOf(
            "hour" to "最常用时段",
            "calls" to "该时段调用",
            "share" to "该时段占比",
        )

        YearBotStoryType.BOT_NIGHT_OWL -> listOf(
            "calls" to "凌晨调用",
            "share" to "凌晨占比",
        )

        YearBotStoryType.BOT_SERVICE_EXPLORER -> listOf(
            "services" to "使用功能",
            "oneTimeServices" to "只使用一次",
        )

        YearBotStoryType.BOT_SESSION_COMPANION -> listOf(
            "callsInTopSession" to "最活跃群聊/单聊中的调用",
            "sessions" to "使用群聊/单聊",
        )

        YearBotStoryType.BOT_RETURN_AFTER_GAP -> listOf("gapDays" to "停用间隔")
        YearBotStoryType.BOT_MONTHLY_CHAMPION -> listOf(
            "month" to "最活跃月份",
            "calls" to "当月调用",
            "share" to "当月占比",
        )

        YearBotStoryType.BOT_USAGE -> listOf("total_calls" to "全年调用")
        YearBotStoryType.BOT_BIDS -> listOf("distinctBids" to "涉及到的谱面数量")
    }

    private fun enrichBotBidBeatmaps(bids: List<YearBotBidUsage>): List<YearBotBidUsage> {
        if (bids.isEmpty()) return bids
        val beatmaps = runCatching {
            beatmapApiService.getBeatmaps(bids.map { it.beatmapID })
        }.onFailure {
            log.warn("年度总结：获取谱面信息失败", it)
        }.getOrDefault(emptyList()).associateBy { it.beatmapID }
        return bids.map { bid ->
            val beatmap = beatmaps[bid.beatmapID] ?: return@map bid
            bid.copy(beatmap = beatmap.toYearSummaryBeatmap())
        }
    }

    private fun Beatmap.toYearSummaryBeatmap(): YearSummaryBeatmap {
        val set = beatmapset
        val covers = set?.covers
        return YearSummaryBeatmap(
            beatmapID = beatmapID,
            beatmapsetID = beatmapsetID.takeIf { it > 0L } ?: set?.beatmapsetID,
            title = set?.title?.takeIf { it.isNotBlank() },
            artist = set?.artist?.takeIf { it.isNotBlank() },
            version = difficultyName.takeIf { it.isNotBlank() },
            creator = set?.creator?.takeIf { it.isNotBlank() },
            starRating = starRating.takeIf { it.isFinite() },
            coverUrl = covers?.list2x?.takeIf { it.isNotBlank() }
                ?: covers?.list?.takeIf { it.isNotBlank() }
                ?: covers?.cover2x?.takeIf { it.isNotBlank() }
                ?: covers?.cover?.takeIf { it.isNotBlank() },
            url = "https://osu.ppy.sh/b/$beatmapID",
        )
    }

    private fun selectStories(candidates: List<YearStory>): List<YearStory> {
        val selected = mutableListOf<YearStory>()
        val remaining = candidates.filter { it.quality >= 45 }.toMutableList()
        while (selected.size < 6 && remaining.isNotEmpty()) {
            val candidate = remaining.maxByOrNull { story ->
                story.quality + if (selected.none { it.type.category == story.type.category }) 12.0 else 0.0
            } ?: break
            remaining.remove(candidate)
            val evidenceIDs = candidate.evidenceScoreIDs.toHashSet()
            if (selected.any {
                    it.type == candidate.type ||
                            (it.beatmapID != null && it.beatmapID == candidate.beatmapID) ||
                            (it.sessionKey != null && it.sessionKey == candidate.sessionKey) ||
                            it.evidenceScoreIDs.any { id -> id in evidenceIDs }
                }) continue
            selected += candidate
        }
        return selected
    }

    private fun activity(dailyCounts: Map<LocalDate, Int>, cutoff: Instant): YearActivity {
        val monthly = IntArray(cutoff.minusNanos(1).atZone(ZONE).monthValue)
        val busiest = dailyCounts.maxBy { it.value }
        var previous: LocalDate? = null
        var streak = 0
        var longest = 0
        var end = busiest.key
        for ((day, count) in dailyCounts) {
            monthly[day.monthValue - 1] += count
            streak = if (previous?.plusDays(1) == day) streak + 1 else 1
            if (streak > longest) {
                longest = streak
                end = day
            }
            previous = day
        }
        return YearActivity(
            monthly.toList(), busiest.key.format(DATE_FORMAT), busiest.value, longest,
            end.minusDays(longest - 1L).format(DATE_FORMAT), end.format(DATE_FORMAT),
        )
    }

    private fun YearSummaryScore.key() = beatmapID to modsKey
    private fun YearSummaryScore.day() = endedAt.atZone(ZONE).toLocalDate()
    private fun YearSummaryScore.validPass() = passed && accuracy.isFinite() && accuracy in 0.0..1.0
    private fun YearSummaryScore.nearFullCombo(): Boolean {
        val misses = misses ?: return false
        val hits = totalHits ?: return false
        val minimumAccuracy = if (mode.toInt() == 2) 0.99 else 0.95
        return validPass() && !assisted() && misses in 1..3 && hits >= 100 &&
                misses.toDouble() / hits <= 0.01 && accuracy >= minimumAccuracy
    }

    private fun YearSummaryScore.assisted() = modsKey.substringBefore('|').split(',').any { it in ASSISTED_MODS }
    private fun YearSummaryScore.competitive() = validPass() && pp.isFinite() && pp > 0 && !assisted()
    private fun YearSummaryScore.durationSeconds(): Double? = mapLengthSeconds?.takeIf { it > 0 }?.let { length ->
        clockRate?.takeIf { it.isFinite() && it > 0 }?.let { rate -> length / rate }
    }

    private fun seconds(before: YearSummaryScore, after: YearSummaryScore) =
        Duration.between(before.endedAt, after.endedAt).toMillis() / 1000.0

    private fun strength(value: Double, reference: Double) =
        (ln(1 + max(value, 0.0)) / ln(1 + max(reference, 0.01))).coerceIn(0.0, 1.0)

    private fun number(value: Double) = String.format(Locale.ROOT, "%.2f", value)

    companion object {
        private val ZONE = ZoneId.of("Asia/Shanghai")
        private val TIME_FORMAT = DateTimeFormatter.ofPattern("MM-dd HH:mm:ss")
        private val DATE_FORMAT = DateTimeFormatter.ofPattern("MM-dd")
        private val SCORE_ORDER = compareBy<YearSummaryScore> { it.endedAt }.thenBy { it.id }
        private val PERFORMANCE_ORDER = compareBy<YearSummaryScore> { it.accuracy }
        private val ASSISTED_MODS = setOf("AT", "RX", "AP", "CN")
        private const val MIN_SCORES = 50
        private const val BEST_SCORE_LIMIT = 20
        private const val BEST_FETCH_LIMIT = 200
        private const val REST_SECONDS = 21600L
        private const val RULE_VERSION = 2
        private const val EPSILON = 0.01
    }
}
