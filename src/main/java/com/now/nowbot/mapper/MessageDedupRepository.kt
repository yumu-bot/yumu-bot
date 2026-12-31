package com.now.nowbot.mapper

import com.now.nowbot.entity.MessageDedup
import org.springframework.data.jpa.repository.Modifying
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.Repository
import org.springframework.data.repository.query.Param
import org.springframework.transaction.annotation.Transactional

interface MessageDedupRepository : Repository<MessageDedup, String> {
    @Transactional
    @Modifying
    @Query(
        nativeQuery = true, value = """
        INSERT INTO message_dedup (message_key, bot_id, created_at, expires_at)
        SELECT :key, CAST(:bot AS bigint), ts, ts + :ttl
        FROM (SELECT CAST(floor(extract(epoch FROM statement_timestamp())) AS bigint) AS ts) t
        ON CONFLICT (message_key) DO UPDATE
        SET bot_id = EXCLUDED.bot_id, created_at = EXCLUDED.created_at, expires_at = EXCLUDED.expires_at
        WHERE message_dedup.expires_at <= EXCLUDED.created_at
    """
    )
    fun claim(@Param("key") key: String, @Param("bot") bot: Long?, @Param("ttl") ttl: Long): Int
}
