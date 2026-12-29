package com.now.nowbot.model.recoverable

import com.now.nowbot.entity.Recoverable
import com.now.nowbot.qq.contact.Group
import com.now.nowbot.qq.event.MessageEvent
import com.now.nowbot.util.JacksonUtil
import tools.jackson.databind.JsonNode

/**
 * 可恢复任务的参数快照（可选）。
 *
 * 只在真正需要恢复时使用。服务可以把任意 JSON 放进
 * [com.now.nowbot.entity.Recoverable.param]，不需要把所有消息都写进来。
 * 这里只是提供一种通用结构：机器人、群聊、触发消息和任务自身的数据。
 *
 * 创建任务时用 [of] 从 [MessageEvent] 生成；恢复时用 [dataAs] 把 [data]
 * 转回任务自己的参数类型。
 */
data class RecoverableParam(
    /** 任务触发时使用的机器人 QQ */
    val botID: Long? = null,

    /** 任务所在的聊天：群聊为群号，私聊为对方 QQ */
    val chatID: Long? = null,

    /** 是否为群聊 */
    val isGroup: Boolean = false,

    /** 触发任务的用户 QQ */
    val userID: Long? = null,

    /** 触发任务的原始消息（可选，只记录触发消息，不记录消息历史） */
    val message: String? = null,

    /** 任务自身需要保存的参数 */
    val data: JsonNode? = null,
) {
    inline fun <reified T> dataAs(): T? = JacksonUtil.parseObject(data)

    companion object {
        fun of(event: MessageEvent, data: Any? = null): RecoverableParam {
            return RecoverableParam(
                botID = event.bot?.getBotID(),
                chatID = event.subject.contactID,
                isGroup = event.subject is Group,
                userID = event.sender.contactID,
                message = event.rawMessage,
                data = data?.let { JacksonUtil.mapper.valueToTree(it) },
            )
        }
    }
}

/**
 * 把 [Recoverable.param] 解析成 [RecoverableParam]。
 *
 * 适合在 [com.now.nowbot.service.RecoverableService.resume] 里重新加载
 * 机器人、群聊和触发消息。
 */
fun Recoverable.recoverableParam(): RecoverableParam? {
    return param?.let { JacksonUtil.parseObject<RecoverableParam>(it) }
}

/**
 * 直接取出任务自己的参数。
 *
 * 例如：
 * ```
 * val data = recoverable.recoverableData<MatchListenerData>() ?: return false
 * ```
 */
inline fun <reified T> Recoverable.recoverableData(): T? {
    return recoverableParam()?.dataAs<T>()
}
