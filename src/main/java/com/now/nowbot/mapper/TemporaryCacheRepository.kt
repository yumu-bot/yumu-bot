package com.now.nowbot.mapper

import com.now.nowbot.util.JacksonUtil
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.stereotype.Repository
import org.springframework.transaction.annotation.Transactional
import javax.sql.DataSource

@Repository
class TemporaryCacheRepository(dataSource: DataSource) {
    private val jdbc = JdbcTemplate(dataSource)

    data class Entry(val version: Long, val json: String) {
        inline fun <reified T : Any> decode(): T = requireNotNull(JacksonUtil.parseObject<T>(json))
    }

    fun get(namespace: String, key: String): Entry? = jdbc.query(
        "SELECT version, value FROM temporary_cache WHERE namespace = ? AND cache_key = ? AND expires_at > $NOW",
        { rs, _ -> Entry(rs.getLong(1), rs.getString(2)) }, namespace, key
    ).singleOrNull()

    fun put(namespace: String, key: String, value: Any, ttl: Long): Long = jdbc.queryForObject(
        """INSERT INTO temporary_cache (namespace, cache_key, value, expires_at)
           VALUES (?, ?, CAST(? AS jsonb), $NOW + ?)
           ON CONFLICT (namespace, cache_key) DO UPDATE SET
               value = excluded.value, version = excluded.version, expires_at = excluded.expires_at
           RETURNING version""",
        Long::class.java, namespace, key, JacksonUtil.mapper.writeValueAsString(value), ttl
    )!!

    fun replace(namespace: String, key: String, version: Long, value: Any, ttl: Long): Boolean = jdbc.update(
        """UPDATE temporary_cache SET value = CAST(? AS jsonb), version = DEFAULT, expires_at = $NOW + ?
           WHERE namespace = ? AND cache_key = ? AND version = ? AND expires_at > $NOW""",
        JacksonUtil.mapper.writeValueAsString(value), ttl, namespace, key, version
    ) == 1

    fun remove(namespace: String, key: String, version: Long): Boolean = jdbc.update(
        "DELETE FROM temporary_cache WHERE namespace = ? AND cache_key = ? AND version = ? AND expires_at > $NOW",
        namespace, key, version
    ) == 1

    @Transactional
    fun <T : Any> withLock(namespace: String, key: String, action: () -> T): T {
        jdbc.queryForObject(
            "SELECT 1 FROM pg_advisory_xact_lock(hashtext(?), hashtext(?))",
            Int::class.java,
            namespace,
            key
        )
        return action()
    }

    private companion object {
        const val NOW = "floor(extract(epoch FROM statement_timestamp()))::bigint"
    }
}
