package com.now.nowbot.mapper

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
