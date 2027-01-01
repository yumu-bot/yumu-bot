package com.now.nowbot.service.osuApiService.impl

import com.now.nowbot.config.OsuLocalCalculateConfig
import com.now.nowbot.dao.ScoreDao
import com.now.nowbot.model.calculate.CosuScore
import com.now.nowbot.model.calculate.CalculatePerformance
import com.now.nowbot.model.calculate.CosuPerformance
import com.now.nowbot.model.calculate.CosuScore.Companion.toCosuScore
import com.now.nowbot.model.calculate.EmptyFullPerformance
import com.now.nowbot.model.calculate.EmptyPerformance
import com.now.nowbot.model.calculate.FullCalculatePerformance
import com.now.nowbot.model.calculate.FullCosuPerformance
import com.now.nowbot.model.calculate.RosuPerformance
import com.now.nowbot.model.enums.OsuMode
import com.now.nowbot.model.enums.OsuMode.Companion.toRosuMode
import com.now.nowbot.model.osu.*
import com.now.nowbot.model.osu.LazerMod.Companion.filterByMode
import com.now.nowbot.model.osu.LazerMod.Companion.getClockRate
import com.now.nowbot.model.osu.LazerMod.Companion.isAffectStarRating
import com.now.nowbot.model.osu.LazerMod.Companion.isNotAffectStarRating
import com.now.nowbot.model.osu.LazerMod.Companion.isOfficialCalculateAbleMod
import com.now.nowbot.model.osu.LazerMod.Companion.isRosuCalculateAbleMod
import com.now.nowbot.model.osu.LazerMod.Companion.toRosuJson
import com.now.nowbot.service.osuApiService.OsuBeatmapApiService
import com.now.nowbot.service.osuApiService.OsuCalculateApiService
import com.now.nowbot.util.AsyncMethodExecutor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import me.aloic.rosupp.DifficultyRequest
import me.aloic.rosupp.PerformanceRequest
import me.aloic.rosupp.PerformanceResult
import me.aloic.rosupp.RosuPp
import me.aloic.rosupp.RosuPpException
import me.aloic.rosupp.ScoreMode
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import java.util.concurrent.Callable
import java.util.concurrent.CancellationException
import java.util.concurrent.ConcurrentHashMap
import kotlin.time.Duration.Companion.seconds
import kotlin.use

