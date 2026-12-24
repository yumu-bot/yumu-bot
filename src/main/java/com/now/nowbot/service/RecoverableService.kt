package com.now.nowbot.service

import com.mikuac.shiro.core.BotContainer
import com.now.nowbot.entity.Recoverable
import com.now.nowbot.qq.event.GroupMessageEvent
import com.now.nowbot.qq.message.MessageChain
import com.now.nowbot.qq.onebot.Bot as OneBotBot
import com.now.nowbot.qq.onebot.contact.Group as OneBotGroup
import com.now.nowbot.qq.onebot.contact.GroupContact as OneBotGroupContact

/**
 * [RecoverableService.resume] 的结果。
 */
enum class RecoverableResumeResult {
    /** 已经接管快照，任务继续运行。 */
    RESUMED,

    /** 快照里的任务都已经结束，不需要再恢复，管理端应把记录标记为完成。 */
    FINISHED,

    /** 暂时无法恢复，保留快照稍后重试。 */
    RETRY,
}

/**
 * 可恢复服务。
 *
 * 需要跨重启继续运行的服务实现该接口。实现类必须指定稳定的 Bean 名称，
 * 例如 `@Service("MATCH_LISTENER")`；该名称会写入 [Recoverable.name]，
 * 启动时 [RecoverableManager] 按名称把任务路由回来。
 *
 * 方法形状参考 [com.now.nowbot.qq.tencent.TencentMessageService]：
 * - [pause] 类似 accept，返回 null 表示当前没有需要保存的任务；
 * - [resume] 返回 [RecoverableResumeResult]，表示已接管、已经结束或稍后重试。
 *
 * [pause] 只会在应用停机时调用一次，不会在每条消息到达时调用。只有仍然持有
 * 进行中任务的服务才需要返回 [Recoverable]；没有任务时返回 null，管理器不会
 * 为它生成新快照，只会把旧记录标记完成并清空参数。
 */
interface RecoverableService {
    /**
     * 暂停当前服务，生成需要落库的 [Recoverable]。
     *
     * 只在停机时调用。param 的内容由服务自己决定，不需要把消息历史全部写进去，
     * 只保留恢复所必需的状态即可。没有任务时返回 null。
     *
     * [com.now.nowbot.model.recoverable.RecoverableParam] 只是可选的通用包装，
     * 方便保存机器人、群聊和触发消息；服务也可以直接把任意 JSON 放进 param。
     *
     * @param current 当前服务实例，一般就是 this
     * @return null 表示当前没有正在进行的任务
     */
    fun pause(current: RecoverableService): Recoverable?

    /**
     * 恢复一条由本服务暂停的任务。
     *
     * 实现里通常需要：
     * 1. 从 [Recoverable.param] 重新解析参数；
     * 2. 把任务实例重新写回内存（监听器、游戏房间、Map 等）；
     * 3. 必要时重新获取机器人、群聊等上下文。
     *
     * 可以直接使用 [com.now.nowbot.model.recoverable.recoverableParam] 或
     * [com.now.nowbot.model.recoverable.recoverableData] 简化解析。
     * 如果需要重建群聊消息事件，可以使用 [restoreGroupMessageEvent]。
     *
     * @return 见 [RecoverableResumeResult]；只有 [RecoverableResumeResult.RESUMED] 会继续运行，
     * [RecoverableResumeResult.FINISHED] 会由管理端把任务标记为完成
     */
    fun resume(recoverable: Recoverable): RecoverableResumeResult

    /**
     * 返回这条任务涉及的群号。
     *
     * 机器人上线后，恢复服务会拿它所在的群聊和这里做匹配；只有匹配上的任务才会
     * 在目标群发送恢复提示并执行 [resume]。默认返回空集合，表示不按群聊自动恢复。
     */
    fun targetGroups(recoverable: Recoverable): Set<Long> = emptySet()

    /**
     * 是否不需要等待机器人上线，应用启动后立即恢复。
     *
     * 适用于群聊无关的全局状态（例如机器人全局令牌）。返回 true 的任务不会发送
     * 群聊恢复提示，也不要求 [targetGroups] 匹配到任何群；默认 false。
     */
    fun restoreImmediately(recoverable: Recoverable): Boolean = false

    companion object {
        /**
         * 根据任务快照里的机器人 / 群聊信息，恢复一个可以继续发送消息的群聊事件。
         *
         * @param botContainer 当前已连接的机器人容器
         * @param botID 任务触发时使用的机器人 QQ；为空时按群聊自动寻找
         * @param groupID 群号
         * @param senderID 触发任务的用户 QQ
         * @param senderName 触发任务的用户昵称，可为空
         * @param rawMessage 触发消息的原文，可为空
         * @return 找不到可用的机器人时返回 null
         */
        fun restoreGroupMessageEvent(
            botContainer: BotContainer,
            botID: Long?,
            groupID: Long,
            senderID: Long,
            senderName: String? = null,
            rawMessage: String = "",
        ): GroupMessageEvent? {
            // 同一个群可能有多个机器人，优先让当前在线且位于该群的机器人接手，
            // 不再强绑定暂停时的 botID。
            val trueBot = RecoverableRestoreService.findBotForGroup(groupID)
                ?: botID?.let { botContainer.robots[it] }
                ?: botContainer.robots.values.firstOrNull { bot ->
                    bot.groupList.data?.any { it.groupId == groupID } == true
                }
                ?: return null

            val group = OneBotGroup(trueBot, groupID)
            val sender = OneBotGroupContact(trueBot, senderID, groupID, senderName)

            return RestoredGroupMessageEvent(
                botWrapper = OneBotBot(trueBot),
                groupContact = group,
                senderContact = sender,
                rawMessage = rawMessage,
            )
        }
    }
}

/**
 * 由数据库快照恢复出来的群聊消息事件。
 *
 * 它只负责把消息继续发回原来的群，不携带原始消息链；任务需要的是会话本身，
 * 而不是历史消息。
 */
private class RestoredGroupMessageEvent(
    private val botWrapper: OneBotBot,
    private val groupContact: OneBotGroup,
    private val senderContact: OneBotGroupContact,
    override val rawMessage: String,
) : GroupMessageEvent {
    override val bot: com.now.nowbot.qq.Bot
        get() = botWrapper

    override val subject: com.now.nowbot.qq.contact.Group
        get() = groupContact

    override val sender: com.now.nowbot.qq.contact.GroupContact
        get() = senderContact

    override val message = MessageChain(emptyList())

    override val textMessage = rawMessage
}
