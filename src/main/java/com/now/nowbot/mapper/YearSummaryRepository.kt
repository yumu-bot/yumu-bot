package com.now.nowbot.mapper

import com.now.nowbot.model.YearSummaryBeatmap
import com.now.nowbot.model.YearBotCall
import com.now.nowbot.entity.TachyonScoreLite
import com.now.nowbot.model.enums.OsuMode.Companion.toOsuMode
import com.now.nowbot.model.osu.Beatmap
import com.now.nowbot.model.osu.Beatmapset
import com.now.nowbot.model.osu.Covers
import com.now.nowbot.model.osu.LazerMod
import com.now.nowbot.model.osu.LazerScore
import com.now.nowbot.model.osu.LazerStatistics
import com.now.nowbot.util.JacksonUtil
import org.springframework.jdbc.core.RowMapper
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate
import org.springframework.stereotype.Repository
import java.sql.ResultSet
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import javax.sql.DataSource

data class YearSummaryScore(
    val tachyon: TachyonScoreLite,
    val statistics: LazerStatistics,
    val maximumStatistics: LazerStatistics?,
    val misses: Int?,
    val totalHits: Long?,
    val mapLengthSeconds: Int?,
    val clockRate: Double?,
    val beatmap: YearSummaryBeatmap,
) {
    val lazer: LazerScore by lazy {
        tachyon.toLazerScore().apply {
            this.statistics = this@YearSummaryScore.statistics
            this.maximumStatistics = this@YearSummaryScore.maximumStatistics
                ?: this@YearSummaryScore.statistics.constructMaxStatistics(tachyon.mode)
            applyBeatmap(this@YearSummaryScore.beatmap, tachyon.mode)
        }
    }

    fun toLazerScore(): LazerScore = lazer

    val id: Long get() = tachyon.scoreID
    val userID: Long get() = tachyon.userID
    val beatmapID: Long get() = tachyon.beatmapID
    val buildID: Int? get() = tachyon.buildID
    val isLazer: Boolean get() = (tachyon.buildID ?: 0) > 0
    val mode: Byte get() = tachyon.mode
    val endedAt: Instant get() = tachyon.time.toInstant()
    val mods: List<LazerMod> get() = lazer.mods
    val modsKey: String
        get() = tachyon.mods.orEmpty().distinct().sorted().joinToString(",") +
                "|" + (tachyon.modsData ?: "{}")
    val pp: Double get() = tachyon.pp.toDouble()
    // 与绘图模块展示的 legacy_accuracy 保持一致, 避免统计口径和卡片上的准确率不一致.
    val accuracy: Double get() = lazer.accuracy
    val combo: Int get() = tachyon.maxCombo
    val passed: Boolean get() = tachyon.passed
    val perfect: Boolean get() = tachyon.perfect
    val legacyScore: Int? get() = tachyon.legacy
    val totalScore: Int get() = tachyon.score
    val rank: String get() = lazer.rank
}

private fun LazerScore.applyBeatmap(source: YearSummaryBeatmap, mode: Byte) {
    val cover = source.coverUrl ?: ""
    val set = Beatmapset(
        beatmapsetID = source.beatmapsetID ?: 0L,
        title = source.title ?: "",
        titleUnicode = source.title ?: "",
        artist = source.artist ?: "",
        creator = source.creator ?: "",
        covers = Covers(
            cover = cover,
            cover2x = cover,
            card = cover,
            card2x = cover,
            list = cover,
            list2x = cover,
            slimcover = cover,
            slimcover2x = cover,
        ),
    )
    beatmap = Beatmap(
        beatmapID = source.beatmapID,
        beatmapsetID = source.beatmapsetID ?: 0L,
        difficultyName = source.version ?: "",
        starRating = source.starRating ?: 0.0,
        beatmapset = set,
        url = source.url,
        modeInt = mode.toInt(),
    ).apply { this.mode = mode.toOsuMode() }
    beatmapset = set
}

data class YearSummaryMapKey(val beatmapID: Long, val mode: Byte)

