package com.now.nowbot.mapper

import com.now.nowbot.entity.ServiceCallStatProjection
import com.now.nowbot.entity.ServiceCallStatistic
import com.now.nowbot.entity.ScoreVSProjection
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Query
import java.time.LocalDateTime

interface ServiceCallStatisticRepository : JpaRepository<ServiceCallStatistic, Long> {

    @Query(
        value = """
            SELECT * FROM service_call_stat
            WHERE time BETWEEN :from AND :to;
            """, nativeQuery = true
    ) fun getBetween(
        from: LocalDateTime, to: LocalDateTime
    ): List<ServiceCallStatistic>

    /**
     * 按服务名聚合整个时间段的调用统计。
     *
     * 新老两张表用 UNION ALL 合并成一份明细后在数据库里聚合，只把每个服务一行的结果传回 Java。
     * 不要再改成 SELECT * 把明细拉回内存：一年的明细有数百万行，且带 param JSONB。
     *
     * 分位数沿用原来 takePercent 的口径（按 duration 排序后取第 floor(n*p) 条，至少第 1 条），
     * 用窗口函数在库内算出，保证面板数字与旧实现一致。
     */
    @Query(
        value = """
            SELECT t.name AS name,
                   max(t.cn) AS total,
                   avg(t.duration)::float8 AS average,
                   max(CASE WHEN t.rn = t.cn - GREATEST(floor(t.cn * 0.1), 1) + 1 THEN t.duration END) AS p90,
                   max(CASE WHEN t.rn = t.cn - GREATEST(floor(t.cn * 0.5), 1) + 1 THEN t.duration END) AS p50,
                   max(CASE WHEN t.rn = GREATEST(floor(t.cn * 0.1), 1) THEN t.duration END) AS p10,
                   count(DISTINCT t.user_id) AS users
            FROM (
                SELECT u.name,
                       u.duration,
                       u.user_id,
                       row_number() OVER (PARTITION BY u.name ORDER BY u.duration) AS rn,
                       count(*) OVER (PARTITION BY u.name) AS cn
                FROM (
                    SELECT service::text AS name, time AS duration, -1::bigint AS user_id
                    FROM service_call
                    WHERE ctime BETWEEN :from AND :to
                    UNION ALL
                    SELECT name, duration, user_id
                    FROM service_call_stat
                    WHERE time BETWEEN :from AND :to
                ) u
            ) t
            GROUP BY t.name
            ORDER BY max(t.cn) DESC
            """, nativeQuery = true
    ) fun getAggregatedBetween(
        from: LocalDateTime, to: LocalDateTime
    ): List<ServiceCallStatProjection>

    @Query(
        value = """
            SELECT count(DISTINCT user_id)
            FROM (
                SELECT -1::bigint AS user_id
                FROM service_call
                WHERE ctime BETWEEN :from AND :to
                UNION ALL
                SELECT user_id
                FROM service_call_stat
                WHERE time BETWEEN :from AND :to
            ) t
            """, nativeQuery = true
    ) fun countDistinctUsersBetween(
        from: LocalDateTime, to: LocalDateTime
    ): Long

    @Query(
        value = """
            SELECT * FROM service_call_stat
            WHERE group_id = :group AND time BETWEEN :from AND :to;
            """, nativeQuery = true
    ) fun getBetweenInGroup(
        group: Long, from: LocalDateTime, to: LocalDateTime
    ): List<ServiceCallStatistic>


    @Query(
        value = """
            SELECT (param -> 'bids' ->> 0)::bigint as first_bid
            FROM service_call_stat
            WHERE group_id = :group AND time BETWEEN :from AND :to
                AND name = :name
                AND jsonb_exists(param, 'bids')
                AND jsonb_typeof(param -> 'bids') = 'array'
                AND jsonb_array_length(param -> 'bids') > 0
                AND param -> 'bids' -> 0 IS NOT NULL
                ORDER BY CASE WHEN jsonb_array_length(param -> 'bids') = 1 THEN 0 ELSE 1 END, time DESC
            LIMIT 1;
        """, nativeQuery = true
    ) fun getLastAvailableBeatmapIDByGroupAndName(
        group: Long, name: String, from: LocalDateTime, to: LocalDateTime
    ): Long?

    @Query(
        value = """
            SELECT (param -> 'bids' ->> 0)::bigint as first_bid
            FROM service_call_stat
            WHERE group_id = :group AND time BETWEEN :from AND :to
                AND jsonb_exists(param, 'bids')
                AND jsonb_typeof(param -> 'bids') = 'array'
                AND jsonb_array_length(param -> 'bids') > 0
                AND param -> 'bids' -> 0 IS NOT NULL
                ORDER BY CASE WHEN jsonb_array_length(param -> 'bids') = 1 THEN 0 ELSE 1 END , time DESC
            LIMIT 1;
        """, nativeQuery = true
    ) fun getLastAvailableBeatmapIDByGroup(
        group: Long, from: LocalDateTime, to: LocalDateTime
    ): Long?

