package com.now.nowbot.service

import com.now.nowbot.entity.ServiceCallStatistic
import com.now.nowbot.qq.event.MessageEvent

interface MessageService<T> {
    /**
     * 只做指令匹配：不查数据库、不调 API、不发消息、不等待用户输入。
     *
     * 这里只回答「这条消息是否属于该服务」，参数解析、权限校验等副作用都放到 [beforeHandle]。
     */
    fun isHandle(
        event: MessageEvent,
        messageText: String,
    ): Boolean

    /**
     * 原 isHandle 中的参数解析、权限校验、查询、二次确认等副作用。
     *
     * 返回 false 表示「匹配到了，但解析后并不处理」，此时会继续尝试下一个服务。
     */
    @Throws(Throwable::class) fun beforeHandle(
        event: MessageEvent,
        messageText: String,
        data: DataValue<T>
    ): Boolean

    @Throws(Throwable::class) fun handleMessage(event: MessageEvent, param: T): ServiceCallStatistic?

    class DataValue<T> {
        var value: T? = null
    }
}