data class YearDailySnapshot(
    val date: LocalDate,
    val pp: Double?,
    val playCount: Long?,
    val playTime: Long?,
    val globalRank: Long?,
    val countryRank: Long?,
    val globalRankPercent: Double?,
)

@Repository
class YearSummaryRepository(dataSource: DataSource) {
    private val jdbc = NamedParameterJdbcTemplate(dataSource)

    fun findScores(userID: Long, from: Instant, to: Instant): List<YearSummaryScore> {
        require(from < to)
        return jdbc.query(
            "$scoreSelect WHERE s.user_id = :userID AND s.mode IN (0, 1, 2, 3) " +
                    "AND s.time >= :from AND s.time < :to ORDER BY s.time, s.id",
            MapSqlParameterSource("userID", userID)
                .addValue("from", from.atOffset(ZoneOffset.UTC))
                .addValue("to", to.atOffset(ZoneOffset.UTC)),
            scoreMapper,
        )
    }

    // Full stored history, restricted to the requested player's beatmap/mode pairs.
    fun findHistory(
        userID: Long,
        before: Instant,
        keys: Collection<YearSummaryMapKey>,
    ): List<YearSummaryScore> {
        if (keys.isEmpty()) return emptyList()
        require(keys.all { it.mode.toInt() in 0..3 })
        val pairs = keys.distinct().joinToString(",", "[", "]") { key ->
            "{\"beatmap_id\":${key.beatmapID},\"mode\":${key.mode}}"
        }
        return jdbc.query(
            """
            $scoreSelect
            WHERE s.user_id = :userID AND s.time < :before
              AND (s.beatmap_id, s.mode) IN (
                  SELECT beatmap_id, mode
                  FROM jsonb_to_recordset(CAST(:keys AS jsonb)) AS k(beatmap_id bigint, mode smallint)
              )
            ORDER BY s.time, s.id
            """.trimIndent(),
            MapSqlParameterSource("userID", userID)
                .addValue("before", before.atOffset(ZoneOffset.UTC))
                .addValue("keys", pairs),
            scoreMapper,
        )
    }

    fun findPreviousTopPp(userID: Long, before: Instant): Map<Byte, Double> = jdbc.query(
        """
        SELECT s.mode, max(s.pp) AS pp
        FROM tachyon_score s
        WHERE s.user_id = :userID AND s.mode IN (0, 1, 2, 3)
          AND s.time < :before AND s.pass
          AND s.pp > 0 AND s.pp < 'Infinity'::real
          AND s.accuracy >= 0 AND s.accuracy <= 1
          AND NOT COALESCE(s.mods && ARRAY['AT', 'RX', 'AP', 'CN']::bpchar[], false)
        GROUP BY s.mode
        """.trimIndent(),
        MapSqlParameterSource("userID", userID).addValue("before", before.atOffset(ZoneOffset.UTC)),
    ) { rs, _ -> rs.getByte("mode") to rs.getDouble("pp") }.toMap()