    @Query(
        value = """
            SELECT
                (param -> 'bids' ->> 0)::bigint AS bid,
                (param -> 'uids' ->> 0)::bigint AS uid,
                (param -> 'modes' ->> 0)::int AS mode
            FROM service_call_stat
            WHERE group_id = :group AND time BETWEEN :from AND :to
                AND name = :name
                AND jsonb_exists(param, 'bids')
                AND jsonb_typeof(param -> 'bids') = 'array'
                AND jsonb_array_length(param -> 'bids') = 1
                AND jsonb_exists(param, 'uids')
                AND jsonb_typeof(param -> 'uids') = 'array'
                AND jsonb_array_length(param -> 'uids') > 0
                AND jsonb_exists(param, 'modes')
                AND jsonb_typeof(param -> 'modes') = 'array'
                AND jsonb_array_length(param -> 'modes') > 0
            ORDER BY time DESC
            LIMIT 1;
        """, nativeQuery = true
    ) fun getLastScoreProjectionByGroupAndName(
        group: Long, name: String, from: LocalDateTime, to: LocalDateTime
    ): ScoreVSProjection?

    @Query(
        value = """
            SELECT
                (param -> 'bids' ->> 0)::bigint AS bid,
                (param -> 'uids' ->> 0)::bigint AS uid,
                (param -> 'modes' ->> 0)::int AS mode
            FROM service_call_stat
            WHERE group_id = :group AND time BETWEEN :from AND :to
                AND jsonb_exists(param, 'bids')
                AND jsonb_typeof(param -> 'bids') = 'array'
                AND jsonb_array_length(param -> 'bids') = 1
                AND jsonb_exists(param, 'uids')
                AND jsonb_typeof(param -> 'uids') = 'array'
                AND jsonb_array_length(param -> 'uids') > 0
                AND jsonb_exists(param, 'modes')
                AND jsonb_typeof(param -> 'modes') = 'array'
                AND jsonb_array_length(param -> 'modes') > 0
            ORDER BY time DESC
            LIMIT 1;
        """, nativeQuery = true
    ) fun getLastScoreProjectionByGroup(
        group: Long, from: LocalDateTime, to: LocalDateTime
    ): ScoreVSProjection?

    @Query(
        value = """
            SELECT (param -> 'eids' ->> 0)::bigint AS eid
            FROM service_call_stat
            WHERE group_id = :group AND time BETWEEN :from AND :to
                AND name = :name
                AND jsonb_exists(param, 'eids')
                AND jsonb_typeof(param -> 'eids') = 'array'
                AND jsonb_array_length(param -> 'eids') = 1
                AND param -> 'eids' -> 0 IS NOT NULL
            ORDER BY time DESC
            LIMIT 1;
        """, nativeQuery = true
    ) fun getLastScoreIDByGroupAndName(
        group: Long, name: String, from: LocalDateTime, to: LocalDateTime
    ): Long?

    @Query(
        value = """
            SELECT (param -> 'eids' ->> 0)::bigint AS eid
            FROM service_call_stat
            WHERE group_id = :group AND time BETWEEN :from AND :to
                AND jsonb_exists(param, 'eids')
                AND jsonb_typeof(param -> 'eids') = 'array'
                AND jsonb_array_length(param -> 'eids') = 1
                AND param -> 'eids' -> 0 IS NOT NULL
            ORDER BY time DESC
            LIMIT 1;
        """, nativeQuery = true
    ) fun getLastScoreIDByGroup(
        group: Long, from: LocalDateTime, to: LocalDateTime
    ): Long?

    @Query(
        value = """
            SELECT (param -> 'sids' ->> 0)::bigint as first_sid
            FROM service_call_stat
            WHERE group_id = :group AND time BETWEEN :from AND :to
                AND name = :name
                AND jsonb_exists(param, 'sids')
                AND jsonb_typeof(param -> 'sids') = 'array'
                AND jsonb_array_length(param -> 'sids') > 0
                AND param -> 'sids' -> 0 IS NOT NULL
                ORDER BY CASE WHEN jsonb_array_length(param -> 'sids') = 1 THEN 0 ELSE 1 END, time DESC
            LIMIT 1;
        """, nativeQuery = true
    ) fun getLastAvailableBeatmapsetIDByGroupAndName(
        group: Long, name: String, from: LocalDateTime, to: LocalDateTime
    ): Long?

