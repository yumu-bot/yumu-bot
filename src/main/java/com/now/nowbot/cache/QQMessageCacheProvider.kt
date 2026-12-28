package com.now.nowbot.cache

import com.github.benmanes.caffeine.cache.Cache
import com.github.benmanes.caffeine.cache.Caffeine
import com.mikuac.shiro.core.BotContainer
import com.mikuac.shiro.dto.event.message.GroupMessageEvent
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

@Component
class QQMessageCacheProvider(
    private val botContainer: BotContainer
) {
    data class MessageKey(
        val messageID: Long,
        val groupID: Long,
        val senderID: Long
    )

    private val messageCache: Cache<MessageKey, GroupMessageEvent> = Caffeine.newBuilder()
        .expireAfterWrite(2, TimeUnit.MINUTES)
        //.recordStats() // 为了性能，请注释
        .evictionListener<MessageKey, GroupMessageEvent> { key, _, cause ->
            // log.debug("普通消息 Key: {}, 原因: {}", key, cause.name)
            key?.let { removeIndex(it) }
        }
        .build()

    private val botSelfCache: Cache<MessageKey, GroupMessageEvent> = Caffeine.newBuilder()
        .expireAfterWrite(24, TimeUnit.HOURS)
        //.recordStats() // 为了性能，请注释
        .evictionListener<MessageKey, GroupMessageEvent> { key, _, cause ->
            // log.debug("机器消息 Key: {}, 原因: {}", key, cause.name)
            key?.let { removeIndex(it) }
        }
        .build()

    private val groupIndex = ConcurrentHashMap<Long, MutableSet<MessageKey>>()

    /**
     * 机器人消息的本地写入顺序。不同机器人实例的 message_id 不一定可以互相比较，
     * 因此不能只靠 message_id 判断哪条机器人消息才是“最后一条”。
     */
    private val botMessageOrder = ConcurrentHashMap<MessageKey, Long>()
    private val botMessageSequence = AtomicLong()

    init {
        instance = this
    }

    /**
     * 写入普通消息（原方法，内部默认 senderID 传入 event 里的发送者）
     */
    fun putMessage(message: GroupMessageEvent) {
        val messageID = message.messageId?.toLong() ?: 0L
        val senderID = message.sender?.userId ?: 0L
        val groupID = message.groupId ?: 0L

        val key = MessageKey(messageID, groupID, senderID)

        // log.debug("g: {} m: {} s: {}", groupID, messageID, senderID)

        if (senderID in botContainer.robots.keys) {
            botSelfCache.put(key, message)
            botMessageOrder[key] = botMessageSequence.incrementAndGet()
        } else {
            messageCache.put(key, message)
        }

        groupIndex.computeIfAbsent(groupID) { ConcurrentHashMap.newKeySet() }.add(key)
    }

    /**
     * 写入机器人自己发送的群消息。
     *
     * Shiro 默认会过滤掉连接到本框架的机器人 QQ 发出的群消息（group-self-bot-event-filter），
     * 所以不能只依赖收到的 message / message_sent 事件来记录机器人消息。
     * 在发送成功拿到 message_id 时直接记录，这里明确知道发送者是 [botID]，
     * 多机器人时不会把某个机器人的消息误认成另一个机器人/普通用户的消息。
     */
    fun putBotMessage(
        botID: Long,
        groupID: Long,
        messageID: Long,
        time: Long = System.currentTimeMillis() / 1000
    ) {
        val key = MessageKey(messageID, groupID, botID)

        // 只需要 messageId / sender / time，无需保存完整消息内容
        val message = GroupMessageEvent().apply {
            this.messageId = messageID.toInt()
            this.groupId = groupID
            this.time = time
            this.selfId = botID
            this.sender = GroupMessageEvent.GroupSender().apply {
                this.userId = botID
            }
        }

        botSelfCache.put(key, message)
        botMessageOrder[key] = botMessageSequence.incrementAndGet()
        groupIndex.computeIfAbsent(groupID) { ConcurrentHashMap.newKeySet() }.add(key)
    }

    /**
     * 判断某个 QQ 是否是群内已经缓存过消息的机器人。
     */
    fun isBotSender(groupID: Long, senderID: Long): Boolean {
        val keys = groupIndex[groupID] ?: return false

        return botSelfCache.getAllPresent(keys).keys.any { it.senderID == senderID }
    }

    /**
     * 高效查询：捞取某个群【所有缓存】（普通消息 + 机器人自身消息），按 ID 正序
     */
    fun getMessagesByGroup(groupID: Long): List<GroupMessageEvent> {
        val keys = groupIndex[groupID] ?: return emptyList()

        val normalMsgs = messageCache.getAllPresent(keys).values
        val botSelfMsgs = botSelfCache.getAllPresent(keys).values

        // 合并后按时间正序排列，同一秒内再按消息 ID 排列
        return (normalMsgs + botSelfMsgs).sortedWith(compareBy({ it.time ?: 0L }, { it.messageId ?: 0 }))
    }

    /**
     * 新增：仅仅捞取某个群内【机器人自己】的数据
     */
    fun getBotMessagesByGroup(groupID: Long): List<GroupMessageEvent> {
        val keys = groupIndex[groupID] ?: return emptyList()

        return botSelfCache.getAllPresent(keys).entries
            .sortedWith(
                compareBy(
                    { botMessageOrder[it.key] ?: Long.MAX_VALUE },
                    { it.value.time ?: 0L },
                    { it.value.messageId ?: 0 }
                )
            )
            .map { it.value }
    }

    /**
     * 精准查询（先查普通，再查自身）
     */
    fun getMessage(groupID: Long, messageID: Long, senderID: Long): GroupMessageEvent? {
        val key = MessageKey(messageID, groupID, senderID)
        return messageCache.getIfPresent(key) ?: botSelfCache.getIfPresent(key)
    }

    /**
     * 内部方法：清理索引
     */
    private fun removeIndex(key: MessageKey) {
        botMessageOrder.remove(key)

        val keys = groupIndex[key.groupID]
        if (keys != null) {
            keys.remove(key)
            if (keys.isEmpty()) {
                groupIndex.remove(key.groupID)
            }
        }
    }

    companion object {
        /**
         * 供非 Spring 管理的 Contact 发送消息时写入机器人消息缓存。
         */
        @JvmStatic
        var instance: QQMessageCacheProvider? = null
            private set

        private val log = LoggerFactory.getLogger(QQMessageCacheProvider::class.java)
    }
}