    /**
     * 按天读取玩家一年内的历史统计.
     *
     * user_statistics 存的是 [created_at, updated_at] 区间内的快照, 因此用
     * generate_series 补齐每一天, 再取覆盖当天的最近一条记录. 排名表按日期
     * 精确匹配. 任意一天没有数据时该日各项返回 0.
     *
     * 同一天可能被多条快照重叠覆盖 (历史导入或旧记录被 extend 到以后的日期),
     * 此时取 created_at 最新的一条: updated_at 大只代表这条记录一直"沿用"到
     * 那天, 不代表它是那天真正的快照, 否则会被一条很老的记录抢走整天.
     */
    fun findDailyStats(
        userID: Long,
        mode: Byte,
        from: LocalDate,
        to: LocalDate,
    ): List<YearDailySnapshot> {
        require(!from.isAfter(to))
        return jdbc.query(
            """
            WITH days AS (
                SELECT generate_series(CAST(:from AS date), CAST(:to AS date), INTERVAL '1 day')::date AS day
            ), stats AS (
                SELECT d.day,
                       CASE WHEN s.pp > '-Infinity'::real AND s.pp < 'Infinity'::real
                            THEN s.pp::double precision END AS pp,
                       s.play_count,
                       s.play_time
                FROM days d
                LEFT JOIN LATERAL (
                    SELECT s.pp, s.play_count, s.play_time
                    FROM user_statistics s
                    WHERE s.user_id = :userID AND s.mode = :mode
                      AND s.created_at <= d.day AND s.updated_at >= d.day
                    ORDER BY s.created_at DESC, s.updated_at DESC, s.id DESC
                    LIMIT 1
                ) s ON true
            )
            SELECT stats.day,
                   stats.pp, stats.play_count, stats.play_time,
                   r.rank AS global_rank,
                   p.country_rank AS country_rank,
                   CASE WHEN p.rank_percent > '-Infinity'::double precision
                             AND p.rank_percent < 'Infinity'::double precision
                        THEN p.rank_percent END AS global_rank_percent
            FROM stats
            LEFT JOIN user_rank r
                ON r.user_id = :userID AND r.mode = :mode AND r.date = stats.day
            LEFT JOIN user_rank_percent p
                ON p.user_id = :userID AND p.mode = :mode AND p.date = stats.day
            ORDER BY stats.day
            """.trimIndent(),
            MapSqlParameterSource("userID", userID)
                .addValue("mode", mode)
                .addValue("from", from)
                .addValue("to", to),
        ) { rs, _ ->
            YearDailySnapshot(
                date = rs.getObject("day", LocalDate::class.java),
                pp = (rs.getObject("pp") as? Number)?.toDouble(),
                playCount = (rs.getObject("play_count") as? Number)?.toLong(),
                playTime = (rs.getObject("play_time") as? Number)?.toLong(),
                globalRank = (rs.getObject("global_rank") as? Number)?.toLong(),
                countryRank = (rs.getObject("country_rank") as? Number)?.toLong(),
                globalRankPercent = (rs.getObject("global_rank_percent") as? Number)?.toDouble(),
            )
        }
    }

    /**
     * 读取玩家当年在新表 service_call_stat 的调用记录.
     *
     * 只取出 param 中的 bids 数组, 避免把整个 param JSONB 拉进内存. 表里的 time 是按
     * 服务器默认时区写入的 LocalDateTime, 这里按同一时区还原成 Instant,
     * 后续展示再统一换成北京时间.
     */
    fun findBotCalls(contactID: Long, from: Instant, to: Instant): List<YearBotCall> {
        require(from < to)
        val zone = ZoneId.systemDefault()
        return jdbc.query(
            """
            SELECT name, time, duration, group_id,
                   CASE WHEN jsonb_typeof(param -> 'bids') = 'array'
                        THEN param -> 'bids' END AS bids
            FROM service_call_stat
            WHERE user_id = :contactID AND time >= :from AND time < :to
            ORDER BY time, id
            """.trimIndent(),
            MapSqlParameterSource("contactID", contactID)
                .addValue("from", LocalDateTime.ofInstant(from, zone))
                .addValue("to", LocalDateTime.ofInstant(to, zone)),
        ) { rs, _ ->
            YearBotCall(
                name = rs.getString("name") ?: "UNKNOWN",
                time = rs.getObject("time", LocalDateTime::class.java).atZone(zone).toInstant(),
                duration = (rs.getObject("duration") as? Number)?.toLong() ?: -1L,
                groupID = (rs.getObject("group_id") as? Number)?.toLong() ?: -1L,
                userID = contactID,
                bids = parseBids(rs.getString("bids")),
            )
        }
    }

    private fun parseBids(json: String?): List<Long> {
        if (json.isNullOrBlank()) return emptyList()
        val node = JacksonUtil.toNode(json)
        if (!node.isArray) return emptyList()
        return node.mapNotNull { it.asLong() }
    }

