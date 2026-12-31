package com.now.nowbot.cache

import com.fasterxml.jackson.annotation.JsonAutoDetect
import com.fasterxml.jackson.annotation.PropertyAccessor
import com.mikuac.shiro.core.BotContainer
import com.mikuac.shiro.dto.event.message.GroupMessageEvent
import com.now.nowbot.entity.QQMessageCache
import com.now.nowbot.mapper.QQMessageCacheRepository
import org.springframework.stereotype.Component
import tools.jackson.databind.MapperFeature
import tools.jackson.databind.json.JsonMapper

@Component
class QQMessageCacheProvider(
    private val botContainer: BotContainer,
    private val repository: QQMessageCacheRepository
) {
    // Shiro 的默认 JSON 会把消息段转为 CQ 字符串并忽略 plainText, 缓存直接保留原始字段.
    private val mapper = JsonMapper.builder()
        .disable(MapperFeature.USE_ANNOTATIONS)
        .changeDefaultVisibility {
            it.withVisibility(PropertyAccessor.ALL, JsonAutoDetect.Visibility.NONE)
                .withVisibility(PropertyAccessor.FIELD, JsonAutoDetect.Visibility.ANY)
        }
        .build()

    init {
        instance = this
    }

    fun putMessage(message: GroupMessageEvent): Boolean {
        val senderID = message.sender?.userId ?: message.userId ?: return false
        val botID = message.selfId ?: return false
        val isBot = senderID == botID || senderID in botContainer.robots.keys
        val time = message.time ?: return false
        repository.put(
            message.groupId ?: return false, message.messageId?.toLong() ?: return false, senderID, botID, isBot,
            if (time >= 10_000_000_000L) time / 1000 else time,
            if (isBot) null else mapper.writeValueAsString(message)
        )
        return !isBot
    }

    // Shiro 可能过滤机器人自身事件, 发送成功时需要主动记录.
    fun putBotMessage(
        botID: Long,
        groupID: Long,
        messageID: Long,
        time: Long = System.currentTimeMillis() / 1000
    ) {
        repository.put(groupID, messageID, botID, botID, true, time, null)
    }

    fun isBotSender(groupID: Long, senderID: Long): Boolean = repository.isBotSender(groupID, senderID)

    fun getMessagesByGroup(groupID: Long): List<GroupMessageEvent> = repository.messages(groupID).map(::restore)

    fun getBotMessagesByGroup(groupID: Long): List<GroupMessageEvent> = repository.botMessages(groupID).map(::restore)

    fun getLatestBotMessage(groupID: Long): GroupMessageEvent? = repository.latestBotMessage(groupID)?.let(::restore)

    fun sentMessageID(groupID: Long, senderID: Long, messageID: Long, time: Long): Long? {
        val rows = repository.sentMessages(groupID, senderID, messageID, time)
        return rows.firstOrNull { it.messageID == messageID }?.messageID ?: rows.singleOrNull()?.messageID
    }

    fun getMessage(groupID: Long, messageID: Long, senderID: Long): GroupMessageEvent? =
        repository.message(groupID, messageID, senderID)?.let(::restore)

    private fun restore(row: QQMessageCache): GroupMessageEvent {
        row.payload?.let { return mapper.readValue(it, GroupMessageEvent::class.java) }
        return GroupMessageEvent().apply {
            messageId = row.messageID.toInt()
            groupId = row.groupID
            time = row.messageTime
            selfId = row.botID
            sender = GroupMessageEvent.GroupSender().apply { userId = row.senderID }
        }
    }

    companion object {
        @JvmStatic
        var instance: QQMessageCacheProvider? = null
            private set
    }
}