@Service
class CalculateApiImpl(
    private val scoreDao: ScoreDao,
    private val beatmapApiService: OsuBeatmapApiService,
    private val rosu: RosuPp?,

    config: OsuLocalCalculateConfig,
) : OsuCalculateApiService {

    enum class CalculateStrategy {
        LOCAL_DATABASE,
        R_OSU,
        OFFICIAL_API,
        C_OSU
    }

    val calculatePriority = config.priority.ifEmpty {
        listOf(CalculateStrategy.LOCAL_DATABASE, CalculateStrategy.OFFICIAL_API)
    }

    /**
     * rosu 判定为可疑/损坏的谱面文件。RosuPpException 对同一份谱面是稳定复现的，
     * 记录下来避免每个对局都重复解析一次、重复抛异常与刷日志。
     */
    private val suspiciousBeatmapIds = ConcurrentHashMap.newKeySet<Long>()

    override fun getScorePerfectPP(
        score: LazerScore
    ): CalculatePerformance {
        val priority = calculatePriority

        for (strategy in priority) {
            val found: CalculatePerformance? = when (strategy) {
                CalculateStrategy.R_OSU -> getScorePerfectPPFromRosu(score)

                CalculateStrategy.C_OSU -> getScorePerfectPPFromCosu(score)

                else -> null
            }


            if (found != null) {
                return found
            }
        }

        return EmptyPerformance
    }

    private fun getScorePerfectPPFromCosu(score: LazerScore): CosuPerformance? {
        val cs = score.toCosuScore(CosuScore.ScoreType.PERFECT)

        return beatmapApiService.getAttributesFromLocal(score.beatmapID, score.mode, cs)?.performance
    }

    private fun getScorePerfectPPFromRosu(score: LazerScore): RosuPerformance? {
        if (rosu == null || !score.mods.isRosuCalculateAbleMod()) return null

        val bytes = beatmapApiService.getBeatmapFileByte(score.beatmapID) ?: return null

        return rosu.let { r ->
            r.loadBeatmap(bytes).use { beatmap ->
                val difficulty = score.buildDifficultyRequest()
                val performance = score.buildPerfectRequest(difficulty)
                val result = r.calculatePerformance(beatmap, performance)

                RosuPerformance(result)
            }
        }
    }

    override fun getScoreFullComboPP(score: LazerScore): CalculatePerformance {

        val priority = calculatePriority

        for (strategy in priority) {
            val found: CalculatePerformance? = when (strategy) {
                CalculateStrategy.R_OSU -> getScoreFullComboPPFromRosu(score)

                CalculateStrategy.C_OSU -> getScoreFullComboPPFromCosu(score)

                else -> null
            }

            if (found != null) {
                return found
            }
        }

        return EmptyPerformance
    }

    private fun getScoreFullComboPPFromRosu(score: LazerScore): RosuPerformance? {
        if (rosu == null || !score.mods.isRosuCalculateAbleMod()) return null

        val bytes = beatmapApiService.getBeatmapFileByte(score.beatmapID) ?: return null

        return rosu.let { r ->
            r.loadBeatmap(bytes).use { beatmap ->
                val difficulty = score.buildDifficultyRequest()
                val performance = score.buildFullComboRequest(difficulty)
                val result = r.calculatePerformance(beatmap, performance)

                RosuPerformance(result)
            }
        }
    }

    private fun getScoreFullComboPPFromCosu(score: LazerScore): CosuPerformance? {
        val cs = score.toCosuScore(CosuScore.ScoreType.FULL_COMBO)

        return beatmapApiService.getAttributesFromLocal(score.beatmapID, score.mode, cs)?.performance
    }

    override fun getScoreStatisticsWithFullAndPerfectPP(score: LazerScore): FullCalculatePerformance? {

        val priority = calculatePriority

        for (strategy in priority) {
            val found: FullCalculatePerformance? = when (strategy) {
                CalculateStrategy.R_OSU -> getScoreStatisticsWithFullAndPerfectPPFromRosu(score)

                CalculateStrategy.C_OSU -> getScoreStatisticsWithFullAndPerfectPPFromCosu(score)

                else -> null
            }

            if (found != null) {
                return found
            }
        }

        return EmptyFullPerformance

    }

    private fun getScoreStatisticsWithFullAndPerfectPPFromCosu(score: LazerScore): FullCosuPerformance? {
        val cs = score.toCosuScore()
        val fc = score.toCosuScore(CosuScore.ScoreType.FULL_COMBO)
        val pf = score.toCosuScore(CosuScore.ScoreType.PERFECT)

        // 将 runBlocking 的结果直接返回给外部
        return runBlocking(Dispatchers.IO) {
            val performanceDeferred = async {
                beatmapApiService.getAttributesFromLocal(score.beatmapID, score.mode, cs)?.performance
            }
            val fcPPDeferred = async {
                beatmapApiService.getAttributesFromLocal(score.beatmapID, score.mode, fc)?.performance?.pp
            }
            val pfPPDeferred = async {
                beatmapApiService.getAttributesFromLocal(score.beatmapID, score.mode, pf)?.performance?.pp
            }

            val perf = performanceDeferred.await() ?: return@runBlocking null
            val fcPP = fcPPDeferred.await() ?: return@runBlocking null
            val pfPP = pfPPDeferred.await() ?: return@runBlocking null

            // 在协程作用域内完成构建
            FullCosuPerformance(perf, fcPP, pfPP)
        }
    }


    private fun getScoreStatisticsWithFullAndPerfectPPFromRosu(score: LazerScore): RosuPerformance.FullRosuPerformance? {
        if (rosu == null || !score.mods.isRosuCalculateAbleMod()) return null

        /**
         * 如果是 sb_score，则过滤掉 RX 的 mod，确保最大 pp 符合预期
         */
        val mods = if (score.type == "sb_score") {
            score.mods.filterNot { it is LazerMod.Relax || it is LazerMod.Autopilot }
        } else {
            score.mods
        }

        val bytes = beatmapApiService.getBeatmapFileByte(score.beatmapID) ?: return null

        val result: PerformanceResult
        val fullPP: Double
        val perfectPP: Double

        rosu.let { r ->
            r.loadBeatmap(bytes).use { beatmap ->
                // 失败成绩要把难度截到「实际打到的位置」，否则会拿整图难度套一部分命中，pp 偏小
                val performanceDifficulty = customDifficultyRequest(
                    mods, score.isLazer, score.mode, passedObjects = score.passedObjectsForPerformance()
                )
                val performance = score.buildPerformanceRequest(performanceDifficulty)
                result = r.calculatePerformance(beatmap, performance)

                // 参考用的 SS / FC pp 仍然按整张图算
                val difficulty = customDifficultyRequest(mods, score.isLazer, score.mode)
                fullPP = r.calculatePerformance(beatmap, score.buildFullComboRequest(difficulty)).pp
                perfectPP = r.calculatePerformance(beatmap, score.buildPerfectRequest(difficulty)).pp
            }
        }

        return RosuPerformance.FullRosuPerformance(result).apply {
            this.fullPP = fullPP
            this.perfectPP = perfectPP
        }
    }

    override fun applyStarToScore(score: LazerScore) {
        applyStarToScores(listOf(score))
    }

    override fun applyStarToScores(scores: Collection<LazerScore>) {
        val needApply = scores.filter { s ->
            s.beatmapID != 0L && (s.mods.isAffectStarRating() || s.beatmap.starRating < 1e-4)
        }

        if (needApply.isEmpty()) return

        val details = needApply.map { s ->
            BeatmapDetails(s.beatmapID, s.mode, s.mods, s.beatmap.hasLeaderBoard)
        }.distinct()

        val result = getBeatmapStars(details)

        needApply.forEach { s ->
            val searchKey = BeatmapDetails(s.beatmapID, s.mode, s.mods, s.beatmap.hasLeaderBoard)

            result[searchKey]?.let { star ->
                s.beatmap.starRating = star
            }
        }
    }

    override fun applyStarToBeatmap(
        beatmap: Beatmap?,
        mode: OsuMode,
        mods: List<LazerMod>
    ) {
        if (beatmap == null) return

        applyStarToBeatmaps(listOf(OsuCalculateApiService.BeatmapStarRequest(beatmap, mode, mods)))
    }

    override fun applyStarToBeatmaps(requests: Collection<OsuCalculateApiService.BeatmapStarRequest>) {
        if (requests.isEmpty()) return

        // 过滤掉不需要重算的谱面：模式不可转换，或已有星数且 mods 不影响星数
        val needApply = requests.filter { request ->
            val beatmap = request.beatmap

            !beatmap.mode.isNotConvertAble(request.mode) &&
                !(beatmap.starRating > 1e-4 &&
                    request.mode.isEqualOrDefault(beatmap.mode) &&
                    request.mods.isNotAffectStarRating())
        }

        if (needApply.isEmpty()) return

        val details = needApply.map { request ->
            BeatmapDetails(
                request.beatmap.beatmapID,
                request.mode,
                request.mods,
                request.beatmap.hasLeaderBoard
            )
        }.distinct()

        val result = getBeatmapStars(details)

        for (request in needApply) {
            val key = BeatmapDetails(
                request.beatmap.beatmapID,
                request.mode,
                request.mods,
                request.beatmap.hasLeaderBoard
            )

            result[key]?.let { request.beatmap.starRating = it }
        }
    }

    override fun applyPPToScore(score: LazerScore) {
        val priority = calculatePriority

        for (strategy in priority) {
            when (strategy) {
                CalculateStrategy.R_OSU -> applyPPToScoreFromRosu(score)

                CalculateStrategy.C_OSU -> applyPPToScoreFromCosu(score)

                else -> continue
            }
        }

        return
    }

    override fun applyPPToScores(scores: Collection<LazerScore>) {
        runBlocking(Dispatchers.IO) {
            val deferred = scores.map { score ->
                async {
                    try {
                        applyPPToScore(score)
                    } catch (e: Exception) {
                        if (e is CancellationException || e is InterruptedException) throw e
                        log.warn("应用表现分：计算失败。scoreID={}", score.scoreID, e)
                    }
                }
            }

            deferred.awaitAll()
        }
    }

    private fun applyPPToScoreFromRosu(score: LazerScore): Double {
        if (rosu == null || score.pp > 1e-4) return -1.0

        val performance = getScoreRosuPerformance(score) ?: return -1.0

        val pp = performance.pp
        score.pp = pp
        return pp
    }

    private fun applyPPToScoreFromCosu(score: LazerScore): Double {
        if (score.pp > 1e-4) {
            return -1.0
        } else {
            val pp = beatmapApiService.getAttributesFromLocal(score.beatmapID, score.mode, score.toCosuScore())?.performance?.pp

            pp?.let { score.pp = it }

            return pp ?: -1.0
        }
    }

    override fun applyPPToScoresWithSameBeatmap(scores: Collection<LazerScore>) {
        val noPPs = scores.filter { it.pp <= 1e-4 }

        val attrs = getScoresPPWithSameBeatmap(noPPs)

        noPPs.forEach { score ->
            when (val cp = attrs[score.scoreID]) {
                is RosuPerformance -> score.pp = cp.pp
                is CosuPerformance -> score.pp = cp.pp
                else -> {}
            }
        }
    }

    private fun getScoresPPWithSameBeatmap(scores: Collection<LazerScore>): Map<Long, CalculatePerformance> {
        val results = mutableMapOf<Long, CalculatePerformance>()

        for (strategy in calculatePriority) {
            val remaining = scores.filterNot { it.scoreID in results }
            if (remaining.isEmpty()) break

            val found = when (strategy) {
                CalculateStrategy.R_OSU -> getScoresPPWithSameBeatmapFromRosu(remaining)

                CalculateStrategy.C_OSU -> getScoresPPWithSameBeatmapFromCosu(remaining)

                else -> emptyMap()
            }

            results.putAll(found)
        }

        return results
    }

    private fun getScoresPPWithSameBeatmapFromCosu(scores: Collection<LazerScore>): Map<Long, CosuPerformance> {
        return scores.mapNotNull { score ->
            val cs = score.toCosuScore()
            val pp = beatmapApiService.getAttributesFromLocal(score.beatmapID, score.mode, cs)?.performance

            pp?.let { score.scoreID to pp }
        }.toMap()
    }

    private fun getScoresPPWithSameBeatmapFromRosu(scores: Collection<LazerScore>): Map<Long, RosuPerformance> {
        val supportedScores = scores.filter { it.mods.isRosuCalculateAbleMod() }
        if (supportedScores.isEmpty() || rosu == null) return emptyMap()

        val beatmapID = supportedScores.first().beatmapID

        val bytes = beatmapApiService.getBeatmapFileByte(beatmapID) ?: return emptyMap()

        return supportedScores.mapNotNull { score ->
            // 单条成绩计算失败不能中断同谱面其余成绩，交给调用方保留原 pp
            try {
                val result = rosu.let { r ->
                    r.loadBeatmap(bytes).use { beatmap ->
                        val difficulty = score.buildDifficultyRequest(score.passedObjectsForPerformance())
                        val performance = score.buildPerformanceRequest(difficulty)
                        val result = r.calculatePerformance(beatmap, performance)

                        RosuPerformance(result)
                    }
                }

                score.scoreID to result
            } catch (e: RosuPpException) {
                log.warn(
                    "Failed to calculate Rosu performance for suspicious beatmap ID: {}, score ID: {}, error: {}",
                    beatmapID, score.scoreID, e.message
                )
                null
            }
        }.toMap()
    }

    override fun getPPFromAccuracies(
        beatmapID: Long,
        mode: OsuMode,
        mods: List<LazerMod>,
        combo: Int?,
        misses: Int?,
        isLazer: Boolean,
        accuracy: DoubleArray,
        clockRate: Double?,
    ): List<Double> {
        if (rosu == null || !mods.isRosuCalculateAbleMod()) return emptyList()

        val bytes = beatmapApiService.getBeatmapFileByte(beatmapID) ?: return emptyList()

        return accuracy.map { acc ->
            rosu.let { r ->
                r.loadBeatmap(bytes).use { beatmap ->
                    val difficulty = customDifficultyRequest(mods, isLazer, mode, clockRate)
                    val performance = difficulty.customPerformanceRequest(acc, combo, misses)
                    val result = r.calculatePerformance(beatmap, performance)

                    RosuPerformance(result).pp
                }
            }
        }
    }

    override fun getPerformanceFromAccuracy(
        beatmapID: Long,
        mode: OsuMode,
        mods: List<LazerMod>,
        combo: Int?,
        misses: Int?,
        isLazer: Boolean,
        accuracy: Double,
        clockRate: Double?
    ): CalculatePerformance {
        if (rosu == null || !mods.isRosuCalculateAbleMod()) return EmptyPerformance

        val bytes = beatmapApiService.getBeatmapFileByte(beatmapID) ?: return EmptyPerformance

        return rosu.let { r ->
            r.loadBeatmap(bytes).use { beatmap ->
                val difficulty = customDifficultyRequest(mods, isLazer, mode, clockRate)
                val performance = difficulty.customPerformanceRequest(accuracy, combo, misses)
                val result = r.calculatePerformance(beatmap, performance)

                RosuPerformance(result)
            }
        }
    }

    override fun getPPFromAccuracy(
        beatmapID: Long,
        mode: OsuMode,
        mods: List<LazerMod>,
        combo: Int?,
        misses: Int?,
        isLazer: Boolean,
        accuracy: Double,
        clockRate: Double?
    ): Double {
        if (rosu == null || !mods.isRosuCalculateAbleMod()) return 0.0

        val bytes = beatmapApiService.getBeatmapFileByte(beatmapID) ?: return 0.0

        return rosu.let { r ->
            r.loadBeatmap(bytes).use { beatmap ->
                val difficulty = customDifficultyRequest(mods, isLazer, mode, clockRate)
                val performance = difficulty.customPerformanceRequest(accuracy, combo, misses)
                val result = r.calculatePerformance(beatmap, performance)

                RosuPerformance(result).pp
            }
        }
    }

    override fun getBeatmapStar(
        beatmapID: Long,
        mode: OsuMode,
        mods: List<LazerMod>,
        hasLeaderBoard: Boolean
    ): Double {
        return getBeatmapStars(listOf(BeatmapDetails(beatmapID, mode, mods, hasLeaderBoard))).values.firstOrNull()
            ?: 0.0
    }

    data class BeatmapDetails(
        val beatmapID: Long,
        val mode: OsuMode,
        val mods: List<LazerMod> = emptyList(),
        val hasLeaderBoard: Boolean = false,
    ) {
        override fun equals(other: Any?): Boolean {
            if (this === other) return true
            if (other !is BeatmapDetails) return false

            if (beatmapID != other.beatmapID) return false
            if (mode != other.mode) return false

            if (mods.size != other.mods.size) return false

            return mods.containsAll(other.mods)
        }

        override fun hashCode(): Int {
            var result = beatmapID.hashCode()
            result = 31 * result + mode.hashCode()

            result = 31 * result + mods.sumOf { it.hashCode() }

            return result
        }
    }

    private fun getBeatmapStars(
        details: List<BeatmapDetails>,
    ): Map<BeatmapDetails, Double> {
        val priority = calculatePriority

        val resultStarMap = mutableMapOf<BeatmapDetails, Double>()

        // 1. 使用 LinkedHashMap 保持原始顺序，同时提供 O(1) 的移除性能
        // Key 为 beatmapID, Value 为对应的详情对象
        val remaining = details.associateByTo(LinkedHashMap()) { it }

        for (strategy in priority) {
            if (remaining.isEmpty()) break

            // 2. 根据策略动态准备输入数据
            val input = when (strategy) {
                CalculateStrategy.C_OSU -> remaining.values

                CalculateStrategy.R_OSU -> remaining.values.filter { it.mods.isRosuCalculateAbleMod() }

                else -> remaining.values.filter { it.mods.isOfficialCalculateAbleMod() }
            }

            if (input.isEmpty()) continue

            // 3. 执行获取逻辑
            // 单个策略整体失败(网络/数据库/原生库异常)时, 记录后继续尝试下一个策略, 不要中断整批计算
            val found: Map<BeatmapDetails, Double> = try {
                when (strategy) {
                    CalculateStrategy.LOCAL_DATABASE -> {
                        input.mapNotNull { d ->
                            scoreDao.getStarRatingCache(d.beatmapID, d.mode, d.mods)?.let {
                                d to it.toDouble()
                            }
                        }.toMap()
                    }

                    CalculateStrategy.R_OSU -> {
                        getBeatmapStarFromRosu(input)
                    }

                    CalculateStrategy.OFFICIAL_API -> {
                        getBeatmapStarFromOfficial(input)
                    }

                    CalculateStrategy.C_OSU -> {
                        getBeatmapStarFromCosu(input)
                    }
                }
            } catch (e: Exception) {
                log.warn("星数计算策略 {} 执行失败, 继续尝试下一个策略", strategy, e)
                emptyMap()
            }

            // 4. 合并结果并从“待办清单”中移除
            if (found.isNotEmpty()) {
                resultStarMap.putAll(found)

                found.keys.forEach { id -> remaining.remove(id) }
            }
        }

        return resultStarMap
    }


    private fun getBeatmapStarFromRosu(details: Collection<BeatmapDetails>): Map<BeatmapDetails, Double> {
        if (rosu == null) return emptyMap()

        val starMap = mutableMapOf<BeatmapDetails, Double>()

        details.forEach { nd ->
            // 已经确认过「刷新后仍然无法解析」, 不再重复下载与解析, 交给后续策略兜底
            if (nd.beatmapID in suspiciousBeatmapIds) return@forEach

            // 单张谱面的解析/计算失败不能影响整批谱面
            val star = try {
                calculateStarFromRosu(nd)
            } catch (first: Exception) {
                // 首次失败先不急着拉黑: 本地缓存的 .osu 可能损坏/下载不完整, 重新下载一次再试
                log.warn(
                    "Rosu 谱面解析失败, 尝试刷新谱面文件后重试: beatmapID={}, mode={}, error={}",
                    nd.beatmapID, nd.mode, first.message
                )

                retryStarFromRosu(nd)
            }

            if (star != null && star > 1e-4) {
                scoreDao.saveStarRatingCacheAsync(
                    nd.beatmapID,
                    nd.mode,
                    nd.mods,
                    star.toFloat(),
                    nd.hasLeaderBoard
                )
                starMap[nd] = star
            }
        }

        return starMap
    }

    /**
     * 谱面文件解析失败后的唯一一次重试: 删掉本地缓存并重新下载 .osu。
     * 只有刷新后依然失败才把谱面拉黑, 避免把「只是缓存烂了」的谱面永久跳过。
     */
    private fun retryStarFromRosu(nd: BeatmapDetails): Double? {
        val refreshed = try {
            beatmapApiService.refreshBeatmapFileFromDirectory(nd.beatmapID)
        } catch (e: Exception) {
            log.warn("刷新谱面文件失败: beatmapID={}", nd.beatmapID, e)
            false
        }

        if (!refreshed) {
            // 连文件都拿不到(源站异常), 记入黑名单避免每个对局都重复下载
            suspiciousBeatmapIds.add(nd.beatmapID)
            log.warn("刷新谱面文件失败, 跳过这张图的 Rosu 计算: beatmapID={}, mode={}", nd.beatmapID, nd.mode)
            return null
        }

        return try {
            calculateStarFromRosu(nd)
        } catch (e: Exception) {
            suspiciousBeatmapIds.add(nd.beatmapID)
            log.warn(
                "刷新 .osu 文件后 Rosu 仍无法解析, 跳过该谱面: beatmapID={}, mode={}",
                nd.beatmapID, nd.mode, e
            )
            null
        }
    }

    private fun calculateStarFromRosu(nd: BeatmapDetails): Double? {
        val r = rosu ?: return null
        if (!nd.mods.isRosuCalculateAbleMod()) return null
        val bytes = beatmapApiService.getBeatmapFileByte(nd.beatmapID) ?: return null

        return r.loadBeatmap(bytes).use { beatmap ->
            val difficulty = customDifficultyRequest(nd.mods.filterByMode(nd.mode), null, nd.mode)
            r.calculateDifficulty(beatmap, difficulty).stars
        }
    }

    private fun getBeatmapStarFromOfficial(details: Collection<BeatmapDetails>): Map<BeatmapDetails, Double> {
        val resultMap = ConcurrentHashMap<BeatmapDetails, Double>()

        details.chunked(15).forEach { batch ->
            val actions = batch.map { nd ->
                Callable {
                    runCatching {
                        val attr = beatmapApiService.getAttributes(nd.beatmapID, nd.mode, nd.mods)
                        val star = attr.starRating

                        if (star > 1e-4) {
                            scoreDao.saveStarRatingCacheAsync(
                                nd.beatmapID, nd.mode, nd.mods,
                                star.toFloat(), nd.hasLeaderBoard
                            )
                            nd to star
                        } else null
                    }.getOrNull()
                }
            }

            val results = AsyncMethodExecutor.awaitList(actions, 20.seconds)
            results.filterNotNull().forEach { (details, star) -> resultMap[details] = star }
        }

        val sortedStarMap = LinkedHashMap<BeatmapDetails, Double>()
        details.forEach { detail ->
            resultMap[detail]?.let { star ->
                sortedStarMap[detail] = star
            }
        }

        return sortedStarMap
    }

    private fun getBeatmapStarFromCosu(details: Collection<BeatmapDetails>): Map<BeatmapDetails, Double> {
        val resultMap = ConcurrentHashMap<BeatmapDetails, Double>()

        details.chunked(15).forEach { batch ->
            val actions = batch.map { nd ->
                Callable {
                    runCatching {
                        val attr = beatmapApiService.getAttributesFromLocal(
                            nd.beatmapID, nd.mode,
                            CosuScore(mods = nd.mods)
                        )

                        attr?.difficulty?.starRating
                            ?.takeIf { it > 1e-4 }
                            ?.let { nd to it }

                    }.getOrNull()
                }
            }

            val results = AsyncMethodExecutor.awaitList(actions, 20.seconds).filterNotNull()

            results.forEach { (details, star) ->
                scoreDao.saveStarRatingCacheAsync(
                    details.beatmapID, details.mode, details.mods, star.toFloat(), details.hasLeaderBoard
                )

                resultMap[details] = star
            }
        }

        val sortedStarMap = LinkedHashMap<BeatmapDetails, Double>()

        details.forEach { detail ->
            resultMap[detail]?.let { star ->
                sortedStarMap[detail] = star
            }
        }

        return sortedStarMap
    }

    private fun getScoreRosuPerformance(score: LazerScore): RosuPerformance? {
        if (rosu == null || !score.mods.isRosuCalculateAbleMod()) return null

        val bytes = beatmapApiService.getBeatmapFileByte(score.beatmapID) ?: return null

        return try {
            rosu.let { r ->
                r.loadBeatmap(bytes).use { beatmap ->
                    val difficulty = score.buildDifficultyRequest(score.passedObjectsForPerformance())
                    val performance = score.buildPerformanceRequest(difficulty)
                    val result = r.calculatePerformance(beatmap, performance)

                    RosuPerformance(result)
                }
            }
        } catch (e: RosuPpException) {
            log.warn("Failed to calculate Rosu performance for suspicious beatmap ID: {}, error: {}", score.beatmapID, e.message)

            null
        }
    }

    companion object {
        private val log = LoggerFactory.getLogger(OsuCalculateApiService::class.java)

        fun customDifficultyRequest(
            mods: List<LazerMod>,
            isLazer: Boolean? = null,
            mode: OsuMode = OsuMode.DEFAULT,
            clockRate: Double? = null,
            passedObjects: Int? = null,
        ): DifficultyRequest {
            val client = if (mode.isDefault) {
                null
            } else {
                when(mode.safeModeValue) {
                    0.toByte(), 3.toByte() -> when(isLazer) {
                        true -> ScoreMode.LAZER
                        false -> ScoreMode.STABLE
                        null -> null
                    }

                    else -> null
                }
            }

            val builder = DifficultyRequest.builder()
                .mode(mode.toRosuMode())
                .modsJson(mods.toRosuJson())
                .clockRate(clockRate ?: mods.getClockRate().toDouble())

            client?.let { builder.scoreMode(it) }
            passedObjects?.takeIf { it > 0 }?.let { builder.passedObjects(it) }

            return builder.build()
        }

        fun LazerScore.buildDifficultyRequest(passedObjects: Int? = null): DifficultyRequest {
            val client = if (this.mode.isDefault) {
                null
            } else {
                when(this.mode.safeModeValue) {
                    0.toByte(), 3.toByte() -> when(this.isLazer) {
                        true -> ScoreMode.LAZER
                        false -> ScoreMode.STABLE
                    }

                    else -> null
                }
            }

            val builder = DifficultyRequest.builder()
                .mode(this.mode.toRosuMode())
                .modsJson(this.mods.toRosuJson())
                .clockRate(this.mods.getClockRate().toDouble())

            client?.let { builder.scoreMode(it) }
            passedObjects?.takeIf { it > 0 }?.let { builder.passedObjects(it) }

            return builder.build()
        }

        /**
         * 失败成绩在 rosu 里算 pp 时，应该把难度截到「实际打到的位置」（passed_objects）。
         *
         * 不截断的话，rosu 会用整张图的星数、整图的 max combo 当作分母，却只喂进去打到的那部分
         * 命中数，算出来的 pp 既不是「死在这里的 pp」也不是「打完的 pp」，通常明显偏小。
         *
         * [LazerScore.scoreHit] 就是已经判定过的物件数（std 的 300+100+50+miss、taiko 的 great+ok+miss、
         * catch 的果+大果、mania 的六种判定之和），单位与 rosu 的 object count 一致；
         * 超过整图物量也没关系，rosu 内部会夹到整图（等价于不截断）。
         *
         * 已通过的成绩、以及一个物件都没打到的成绩返回 null，保持整图难度。
         */
        fun LazerScore.passedObjectsForPerformance(): Int? {
            if (this.passed) return null

            return this.scoreHit.takeIf { it > 0 }
        }

        fun DifficultyRequest.customPerformanceRequest(
            accuracy: Double? = 1.0,
            combo: Int?,
            misses: Int? = 0,
        ): PerformanceRequest {
            val builder = PerformanceRequest.builder(this)

            accuracy?.let { builder.accuracy(it * 100.0) }
            combo?.let { builder.combo(it) }
            misses?.let { builder.misses(it) }

            return builder.build()
        }

        fun LazerScore.buildFullComboRequest(
            difficulty: DifficultyRequest,
        ): PerformanceRequest {
            val builder = PerformanceRequest.builder(difficulty)
                .accuracy(this.accuracy * 100.0)
                .combo(this.beatmap.maxCombo ?: (Int.MAX_VALUE / 2))

            val t = this.statistics
            val m = this.maximumStatistics

            when(this.mode.safeModeValue) {
                0.toByte() -> if (m.great > 0) {
                    if (this.isLazer) { builder
                        .n300(m.great - t.ok - t.meh)
                        .n100(t.ok)
                        .n50(t.meh)
                        .misses(0)
                        .largeTickHits(t.largeTickHit)
                        .smallTickHits(t.smallTickHit)
                        .sliderEndHits(t.sliderTailHit)
                    } else { builder
                        .n300(m.great - t.ok - t.meh)
                        .n100(t.ok)
                        .n50(t.meh)

                        this.legacyScore?.takeIf { it > 0 }?.let { builder.legacyTotalScore(it.toInt()) }
                    }
                } else {
                    if (this.isLazer) { builder
                        .n300(t.great + t.miss)
                        .n100(t.ok)
                        .n50(t.meh)
                        .misses(0)
                        .largeTickHits(t.largeTickHit)
                        .smallTickHits(t.smallTickHit)
                        .sliderEndHits(t.sliderTailHit)
                    } else { builder
                        .n300(t.great + t.miss)
                        .n100(t.ok)
                        .n50(t.meh)

                        this.legacyScore?.takeIf { it > 0 }?.let { builder.legacyTotalScore(it.toInt()) }
                    }
            }

                1.toByte() -> {
                    if (m.great > 0) { builder
                        .n300(m.great - t.ok)
                        .n100(t.ok)
                        .misses(0)

                    } else { builder
                        .n300(t.great + t.miss)
                        .n100(t.ok)
                        .misses(0)
                    }

                    // t.largeBonus.takeIf { it > 0 }?.let { builder.nGeki(it) }
                }

                2.toByte() -> {
                    if (m.great > 0) { builder
                        .n300(m.great)
                        .n100(m.largeTickHit)
                        .n50(t.smallTickHit)
                        .misses(0)

                    } else { builder
                        .n300(t.great + t.miss)
                        .n100(t.largeTickHit + t.largeTickMiss)
                        .n50(t.smallTickHit)
                        .misses(0)
                    }
                }

                3.toByte() -> {
                    if (m.perfect > 0) {
                        val rate = (t.perfect * 1.0) / (t.perfect + t.great).coerceAtLeast(1)
                        val total = m.perfect - t.good - t.ok - t.meh

                        val perfect = (total * rate).toInt().coerceAtMost(total)
                        val great = (total - perfect).coerceAtLeast(0)

                        builder
                            .nGeki(perfect)
                            .n300(great)
                            .nKatu(t.good)
                            .n100(t.ok)
                            .n50(t.meh)
                            .misses(0)
                    } else {
                        val rate = (t.perfect * 1.0) / (t.perfect + t.great).coerceAtLeast(1)
                        val perfect = (t.miss * rate).toInt().coerceAtMost(t.miss)
                        val great = (t.miss - perfect).coerceAtLeast(0)

                        builder
                            .nGeki(t.perfect + perfect)
                            .n300(t.great + great)
                            .nKatu(t.good)
                            .n100(t.ok)
                            .n50(t.meh)
                            .misses(0)
                    }
                }
            }

            return builder.build()
        }

        fun LazerScore.buildPerfectRequest(
            difficulty: DifficultyRequest,
        ): PerformanceRequest {
            val builder = PerformanceRequest.builder(difficulty)
                .accuracy(100.0)
                .combo(this.beatmap.maxCombo ?: (Int.MAX_VALUE / 2))

            val m = this.maximumStatistics

            when(this.mode.safeModeValue) {
                0.toByte() -> if (this.isLazer || m.great > 0) { builder
                    .n300(m.great)
                    .n100(0)
                    .n50(0)
                    .misses(0)
                    .largeTickHits(m.largeTickHit)
                    .smallTickHits(m.smallTickHit)
                    .sliderEndHits(m.sliderTailHit)

                    this.legacyScore?.takeIf { it > 0 }?.let { builder.legacyTotalScore(it.toInt()) }
                } else { builder
                    .n300(Int.MAX_VALUE / 2)
                    .n100(0)
                    .n50(0)
                    .misses(0)

                    this.legacyScore?.takeIf { it > 0 }?.let { builder.legacyTotalScore(it.toInt()) }
                }

                1.toByte() -> {
                    if (m.great > 0) {builder
                        .n300(m.great)
                        .n100(0)
                        .misses(0)
                    } else { builder
                        .n300(Int.MAX_VALUE / 2)
                        .n100(0)
                        .misses(0)
                    }

                    // m.largeBonus.takeIf { it > 0 }?.let { builder.nGeki(it) }
                }

                2.toByte() -> if (m.great > 0) { builder
                    .n300(m.great)
                    .n100(m.largeTickHit)
                    .n50(m.smallTickHit)
                    .misses(0)
                } else { builder
                    .n300(Int.MAX_VALUE / 2)
                    .n100(Int.MAX_VALUE / 2)
                    .n50(Int.MAX_VALUE / 2)
                    .misses(0)
                }

                3.toByte() -> if (m.perfect > 0) { builder
                    .nGeki(m.perfect)
                    .n300(0)
                    .nKatu(0)
                    .n100(0)
                    .n50(0)
                    .misses(0)
                } else { builder
                    .nGeki(Int.MAX_VALUE / 2)
                    .n300(0)
                    .nKatu(0)
                    .n100(0)
                    .n50(0)
                    .misses(0)
                }
            }

            return builder.build()
        }

        fun LazerScore.buildPerformanceRequest(
            difficulty: DifficultyRequest,
        ): PerformanceRequest {
            val builder = PerformanceRequest.builder(difficulty)
                .accuracy(this.accuracy * 100.0)
                .combo(this.maxCombo)

            val t = this.statistics

            when(this.mode.safeModeValue) {
                0.toByte() -> if (this.isLazer) { builder
                    .n300(t.great)
                    .n100(t.ok)
                    .n50(t.meh)
                    .misses(t.miss)
                    .largeTickHits(t.largeTickHit)
                    .smallTickHits(t.smallTickHit)
                    .sliderEndHits(t.sliderTailHit)
                } else { builder
                    .n300(t.great)
                    .n100(t.ok)
                    .n50(t.meh)
                    .misses(t.miss)

                    this.legacyScore?.takeIf { it > 0 }?.let { builder.legacyTotalScore(it.toInt()) }
                }

                1.toByte() -> { builder
                    .n300(t.great)
                    .n100(t.ok)
                    .misses(t.miss)

                    // t.largeBonus.takeIf { it > 0 }?.let { builder.nGeki(it) }
                }

                2.toByte() -> builder
                    .n300(t.great)
                    .n100(t.largeTickHit)
                    .n50(t.smallTickHit)
                    .misses(t.miss + t.largeTickMiss)

                3.toByte() -> builder
                    .nGeki(t.perfect)
                    .n300(t.great)
                    .nKatu(t.good)
                    .n100(t.ok)
                    .n50(t.meh)
                    .misses(t.miss)

            }

            return builder.build()
        }
    }
}
