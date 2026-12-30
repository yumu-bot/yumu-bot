package com.now.nowbot.mapper

import com.now.nowbot.model.YearSummaryBeatmap
import com.now.nowbot.model.YearBotCall
import com.now.nowbot.entity.TachyonScoreLite
import com.now.nowbot.model.osu.LazerMod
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
    val id: Long,
    val beatmapID: Long,
    val mode: Byte,
    val endedAt: Instant,
    val modsKey: String,
    val mods: List<LazerMod>,
    val pp: Double,
    val accuracy: Double,
    val combo: Int,
    val passed: Boolean,
    val perfect: Boolean,
    val misses: Int?,
    val totalHits: Long?,
    val mapLengthSeconds: Int?,
    val clockRate: Double?,
    val beatmap: YearSummaryBeatmap,
)

data class YearSummaryMapKey(val beatmapID: Long, val mode: Byte)

data class YearDailySnapshot(
    val date: LocalDate,
    val pp: Double,
    val playCount: Long,
    val playTime: Long,
    val globalRank: Long,
    val countryRank: Long,
    val globalRankPercent: Double,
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
        RowMapper { rs, _ -> rs.getByte("mode") to rs.getDouble("pp") },
    ).toMap()

    /**
     * 按天读取玩家一年内的历史统计.
     *
     * user_statistics 存的是 [created_at, updated_at] 区间内的快照, 因此用
     * generate_series 补齐每一天, 再取覆盖当天的最近一条记录. 排名表按日期
     * 精确匹配. 任意一天没有数据时该日各项返回 0.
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
                       COALESCE(CASE WHEN s.pp > '-Infinity'::real AND s.pp < 'Infinity'::real
                                     THEN s.pp ELSE 0 END, 0)::double precision AS pp,
                       COALESCE(s.play_count, 0) AS play_count,
                       COALESCE(s.play_time, 0) AS play_time
                FROM days d
                LEFT JOIN LATERAL (
                    SELECT s.pp, s.play_count, s.play_time
                    FROM user_statistics s
                    WHERE s.user_id = :userID AND s.mode = :mode
                      AND s.created_at <= d.day AND s.updated_at >= d.day
                    ORDER BY s.updated_at DESC, s.id DESC
                    LIMIT 1
                ) s ON true
            )
            SELECT stats.day,
                   stats.pp, stats.play_count, stats.play_time,
                   COALESCE(r.rank, 0) AS global_rank,
                   COALESCE(p.country_rank, 0) AS country_rank,
                   COALESCE(CASE WHEN p.rank_percent > '-Infinity'::double precision
                                      AND p.rank_percent < 'Infinity'::double precision
                                 THEN p.rank_percent ELSE 0 END, 0) AS global_rank_percent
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
                pp = rs.getDouble("pp"),
                playCount = rs.getLong("play_count"),
                playTime = rs.getLong("play_time"),
                globalRank = rs.getLong("global_rank"),
                countryRank = rs.getLong("country_rank"),
                globalRankPercent = rs.getDouble("global_rank_percent"),
            )
        }
    }

    /**
     * 读取玩家当年在新表 service_call_stat 的调用记录.
     *
     * 只取统计需要的四列, 避免把 param JSONB 拉进内存. 表里的 time 是按
     * 服务器默认时区写入的 LocalDateTime, 这里按同一时区还原成 Instant,
     * 后续展示再统一换成北京时间.
     */
    fun findBotCalls(contactID: Long, from: Instant, to: Instant): List<YearBotCall> {
        require(from < to)
        val zone = ZoneId.systemDefault()
        return jdbc.query(
            """
            SELECT name, time, duration, group_id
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
            )
        }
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

    /**
     * 数据库的 mods 列只存了两个字符的缩写, 具体参数 (DT 倍速、DA 设置等) 在 data JSON 里.
     * mods_key 已经是 "缩写|settings" 的形式, 这里复用 TachyonScoreLite 的转换还原成 LazerMod.
     */
    private fun parseMods(modsKey: String): List<LazerMod> {
        val acronyms = modsKey.substringBefore('|').split(',').filter { it.isNotBlank() }
        if (acronyms.isEmpty()) return emptyList()
        val settings = modsKey.substringAfter('|', "{}")
        return with(TachyonScoreLite.Companion) { (acronyms to settings).toModel() }
    }

    private val scoreSelect = """
        SELECT s.id, s.beatmap_id, s.mode, s.time, s.pp, s.accuracy, s.combo, s.pass, s.fc,
               b.map_id AS beatmapset_id, b.version, b.difficulty_rating AS star_rating,
               ms.title, ms.artist, ms.creator, ms.cover AS cover_url,
               COALESCE((SELECT string_agg(acronym, ',' ORDER BY acronym COLLATE "C")
                         FROM (SELECT DISTINCT btrim(mod) AS acronym FROM unnest(s.mods) AS mod) acronyms), '')
                   || '|' || COALESCE(NULLIF(s.data, 'null'::jsonb), '{}'::jsonb)::text AS mods_key,
               t.miss AS misses,
               ${totalHits("t")} AS total_hits,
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
        LEFT JOIN tachyon_statistics t ON t.id = s.id AND t.mode = -1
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

    private val scoreMapper = RowMapper { rs: ResultSet, _: Int ->
        val modsKey = rs.getString("mods_key")
        YearSummaryScore(
            id = rs.getLong("id"),
            beatmapID = rs.getLong("beatmap_id"),
            mode = rs.getByte("mode"),
            endedAt = rs.getObject("time", OffsetDateTime::class.java).toInstant(),
            modsKey = modsKey,
            mods = parseMods(modsKey),
            pp = rs.getDouble("pp"),
            accuracy = rs.getDouble("accuracy"),
            combo = rs.getInt("combo"),
            passed = rs.getBoolean("pass"),
            perfect = rs.getBoolean("fc"),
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
