package com.now.nowbot.service

import com.now.nowbot.mapper.UserStatisticsRepository
import com.now.nowbot.model.enums.OsuMode
import org.springframework.stereotype.Service
import java.time.LocalDate
import java.time.ZoneOffset
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max

@Service
class UserStatisticsService(private val repository: UserStatisticsRepository) {
    companion object {
        const val DEFAULT_WIDTH = 480
        const val DEFAULT_HEIGHT = 240
        const val POINT_SPACING = 8.0
        private const val MIN_SAMPLE_POINTS = 5
        private const val AXIS_PADDING = 0.05
    }

    enum class Metric(val unit: String) {
        PP("pp"), TOTAL_HITS("hits"), PLAY_COUNT("plays"), DAY("epochDay"),
        PLAY_TIME("seconds"), ACCURACY("percent"), RANKED_SCORE("score"), TOTAL_SCORE("score"),
        MAX_COMBO("combo"), COUNT_SS("count"), COUNT_S("count"), COUNT_A("count")
    }

    enum class ChartType(val y: Metric, val x: Metric) {
        PP_TTH(Metric.PP, Metric.TOTAL_HITS),
        PP_DAY(Metric.PP, Metric.DAY),
        TTH_DAY(Metric.TOTAL_HITS, Metric.DAY),
        PC_DAY(Metric.PLAY_COUNT, Metric.DAY),
        TTH_PC(Metric.TOTAL_HITS, Metric.PLAY_COUNT),
        PP_PC(Metric.PP, Metric.PLAY_COUNT),
        PP_PT(Metric.PP, Metric.PLAY_TIME),
        PT_DAY(Metric.PLAY_TIME, Metric.DAY),
        ACC_DAY(Metric.ACCURACY, Metric.DAY),
        RS_DAY(Metric.RANKED_SCORE, Metric.DAY),
        TS_DAY(Metric.TOTAL_SCORE, Metric.DAY),
        COMBO_DAY(Metric.MAX_COMBO, Metric.DAY),
        SS_DAY(Metric.COUNT_SS, Metric.DAY),
        S_DAY(Metric.COUNT_S, Metric.DAY),
        A_DAY(Metric.COUNT_A, Metric.DAY),
        TTH_PT(Metric.TOTAL_HITS, Metric.PLAY_TIME),
        PC_PT(Metric.PLAY_COUNT, Metric.PLAY_TIME)
    }

    data class Point(val x: Double, val y: Double, val date: LocalDate)

    data class Axis(val metric: Metric, val min: Double, val max: Double)

    data class Chart(
        val xAxis: Axis?,
        val yAxis: Axis?,
        val points: List<Point>,
        val originalPointCount: Int
    )

    private data class Snapshot(val date: LocalDate, val values: DoubleArray) {
        fun value(metric: Metric): Double = values[metric.ordinal]
    }

    fun getCharts(
        userID: Long,
        mode: OsuMode,
        types: Iterable<ChartType>,
        from: LocalDate = LocalDate.ofEpochDay(0),
        to: LocalDate = LocalDate.now(ZoneOffset.UTC),
        width: Int = DEFAULT_WIDTH,
        height: Int = DEFAULT_HEIGHT
    ): List<Chart> {
        require(userID > 0) { "userID must be positive" }
        require(mode.modeValue.toInt() in 0..3) { "mode must be explicit" }
        require(!from.isAfter(to)) { "from must not be after to" }
        require(width > 0 && height > 0) { "width and height must be positive" }
        val requested = types.toList()
        if (requested.isEmpty()) return emptyList()

        val rows = repository.getHistory(userID, mode.modeValue, from, to)
        val snapshots = ArrayList<Snapshot>(rows.size)
        val minima = DoubleArray(Metric.entries.size) { Double.POSITIVE_INFINITY }
        val maxima = DoubleArray(Metric.entries.size) { Double.NEGATIVE_INFINITY }
        for (row in rows) {
            val date = row.date
            val values = doubleArrayOf(
                row.pp.toDouble(), row.totalHits.toDouble(), row.playCount.toDouble(), date.toEpochDay().toDouble(),
                row.playTime.toDouble(), row.accuracy.toDouble(), row.rankedScore.toDouble(), row.totalScore.toDouble(),
                row.maxCombo.toDouble(), row.countSS.toDouble(), row.countS.toDouble(), row.countA.toDouble()
            )
            snapshots.add(Snapshot(date, values))
            for (index in values.indices) {
                minima[index] = minOf(minima[index], values[index])
                maxima[index] = maxOf(maxima[index], values[index])
            }
        }
        val limit = (hypot(width.toDouble(), height.toDouble()) / POINT_SPACING).toInt()
            .coerceAtLeast(MIN_SAMPLE_POINTS)
        val cache = mutableMapOf<ChartType, Chart>()
        return requested.map { type ->
            cache.getOrPut(type) {
                if (snapshots.isEmpty()) {
                    Chart(null, null, emptyList(), 0)
                } else {
                    buildChart(snapshots, type, minima, maxima, limit)
                }
            }
        }
    }

