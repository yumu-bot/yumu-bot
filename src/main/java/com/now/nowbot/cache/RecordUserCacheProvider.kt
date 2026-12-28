package com.now.nowbot.cache

import com.github.benmanes.caffeine.cache.Cache
import com.github.benmanes.caffeine.cache.Caffeine
import com.now.nowbot.model.enums.OsuMode
import com.now.nowbot.model.osu.RecordUser
import org.springframework.stereotype.Component
import java.time.LocalDate
import java.util.concurrent.TimeUnit

/**
 * 由数据库记录重建出的 [RecordUser] 缓存，保留 24 小时。
 */
@Component
class RecordUserCacheProvider {
    data class Key(
        val qq: Long,
        val userID: Long,
        val mode: OsuMode,
        val date: LocalDate,
    )

    private val cache: Cache<Key, RecordUser> = Caffeine.newBuilder()
        .expireAfterWrite(24, TimeUnit.HOURS)
        .maximumSize(100_000)
        .build()

    fun getAllPresent(keys: Collection<Key>): Map<Key, RecordUser> {
        return cache.getAllPresent(keys)
    }

    fun putAll(values: Map<Key, RecordUser>) {
        cache.putAll(values)
    }

    fun put(key: Key, value: RecordUser) {
        cache.put(key, value)
    }

    fun invalidateAll() {
        cache.invalidateAll()
    }
}
