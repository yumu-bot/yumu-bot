package com.now.nowbot.qq.event

import com.fasterxml.jackson.annotation.JsonProperty
import com.mikuac.shiro.core.Bot
import com.now.nowbot.qq.message.MessageChain
import com.now.nowbot.throwable.botRuntimeException.UnsupportedOperationException

class MessageSender {
    //    user_id	number (int64)	发送者 QQ 号
    @JsonProperty("user_id")
    var userId: Long = 0

    @JsonProperty("nickname")
    var nickname: String = ""

    @JsonProperty("card")
    var card: String = ""

    @JsonProperty("sex")
    var sex: String = ""

    @JsonProperty("age")
    var age: Int = 0

    @JsonProperty("area")
    var area: String = ""

    @JsonProperty("level")
    var level: String = ""

    @JsonProperty("role")
    var role: String = ""

    @JsonProperty("title")
    var title: String = ""
}

// 定义一个可以接收任何格式消息的类
class FlexibleGetMsgResp {
    @JsonProperty("group_id")
    var groupID: Long? = null

    @JsonProperty("message_id")
    var messageID: Int? = null

    @JsonProperty("message")
    var message: Any? = null // 关键：Any 可以接收 String 或 List

    @JsonProperty("sender")
    var sender: MessageSender? = null

    @JsonProperty("time")
    var time: Int? = null
}

@Throws(UnsupportedOperationException::class)
fun Bot.getMessageFromStringOrArray(messageID: Int): MessageChain? {
    val data = getResponseFromStringOrArray(messageID)

    // 这里的 data.message 可能是 String，也可能是 ArrayList
    val finalMessageChain = when (val raw = data.message) {
        is String -> MessageChain.MessageChainParser.parse(raw) // 用之前的正则解析
        is List<*> -> MessageChain.parseMessageArray(raw)      // 解析数组格式
        else -> null
    }

    return finalMessageChain
}

@Throws(UnsupportedOperationException::class)
fun Bot.getResponseFromStringOrArray(messageID: Int): FlexibleGetMsgResp {
    val response = this.customRawRequest(
        { "get_msg" },
        mapOf("message_id" to messageID),
        FlexibleGetMsgResp::class.java
    )

    val data = response?.data ?: throw UnsupportedOperationException.BotOperation.MessageUnavailable(messageID)

    return data
}
