package com.now.nowbot.mapper

import com.now.nowbot.entity.Bounty
import com.now.nowbot.entity.BountyCompletion
import org.springframework.data.domain.Pageable
import org.springframework.data.domain.Slice
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Modifying
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.Repository
import org.springframework.transaction.annotation.Transactional
import java.time.OffsetDateTime

private const val ACTIVE = """
    b.cancelled_at IS NULL AND b.expires_at > CURRENT_TIMESTAMP
    AND (b.max_winners IS NULL OR b.winner_count < b.max_winners)
"""

private const val ELIGIBLE = """
    $ACTIVE AND NOT EXISTS (
        SELECT 1 FROM osu_bounty_completion c WHERE c.bounty_id = b.id AND (
            (c.qq = :qq AND c.qq_banned) OR
            (c.kicked_at IS NULL AND (c.qq = :qq OR c.user_id = :userID))
        )
    )
"""

interface BountyRepository : JpaRepository<Bounty, Long> {
    fun findByGroupIDAndId(groupID: Long, id: Long): Bounty?

    @Query(
        value = "SELECT b.* FROM osu_bounty b WHERE b.group_id = :groupID AND $ACTIVE ORDER BY b.id DESC",
        nativeQuery = true
    )
    fun active(groupID: Long, pageable: Pageable): Slice<Bounty>

    @Query(
        value = "SELECT b.* FROM osu_bounty b WHERE b.group_id = :groupID AND NOT ($ACTIVE) ORDER BY b.id DESC",
        nativeQuery = true
    )
    fun history(groupID: Long, pageable: Pageable): Slice<Bounty>

    @Query(
        value = """
        SELECT b.* FROM osu_bounty b WHERE b.group_id = :groupID AND b.id = COALESCE(:id, b.id)
        AND $ELIGIBLE ORDER BY b.id
    """, nativeQuery = true
    )
    fun eligible(groupID: Long, id: Long?, qq: Long, userID: Long): List<Bounty>

    @Transactional
    @Modifying
    @Query(
        value = """
        UPDATE osu_bounty b SET cancelled_at = CURRENT_TIMESTAMP
        WHERE b.group_id = :groupID AND b.id = :id AND $ACTIVE
    """, nativeQuery = true
    )
    fun cancel(groupID: Long, id: Long): Int
}

interface BountyCompletionRepository : Repository<BountyCompletion, Long> {
    interface KickedScore {
        val bountyID: Long
        val scoreID: Long
    }

    @Query(
        """
        select c from BountyCompletion c join fetch c.bounty b
        where b.groupID = :groupID and b.id = :id
        order by c.kickedAt asc nulls first, c.scoreTime, c.id
    """
    )
    fun results(groupID: Long, id: Long, pageable: Pageable): Slice<BountyCompletion>

    @Query(
        """
        select c from BountyCompletion c join fetch c.bounty b
        where b.groupID = :groupID and c.qq = :qq and c.kickedAt is null order by c.id desc
    """
    )
    fun mine(groupID: Long, qq: Long, pageable: Pageable): Slice<BountyCompletion>

    @Query(
        """
        select c from BountyCompletion c join fetch c.bounty b
        where b.groupID = :groupID and b.id = :id and c.qq = :qq and c.kickedAt is null
    """
    )
    fun proof(groupID: Long, id: Long, qq: Long): BountyCompletion?

    @Query(
        """
        select count(c) + 1 from BountyCompletion c
        where c.bounty.groupID = :groupID and c.bounty.id = :id and c.kickedAt is null
        and (c.scoreTime < :time or (c.scoreTime = :time and c.id < :receipt))
    """
    )
    fun position(groupID: Long, id: Long, time: OffsetDateTime, receipt: Long): Long

    @Query(
        """
        select b.id as bountyID, c.scoreID as scoreID from BountyCompletion c join c.bounty b
        where b.groupID = :groupID and b.id in :ids and c.userID = :userID and c.kickedAt is not null
    """
    )
    fun kicked(groupID: Long, ids: Collection<Long>, userID: Long): List<KickedScore>

    @Query(
        value = """
        WITH claimed AS (
            UPDATE osu_bounty b SET winner_count = b.winner_count + 1
            WHERE b.group_id = :groupID AND b.id = :id AND b.beatmap_id = :beatmapID
              AND :scoreTime >= b.created_at AND :scoreTime < b.expires_at AND :scoreTime <= CURRENT_TIMESTAMP
              AND $ELIGIBLE
              AND NOT EXISTS (SELECT 1 FROM osu_bounty_completion c WHERE c.bounty_id = b.id AND c.score_id = :scoreID)
            RETURNING b.id
        ), registered AS (
            INSERT INTO osu_bounty_completion
                (bounty_id, qq, user_id, username, score_id, score_time, submitted_at, score_snapshot, qq_banned)
            SELECT id, :qq, :userID, :username, :scoreID, :scoreTime, CURRENT_TIMESTAMP, CAST(:snapshot AS jsonb), false
            FROM claimed RETURNING id
        ) SELECT id FROM registered
    """, nativeQuery = true
    )
    fun register(
        groupID: Long, id: Long, beatmapID: Long, qq: Long, userID: Long,
        username: String, scoreID: Long, scoreTime: OffsetDateTime, snapshot: String,
    ): Long?

    @Transactional
    @Modifying
    @Query(
        value = """
        WITH removed AS (
            UPDATE osu_bounty_completion c SET kicked_at = CURRENT_TIMESTAMP, qq_banned = true
            FROM osu_bounty b WHERE b.group_id = :groupID AND b.id = :id AND c.bounty_id = b.id
              AND c.score_id = :scoreID AND c.kicked_at IS NULL RETURNING c.bounty_id
        ) UPDATE osu_bounty b SET winner_count = b.winner_count - 1 FROM removed WHERE b.id = removed.bounty_id
    """, nativeQuery = true
    )
    fun kick(groupID: Long, id: Long, scoreID: Long): Int

    @Transactional
    @Modifying
    @Query(
        value = """
        UPDATE osu_bounty_completion c SET qq_banned = false FROM osu_bounty b
        WHERE b.group_id = :groupID AND b.id = :id AND c.bounty_id = b.id
          AND c.qq = :qq AND c.kicked_at IS NOT NULL AND c.qq_banned
    """, nativeQuery = true
    )
    fun unban(groupID: Long, id: Long, qq: Long): Int
}
