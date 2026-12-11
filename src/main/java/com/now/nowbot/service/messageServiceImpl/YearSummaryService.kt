package com.now.nowbot.service.messageServiceImpl

import com.now.nowbot.mapper.YearSummaryMapKey
import com.now.nowbot.mapper.YearSummaryRepository
import com.now.nowbot.mapper.YearSummaryScore
import com.now.nowbot.model.*
import com.now.nowbot.model.enums.OsuMode
import com.now.nowbot.service.osuApiService.OsuUserApiService
import com.now.nowbot.throwable.botRuntimeException.NoSuchElementException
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

private typealias YearStorySink = (YearStoryType, List<YearSummaryScore>, Map<String, Double>, String, Double, Long?, List<String>) -> Unit

@Service
class YearSummaryService(
    private val repository: YearSummaryRepository,
    private val userApi: OsuUserApiService,
) {
    fun summarize(
        userID: Long,
        year: Int = LocalDate.now(ZONE).year,
        asOf: Instant = Instant.now(),
        mode: OsuMode? = null,
    ): YearSummary {
        require(userID > 0) { "userID must be positive" }
        require(mode == null || mode.modeValue.toInt() in 0..3) { "mode must be explicit" }
        val requestedModes = mode?.let { listOf(it.modeValue) } ?: (0..3).map { it.toByte() }
        require(year in 2007..asOf.atZone(ZONE).year) { "year must be between 2007 and the cutoff year" }
        val profile = userApi.getMicroUsers(listOf(userID))
            .firstOrNull { it.userID == userID && it.username.isNotBlank() }
            ?: throw NoSuchElementException.Player(userID.toString())
        val start = LocalDate.of(year, 1, 1).atStartOfDay(ZONE).toInstant()
        val end = LocalDate.of(year + 1, 1, 1).atStartOfDay(ZONE).toInstant()
        val cutoff = minOf(end, asOf)
        val timeline =
            repository.findScores(userID, start.minusSeconds(86400), minOf(end.plusSeconds(REST_SECONDS), asOf))
                .filter { it.mode.toInt() in 0..3 }
                .distinctBy { it.id }
                .sortedWith(SCORE_ORDER)
        val annual = timeline.filter { it.endedAt >= start && it.endedAt < cutoff }
        val eligibleModes = requestedModes.filter { requested -> annual.count { it.mode == requested } >= MIN_SCORES }
        val keys =
            annual.filter { it.mode in eligibleModes }.map { YearSummaryMapKey(it.beatmapID, it.mode) }.distinct()
        val history = if (keys.isEmpty()) emptyList() else repository.findHistory(userID, start, keys)
        val previousTop = if (keys.isEmpty()) emptyMap() else repository.findPreviousTopPp(userID, start)
        val sessions = split(timeline, false)
        val retries = split(timeline, true)
        val modes = eligibleModes.map { mode ->
            calculateMode(
                mode, annual.filter { it.mode == mode }, history.filter { it.mode == mode },
                timeline, sessions, retries, start, cutoff, asOf, previousTop[mode] ?: 0.0,
            )
        }
        return YearSummary(
            userID,
            profile.username,
            profile.avatarUrl?.takeIf { it.isNotBlank() },
            year,
            ZONE.id,
            cutoff,
            RULE_VERSION,
            modes,
            requestedModes.filterNot { it in eligibleModes }.map { mode ->
                YearSummarySkippedMode(mode, annual.count { it.mode == mode }, "年内成绩不足 $MIN_SCORES 条")
            },
        )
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
    ): YearModeSummary {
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
            notes: List<String> = emptyList(),
        ) {
            if (evidence.isEmpty()) return
            val bucket = candidates.getOrPut(type) { mutableListOf() }
            if (bucket.size == 3 && quality < bucket.minOf { it.quality }) return
            val ordered = evidence.distinctBy { it.id }.sortedWith(SCORE_ORDER)
            val evidenceSessions = ordered.map { sessionByScore[it.id] }.distinct()
            bucket += YearStory(
                type, beatmapID, ordered.first().endedAt, ordered.last().endedAt,
                ordered.map { it.id },
                metrics, description, quality.coerceIn(0.0, 100.0),
                evidenceSessions.singleOrNull(), notes,
            )
            bucket.sortWith(compareByDescending<YearStory> { it.quality }.thenByDescending { storyTieBreak(it) }
                .thenBy { it.lastScoreEndedAt })
            if (bucket.size > 3) bucket.removeAt(bucket.lastIndex)
        }

        scores.groupBy { it.beatmapID }.values.sortedByDescending { it.size }.take(3).forEach { plays ->
            val days = plays.map { it.day() }.distinct().size
            add(
                YearStoryType.MOST_PLAYED, plays, mapOf("attempts" to plays.size.toDouble(), "days" to days.toDouble()),
                "这张图你挑战了 ${plays.size} 次, 分布在 $days 个不同的日子.",
                25.0 + strength(plays.size.toDouble(), 100.0) * 35 + strength(days.toDouble(), 20.0) * 15
            )
        }
        scores.maxByOrNull { (it.endedAt.atZone(ZONE).toLocalTime().toSecondOfDay() + 64800) % 86400 }?.let { latest ->
            val time = latest.endedAt.atZone(ZONE).toLocalTime()
            val night = time.hour < 6
            add(
                YearStoryType.LATEST_PLAY, listOf(latest), mapOf("localSecondOfDay" to time.toSecondOfDay().toDouble()),
                "你最晚的一次成绩结束于 ${latest.endedAt.atZone(ZONE).format(TIME_FORMAT)}.",
                if (night) 55.0 + time.hour * 4 else 25.0,
                notes = listOf("游戏日从北京时间 06:00 开始; 结束时间不代表入睡时间")
            )
        }
        scores.filter { it.competitive() && it.nearFullCombo() && it.pp >= ppThreshold }.forEach { score ->
            add(
                YearStoryType.MOST_REGRETFUL, listOf(score),
                mapOf("misses" to score.misses!!.toDouble(), "pp" to score.pp, "accuracy" to score.accuracy),
                "${number(score.pp)}pp, ${number(score.accuracy * 100)}% 准确率, 差了 ${score.misses} 个 Miss.",
                60.0 + (4 - score.misses) * 5 + strength(score.pp, max(ppThreshold, 1.0)) * 10,
                notes = listOf("仅表示少 Miss 的高 pp 通关, 不等同于只差这些 Miss 就能 FC; 不估算修复 pp")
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
                "从 ${first.endedAt.atZone(ZONE).format(TIME_FORMAT)} 到 ${
                    last.endedAt.atZone(ZONE).format(TIME_FORMAT)
                }, 你连续挑战了 ${segment.size} 次.",
                45 + strength(segment.size.toDouble(), 30.0) * 45
            )
            if (segment.size >= 5 && best?.id == last.id && passed.dropLast(1)
                    .none { PERFORMANCE_ORDER.compare(it, last) >= 0 }
            ) {
                add(
                    YearStoryType.LAST_TRY_BEST, segment, mapOf("attempts" to segment.size.toDouble()),
                    "年内这段挑战的前 ${segment.size - 1} 次都不是结局, 第 ${segment.size} 次才打出这一轮最高准确率.",
                    60 + strength(segment.size.toDouble(), 30.0) * 35
                )
            }
            if (best != null) {
                val baseline = segment.firstOrNull { it.validPass() }
                val failedBefore = segment.takeWhile { it.id != best.id }.count { !it.passed }
                val gain =
                    if (baseline != null && baseline.endedAt < best.endedAt) best.accuracy - baseline.accuracy else 0.0
                if ((!first.passed && failedBefore >= 2) || gain >= 0.02) {
                    val description = if (!first.passed && failedBefore >= 2) {
                        "这一轮经历了 $failedBefore 次失败, 你最终打出 ${number(best.accuracy * 100)}% 的通关."
                    } else {
                        "同一轮挑战中, 准确率从 ${number((baseline?.accuracy ?: best.accuracy) * 100)}% 提升到 ${
                            number(
                                best.accuracy * 100
                            )
                        }%."
                    }
                    add(
                        YearStoryType.COMEBACK, listOfNotNull(first, baseline, best),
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
                        "上一次只差 ${before.misses} 个 Miss, 紧接着的成绩仍是这张图, 这次你以 ${number(after.accuracy * 100)}% 通过了.",
                        60 + (60 - gap) / 6,
                        notes = listOf("重开间隔由下一条通关成绩结束时间减谱面时长估算, 无开始时间时不能证明在一分钟内重开")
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
                    "这一段的第 ${session.size} 次成绩刷新了同图同 Mod 的 pp 纪录, 随后至少 6 小时没有任何模式的新成绩.",
                    65 + strength(session.size.toDouble(), 30.0) * 25
                )
            }
            val streak = mutableListOf<YearSummaryScore>()
            fun saveStreak() {
                if (streak.size >= 3) {
                    add(
                        YearStoryType.PP_STREAK, streak.toList(), mapOf("recordCount" to streak.size.toDouble()),
                        "连续 ${streak.size} 张不同的图, 都刷新了各自同 Mod 的 pp 纪录.",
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
        addDailyStories(scores, history, ::add)
        addMilestones(scores, previousTop, ::add)
        addShortRecords(scores, history, ::add)

        val retained = candidates.values.flatten()
            .sortedWith(compareByDescending<YearStory> { it.quality }.thenBy { it.type.ordinal }
                .thenByDescending { storyTieBreak(it) }.thenBy { it.lastScoreEndedAt })
        val selected = selectStories(retained)
        return YearModeSummary(
            mode, scores.size, scores.count { it.passed }, scores.map { it.beatmapID }.distinct().size,
            scores.map { it.day() }.distinct().size, modeSessions.size, retries.size,
            comment(selected, scores), retained, selected,
            listOf(
                "全部日期按北京时间; 年内不少于 $MIN_SCORES 条成绩才生成",
                "游玩段和 RE 段按结束时间推断, 不把空开始时间视为 0; 跨年连续段只统计年内部分",
                "少 Miss 故事要求至少 100 个判定, Miss 占比不超过 1%, 准确率至少 95%(catch 为 99%), 不保证仅差这些 Miss 就能 FC",
                "切换模式会打断 RE 和连击; 收工判断检查所有模式, 且必须观察到后续 6 小时",
                "单日 pp 为同谱面最高 pp 的正向提升合计, 未加权且不等于账户 pp 净增",
                "个人纪录仅指库内历史纪录; 年初前会查询相关谱面的历史成绩",
            ),
        )
    }

    private fun addLongTermStories(
        plays: List<YearSummaryScore>,
        start: Instant,
        cutoff: Instant,
        add: YearStorySink,
    ) {
        fun annual(score: YearSummaryScore) = score.endedAt >= start && score.endedAt < cutoff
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
                    "曾经 ${failures.size} 次没能通过, 隔了 $days 天再见, 你终于通关了.",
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
                            "当初第 ${firstPassIndex + 1} 次才通过的图, 隔了 $days 天回访, 你第一遍就以更高准确率通过了.",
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
                        "第一次打到少 Miss 后, 你又挑战了 ${index - near} 次, 终于留下了 FC.",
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
                        "pp 没有增加, 但你把 ${previous.misses} 个 Miss 变成了 ${score.misses} 个, 准确率也提高了.",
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
                "你又回来挑战了 $challenges 次, ${
                    record.endedAt.atZone(ZONE).format(DATE_FORMAT)
                } 的 ${number(record.pp)}pp 仍未被自己超越.",
                60 + strength(challenges.toDouble(), 40.0) * 30
            )
        }
        plays.filter { annual(it) && it.nearFullCombo() }.groupBy { it.misses }.forEach { (misses, attempts) ->
            if (attempts.size >= 3) emit(
                add, YearStoryType.REPEATED_MISS, attempts,
                mapOf("misses" to misses!!.toDouble(), "repetitions" to attempts.size.toDouble()),
                "这张图, 你打出了 ${attempts.size} 次 $misses Miss, 反复差在这几下.",
                50 + strength(attempts.size.toDouble(), 15.0) * 40
            )
        }
    }

    private fun addDailyStories(scores: List<YearSummaryScore>, history: List<YearSummaryScore>, add: YearStorySink) {
        scores.filter { it.validPass() }.groupBy { it.key() to it.day() }.values.forEach { plays ->
            val worst = plays.minByOrNull { it.accuracy } ?: return@forEach
            val best = plays.maxByOrNull { it.accuracy } ?: return@forEach
            val gain = best.accuracy - worst.accuracy
            if (gain >= 0.03 && worst.endedAt < best.endedAt) {
                emit(
                    add, YearStoryType.TWO_SELVES, listOf(worst, best),
                    mapOf("accuracyGain" to gain, "attemptsThatDay" to plays.size.toDouble()),
                    "同一张图, 同一天, 准确率从 ${number(worst.accuracy * 100)}% 走到了 ${number(best.accuracy * 100)}%.",
                    55 + strength(gain, 0.12) * 35
                )
            }
        }
        val bestByMap = history.filter { it.competitive() }.groupBy { it.beatmapID }
            .mapValues { (_, plays) -> plays.maxOf { it.pp } }.toMutableMap()
        val gains = mutableMapOf<LocalDate, Double>()
        val evidence = mutableMapOf<LocalDate, MutableList<YearSummaryScore>>()
        scores.filter { it.competitive() }.forEach { score ->
            val previous = bestByMap[score.beatmapID] ?: 0.0
            if (score.pp > previous + EPSILON) {
                gains.merge(score.day(), score.pp - previous, Double::plus)
                evidence.getOrPut(score.day()) { mutableListOf() } += score
                bestByMap[score.beatmapID] = score.pp
            }
        }
        gains.entries.sortedByDescending { it.value }.take(3).forEach { (day, gain) ->
            val plays = evidence.getValue(day)
            emit(
                add,
                YearStoryType.BEST_PP_DAY,
                plays,
                mapOf("unweightedRecordPpGain" to gain, "recordCount" to plays.size.toDouble()),
                "$day, 你的同谱面最高 pp 正向提升合计为 ${number(gain)}pp.",
                50 + strength(plays.size.toDouble(), 10.0) * 20 + strength(gain, 500.0) * 20,
                beatmapID = null,
                notes = listOf("北京时间自然日, 同谱面跨 Mod 取最高 pp; 新谱面从 0 起计, 未加权, 不是账户 pp 净增")
            )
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
                    "${number(crossing.pp)}pp, 多出来的 ${number(excess)}pp, 刚好够你跨过 $target.",
                    70 + (5 - excess) * 4,
                    notes = listOf("首次跨档按库内历史判断, 不代表未收录历史中的生涯首次")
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
                    "今年第一次接近 $target pp 后, 又留下 ${crossingIndex - nearIndex} 条有效 pp 通关成绩, 你终于跨过了它.",
                    60 + strength((crossingIndex - nearIndex).toDouble(), 100.0) * 35,
                    beatmapID = null, notes = listOf("此处尝试数只计有正 pp 的有效通关, 跨谱面统计")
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
                            "刚刷出的同图同 Mod pp 纪录, ${elapsed.toLong()} 秒后又被你自己打破了.",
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
        notes: List<String> = emptyList(),
    ) = add(type, evidence, metrics, description, quality, beatmapID, notes)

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

    private fun comment(stories: List<YearStory>, scores: List<YearSummaryScore>): String {
        val lead = stories.firstOrNull()
        val opening = when (lead?.type?.category) {
            YearStoryCategory.PERSISTENCE -> "你这一年的特色, 是愿意在同一件事上再试一次."
            YearStoryCategory.BREAKTHROUGH -> "你这一年的亮点, 藏在一次次把旧结果改写的时刻里."
            YearStoryCategory.REGRET -> "这一年有些差一点, 也留下了值得记住的成绩."
            YearStoryCategory.TIME -> "这一年的成绩单, 还记下了你与时间有关的小习惯."
            YearStoryCategory.RECORD -> "这一年, 你留下了一个很有个人特色的纪录瞬间."
            null -> "这一年, 你留下了 ${scores.size} 次尝试, 走过 ${
                scores.map { it.beatmapID }.distinct().size
            } 张不同的图."
        }
        val evidence = stories.take(2).joinToString(" ") { it.description }
        return if (evidence.isEmpty()) opening else "$opening $evidence"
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
        private const val REST_SECONDS = 21600L
        private const val RULE_VERSION = 1
        private const val EPSILON = 0.01
    }
}
