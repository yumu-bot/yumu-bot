package com.now.nowbot.mapper

import com.now.nowbot.entity.Captcha
import org.springframework.data.jpa.repository.Modifying
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.Repository

interface CaptchaRepository : Repository<Captcha, String> {
    @Query(value = "SELECT 1 FROM pg_advisory_xact_lock(:userID)", nativeQuery = true)
    fun lockUser(userID: Long): Int

    @Modifying
    @Query(
        value = """
        INSERT INTO captcha (code, user_id, used, expires_at)
        VALUES (:code, :userID, false, cast(floor(extract(epoch FROM statement_timestamp())) AS bigint) + 120)
        ON CONFLICT (code) DO UPDATE SET
            user_id = excluded.user_id, used = false, expires_at = excluded.expires_at
        WHERE captcha.expires_at <= floor(extract(epoch FROM statement_timestamp()))
    """, nativeQuery = true
    )
    fun issue(code: String, userID: Long): Int

    @Modifying
    @Query(
        value = """
        DELETE FROM captcha WHERE user_id = :userID AND NOT used AND code <> :code
            AND expires_at > floor(extract(epoch FROM statement_timestamp()))
    """, nativeQuery = true
    )
    fun invalidateOthers(userID: Long, code: String): Int

    @Query(
        value = """
        WITH consumed AS (
            UPDATE captcha
            SET used = true, expires_at = cast(floor(extract(epoch FROM statement_timestamp())) AS bigint) + 600
            WHERE code = :code AND NOT used AND expires_at > floor(extract(epoch FROM statement_timestamp()))
            RETURNING user_id
        )
        SELECT user_id FROM consumed
    """, nativeQuery = true
    )
    fun consume(code: String): Long?

    @Query(
        value = """
        SELECT user_id FROM captcha
        WHERE code = :code AND used AND expires_at > floor(extract(epoch FROM statement_timestamp()))
    """, nativeQuery = true
    )
    fun findUsedUserID(code: String): Long?
}