    /**
     * 读取整个 Bot 在指定时间段内的全部调用记录, 用于 Bot 总计统计.
     */
    fun findAllBotCalls(from: Instant, to: Instant): List<YearBotCall> {
        require(from < to)
        val zone = ZoneId.systemDefault()
        return jdbc.query(
            """
            SELECT name, time, duration, group_id, user_id
            FROM service_call_stat
            WHERE time >= :from AND time < :to
            ORDER BY time, id
            """.trimIndent(),
            MapSqlParameterSource()
                .addValue("from", LocalDateTime.ofInstant(from, zone))
                .addValue("to", LocalDateTime.ofInstant(to, zone)),
        ) { rs, _ ->
            YearBotCall(
                name = rs.getString("name") ?: "UNKNOWN",
                time = rs.getObject("time", LocalDateTime::class.java).atZone(zone).toInstant(),
                duration = (rs.getObject("duration") as? Number)?.toLong() ?: -1L,
                groupID = (rs.getObject("group_id") as? Number)?.toLong() ?: -1L,
                userID = (rs.getObject("user_id") as? Number)?.toLong() ?: -1L,
            )
        }
    }

    private fun totalHits(alias: String): String = """
        CASE s.mode
            WHEN 0 THEN $alias.great::bigint + $alias.ok + $alias.meh + $alias.miss
            WHEN 1 THEN $alias.great::bigint + $alias.ok + $alias.miss
            WHEN 2 THEN $alias.great::bigint + $alias.large_tick_hit + $alias.small_tick_hit + $alias.miss
            WHEN 3 THEN $alias.perfect::bigint + $alias.great + $alias.good + $alias.ok + $alias.meh + $alias.miss
        END
    """.trimIndent()

    private fun statisticsColumns(alias: String, prefix: String): String = listOf(
        "perfect", "great", "good", "ok", "meh", "miss",
        "ignore_hit", "ignore_miss",
        "large_tick_hit", "large_tick_miss",
        "small_tick_hit", "small_tick_miss",
        "slider_tail_hit", "large_bonus", "small_bonus",
        "legacy_combo_increase",
    ).joinToString(",") { "$alias.$it AS $prefix$it" }

    private val scoreSelect = """
        SELECT s.id, s.user_id, s.beatmap_id, s.build_id, s.mods,
               COALESCE(NULLIF(s.data, 'null'::jsonb), '{}'::jsonb)::text AS data,
               s.pp, s.accuracy, s.combo, s.time, s.fc, s.pass, s.legacy, s.score, s.mode, s.rank,
               b.map_id AS beatmapset_id, b.version, b.difficulty_rating AS star_rating,
               ms.title, ms.artist, ms.creator, ms.cover AS cover_url,
               ${statisticsColumns("st", "s_")},
               ${statisticsColumns("mt", "m_")},
               st.miss AS misses,
               ${totalHits("st")} AS total_hits,
               CASE WHEN b.total_length > 0 THEN b.total_length
                    WHEN b.hit_length > 0 THEN b.hit_length END AS map_length_seconds,
               CASE
                   WHEN s.mods && ARRAY['WU', 'WD', 'AS']::bpchar[] THEN NULL
                   WHEN rate.count > 1 THEN NULL
                   WHEN rate.count = 1 THEN rate.speed
                   WHEN s.mods && ARRAY['DT', 'NC']::bpchar[] THEN 1.5
                   WHEN s.mods && ARRAY['HT', 'DC']::bpchar[] THEN 0.75
                   ELSE 1.0
               END AS clock_rate
        FROM tachyon_score s
        LEFT JOIN tachyon_statistics st ON st.id = s.id AND st.mode = -1
        LEFT JOIN tachyon_statistics mt ON mt.id = s.beatmap_id AND mt.mode = s.mode
        LEFT JOIN osu_beatmap b ON b.id = s.beatmap_id
        LEFT JOIN osu_mapset ms ON ms.map_id = b.map_id
        LEFT JOIN LATERAL (
            SELECT count(DISTINCT speed) AS count, min(speed) AS speed
            FROM (
                SELECT CASE WHEN jsonb_typeof(setting.value -> 'speed_change') = 'number'
                            THEN (setting.value ->> 'speed_change')::numeric END AS speed
                FROM jsonb_each(CASE WHEN jsonb_typeof(s.data) = 'object' THEN s.data ELSE '{}'::jsonb END) setting
                WHERE setting.key IN ('DT', 'NC', 'HT', 'DC')
                  AND setting.key = ANY(s.mods)
            ) speeds
            WHERE speed > 0
        ) rate ON true
    """.trimIndent()