    @Query(
        value = """
            SELECT (param -> 'sids' ->> 0)::bigint as first_sid
            FROM service_call_stat
            WHERE group_id = :group AND time BETWEEN :from AND :to
                AND jsonb_exists(param, 'sids')
                AND jsonb_typeof(param -> 'sids') = 'array'
                AND jsonb_array_length(param -> 'sids') > 0
                AND param -> 'sids' -> 0 IS NOT NULL
                ORDER BY CASE WHEN jsonb_array_length(param -> 'sids') = 1 THEN 0 ELSE 1 END, time DESC
            LIMIT 1;
        """, nativeQuery = true
    ) fun getLastAvailableBeatmapsetIDByGroup(
        group: Long, from: LocalDateTime, to: LocalDateTime
    ): Long?

    @Query(
        value = """
        SELECT DISTINCT (sid_element)::bigint
        FROM (
            SELECT param -> 'sids' as sids_array
            FROM service_call_stat
            WHERE group_id = :group 
                AND name = :name
                AND time BETWEEN :from AND :to
                AND jsonb_exists(param, 'sids')
                AND jsonb_typeof(param -> 'sids') = 'array'
                AND jsonb_array_length(param -> 'sids') > 0
            ORDER BY time DESC
            LIMIT 10
        ) AS recent_records,
        LATERAL jsonb_array_elements(sids_array) AS sid_element
    """, nativeQuery = true
    )
    fun getLast10BeatmapsetIDs(
        group: Long, name: String, from: LocalDateTime, to: LocalDateTime
    ): List<Long>

    @Query(
        value = """
            SELECT (param -> 'mais' ->> 0)::bigint as first_mai
            FROM service_call_stat
            WHERE group_id = :group AND time BETWEEN :from AND :to
                AND jsonb_exists(param, 'mais')
                AND jsonb_typeof(param -> 'mais') = 'array'
                AND jsonb_array_length(param -> 'mais') > 0
                AND param -> 'mais' -> 0 IS NOT NULL
                ORDER BY CASE WHEN jsonb_array_length(param -> 'mais') = 1 THEN 0 ELSE 1 END , time DESC
            LIMIT 1;
        """, nativeQuery = true
    ) fun getLastAvailableMaiSongIDByGroup(
        group: Long, from: LocalDateTime, to: LocalDateTime
    ): Long?

    @Query(
        value = """
            SELECT (param -> 'mais' ->> 0)::bigint as first_sid
            FROM service_call_stat
            WHERE group_id = :group AND time BETWEEN :from AND :to
                AND name = :name
                AND jsonb_exists(param, 'mais')
                AND jsonb_typeof(param -> 'mais') = 'array'
                AND jsonb_array_length(param -> 'mais') > 0
                AND param -> 'mais' -> 0 IS NOT NULL
                ORDER BY CASE WHEN jsonb_array_length(param -> 'mais') = 1 THEN 0 ELSE 1 END, time DESC
            LIMIT 1;
        """, nativeQuery = true
    ) fun getLastAvailableMaiSongIDByGroupAndName(
        group: Long, name: String, from: LocalDateTime, to: LocalDateTime
    ): Long?


    @Query(
        value = """
            SELECT (param -> 'mids' ->> 0)::bigint as first_mid
            FROM service_call_stat
            WHERE group_id = :group AND time BETWEEN :from AND :to
                AND jsonb_exists(param, 'mids')
                AND jsonb_typeof(param -> 'mids') = 'array'
                AND jsonb_array_length(param -> 'mids') > 0
                AND param -> 'mids' -> 0 IS NOT NULL
                ORDER BY CASE WHEN jsonb_array_length(param -> 'mids') = 1 THEN 0 ELSE 1 END, time DESC
            LIMIT 1;
        """, nativeQuery = true
    ) fun getLastAvailableMatchIDByGroup(
        group: Long, from: LocalDateTime, to: LocalDateTime
    ): Long?

    @Query(
        value = """
            SELECT (param -> 'rids' ->> 0)::bigint as first_rid
            FROM service_call_stat
            WHERE group_id = :group AND time BETWEEN :from AND :to
                AND jsonb_exists(param, 'rids')
                AND jsonb_typeof(param -> 'rids') = 'array'
                AND jsonb_array_length(param -> 'rids') > 0
                AND param -> 'rids' -> 0 IS NOT NULL
                ORDER BY CASE WHEN jsonb_array_length(param -> 'rids') = 1 THEN 0 ELSE 1 END, time DESC
            LIMIT 1;
        """, nativeQuery = true
    ) fun getLastAvailableRoomIDByGroup(
        group: Long, from: LocalDateTime, to: LocalDateTime
    ): Long?
}
