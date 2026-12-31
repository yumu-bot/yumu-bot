package com.now.nowbot.mapper

import com.now.nowbot.entity.QQMessageCache
import org.springframework.data.jpa.repository.Modifying
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.Repository
import org.springframework.transaction.annotation.Transactional

private const val ACTIVE = "expires_at > cast(floor(extract(epoch from statement_timestamp())) as bigint)"

// 空路径取文本, 兼容旧版 JSON 对象和新版以 JSON 字符串保存的事件.
private const val GROUP_MESSAGES = """
    select id, group_id, message_id, sender_id, bot_id, is_bot, message_time, payload #>> '{}' as payload, expires_at
    from qq_message_cache where group_id = :groupID and $ACTIVE"""

interface QQMessageCacheRepository : Repository<QQMessageCache, Long> {
    @Transactional
    @Modifying
    @Query(
        nativeQuery = true, value = """
        insert into qq_message_cache (group_id, message_id, sender_id, bot_id, is_bot, message_time, payload, expires_at)
        values (:groupID, :messageID, :senderID, :botID, :isBot, :time, to_jsonb(cast(:payload as text)),
                cast(floor(extract(epoch from statement_timestamp())) as bigint) + case when :isBot then 86400 else 120 end)
        on conflict (group_id, message_id, sender_id, bot_id) do update
        set id = excluded.id, is_bot = excluded.is_bot, message_time = excluded.message_time,
            payload = excluded.payload, expires_at = excluded.expires_at
        where qq_message_cache.message_time < excluded.message_time
           or qq_message_cache.expires_at <= floor(extract(epoch from statement_timestamp()))
           or (excluded.is_bot and not qq_message_cache.is_bot)
    """
    )
    fun put(
        groupID: Long,
        messageID: Long,
        senderID: Long,
        botID: Long,
        isBot: Boolean,
        time: Long,
        payload: String?
    ): Int

    @Query(
        nativeQuery = true,
        value = "select exists(select 1 from qq_message_cache where group_id = :groupID and sender_id = :senderID and is_bot and $ACTIVE)"
    )
    fun isBotSender(groupID: Long, senderID: Long): Boolean

    @Query(nativeQuery = true, value = "$GROUP_MESSAGES order by message_time, message_id")
    fun messages(groupID: Long): List<QQMessageCache>

    @Query(nativeQuery = true, value = "$GROUP_MESSAGES and is_bot order by id")
    fun botMessages(groupID: Long): List<QQMessageCache>

    @Query(nativeQuery = true, value = "$GROUP_MESSAGES and is_bot and bot_id = sender_id order by id desc limit 1")
    fun latestBotMessage(groupID: Long): QQMessageCache?

    @Query(
        nativeQuery = true, value = """$GROUP_MESSAGES and is_bot and sender_id = :senderID and bot_id = sender_id
        and (message_id = :messageID or message_time = :time)
        order by (message_id = :messageID) desc limit 2"""
    )
    fun sentMessages(groupID: Long, senderID: Long, messageID: Long, time: Long): List<QQMessageCache>

    @Query(
        nativeQuery = true,
        value = "$GROUP_MESSAGES and message_id = :messageID and sender_id = :senderID order by is_bot, id desc limit 1"
    )
    fun message(groupID: Long, messageID: Long, senderID: Long): QQMessageCache?
}