    private fun readStatistics(rs: ResultSet, prefix: String): LazerStatistics? {
        if (rs.getObject(prefix + "great") == null) return null
        fun value(column: String): Int = rs.getInt(prefix + column)
        return LazerStatistics(
            perfect = value("perfect"),
            great = value("great"),
            good = value("good"),
            ok = value("ok"),
            meh = value("meh"),
            miss = value("miss"),
            ignoreHit = value("ignore_hit"),
            ignoreMiss = value("ignore_miss"),
            largeTickHit = value("large_tick_hit"),
            largeTickMiss = value("large_tick_miss"),
            smallTickHit = value("small_tick_hit"),
            smallTickMiss = value("small_tick_miss"),
            sliderTailHit = value("slider_tail_hit"),
            largeBonus = value("large_bonus"),
            smallBonus = value("small_bonus"),
            legacyComboIncrease = value("legacy_combo_increase"),
        )
    }

    private val scoreMapper = RowMapper { rs: ResultSet, _: Int ->
        val modsArray = (rs.getArray("mods")?.array as? Array<*>)?.mapNotNull { (it as? String)?.trim() }
        val modsData = rs.getString("data")
        val tachyon = TachyonScoreLite(
            scoreID = rs.getLong("id"),
            userID = rs.getLong("user_id"),
            beatmapID = rs.getLong("beatmap_id"),
            buildID = (rs.getObject("build_id") as? Number)?.toInt(),
            mods = modsArray,
            modsData = modsData,
            pp = rs.getFloat("pp"),
            accuracy = rs.getFloat("accuracy"),
            maxCombo = rs.getInt("combo"),
            time = rs.getObject("time", OffsetDateTime::class.java),
            perfect = rs.getBoolean("fc"),
            passed = rs.getBoolean("pass"),
            legacy = (rs.getObject("legacy") as? Number)?.toInt(),
            score = rs.getInt("score"),
            mode = rs.getByte("mode"),
            rank = rs.getByte("rank"),
        )
        val statistics = readStatistics(rs, "s_") ?: LazerStatistics()
        val maximumStatistics = readStatistics(rs, "m_")
        YearSummaryScore(
            tachyon = tachyon,
            statistics = statistics,
            maximumStatistics = maximumStatistics,
            misses = (rs.getObject("misses") as? Number)?.toInt(),
            totalHits = (rs.getObject("total_hits") as? Number)?.toLong(),
            mapLengthSeconds = (rs.getObject("map_length_seconds") as? Number)?.toInt(),
            clockRate = (rs.getObject("clock_rate") as? Number)?.toDouble(),
            beatmap = YearSummaryBeatmap(
                beatmapID = rs.getLong("beatmap_id"),
                beatmapsetID = (rs.getObject("beatmapset_id") as? Number)?.toLong(),
                title = rs.getString("title")?.takeIf { it.isNotBlank() },
                artist = rs.getString("artist")?.takeIf { it.isNotBlank() },
                version = rs.getString("version")?.takeIf { it.isNotBlank() },
                creator = rs.getString("creator")?.takeIf { it.isNotBlank() },
                starRating = (rs.getObject("star_rating") as? Number)?.toDouble()?.takeIf { it.isFinite() },
                coverUrl = rs.getString("cover_url")?.takeIf { it.isNotBlank() },
                url = "https://osu.ppy.sh/b/${rs.getLong("beatmap_id")}",
            ),
        )
    }
}