    private fun buildChart(
        snapshots: List<Snapshot>,
        type: ChartType,
        minima: DoubleArray,
        maxima: DoubleArray,
        limit: Int
    ): Chart {
        val indices = IntArray(snapshots.size)
        var count = 0
        var minIndex = 0
        var maxIndex = 0
        for (index in snapshots.indices) {
            val current = snapshots[index]
            if (count > 0) {
                val previous = snapshots[indices[count - 1]]
                if (previous.value(type.x) == current.value(type.x) &&
                    previous.value(type.y) == current.value(type.y)
                ) continue
            }
            indices[count] = index
            if (current.value(type.y) < snapshots[indices[minIndex]].value(type.y)) minIndex = count
            if (current.value(type.y) > snapshots[indices[maxIndex]].value(type.y)) maxIndex = count
            count++
        }
        val selected = sample(snapshots, type, indices, count, limit, minIndex, maxIndex)
        val points = selected.map { index ->
            val snapshot = snapshots[indices[index]]
            Point(snapshot.value(type.x), snapshot.value(type.y), snapshot.date)
        }
        return Chart(
            axis(type.x, minima[type.x.ordinal], maxima[type.x.ordinal]),
            axis(type.y, minima[type.y.ordinal], maxima[type.y.ordinal]),
            points,
            count
        )
    }

    private fun axis(metric: Metric, minimum: Double, maximum: Double): Axis {
        val padding = if (minimum == maximum) {
            if (metric == Metric.DAY) 1.0 else max(abs(minimum) * AXIS_PADDING, 1.0)
        } else {
            if (metric == Metric.DAY) 0.0 else (maximum - minimum) * AXIS_PADDING
        }
        return Axis(metric, minimum - padding, maximum + padding)
    }

    private fun sample(
        snapshots: List<Snapshot>,
        type: ChartType,
        indices: IntArray,
        count: Int,
        limit: Int,
        minIndex: Int,
        maxIndex: Int
    ): Iterable<Int> {
        if (count <= limit) return 0 until count
        // Reserve two slots so global extrema survive independently of LTTB selection.
        val threshold = limit - 2
        val bucketSize = (count - 2).toDouble() / (threshold - 2)
        val selected = sortedSetOf(0, count - 1, minIndex, maxIndex)
        var previous = 0

        for (bucket in 0 until threshold - 2) {
            val averageStart = (floor((bucket + 1) * bucketSize).toInt() + 1).coerceAtMost(count - 1)
            val averageEnd = (floor((bucket + 2) * bucketSize).toInt() + 1).coerceAtMost(count)
            var averageX = 0.0
            var averageY = 0.0
            for (index in averageStart until averageEnd) {
                val snapshot = snapshots[indices[index]]
                averageX += snapshot.value(type.x)
                averageY += snapshot.value(type.y)
            }
            val averageCount = averageEnd - averageStart
            averageX /= averageCount
            averageY /= averageCount

            val start = floor(bucket * bucketSize).toInt() + 1
            val end = (floor((bucket + 1) * bucketSize).toInt() + 1).coerceAtMost(count - 1)
            val anchor = snapshots[indices[previous]]
            val anchorX = anchor.value(type.x)
            val anchorY = anchor.value(type.y)
            var largestArea = -1.0
            var next = start
            for (index in start until end) {
                val snapshot = snapshots[indices[index]]
                val area = abs(
                    (anchorX - averageX) * (snapshot.value(type.y) - anchorY) -
                            (anchorX - snapshot.value(type.x)) * (averageY - anchorY)
                )
                if (area > largestArea) {
                    largestArea = area
                    next = index
                }
            }
            selected.add(next)
            previous = next
        }
        return selected
    }
}
