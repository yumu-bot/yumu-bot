package com.now.nowbot.listener

import com.mikuac.shiro.core.Bot
import com.mikuac.shiro.core.CoreEvent
import com.now.nowbot.service.RecoverableRestoreService
import org.springframework.context.annotation.Primary
import org.springframework.stereotype.Component

/**
 * 接管 Shiro 的机器人上线/离线事件。
 *
 * Shiro 默认的 [CoreEvent] 是空实现；这里用 @Primary 覆盖它，
 * 让机器人连接成功后立刻尝试恢复群聊匹配的可恢复任务。
 */
@Primary
@Component
class RecoverableCoreEvent(
    private val restoreService: RecoverableRestoreService,
) : CoreEvent() {
    override fun online(bot: Bot) {
        restoreService.onBotOnline(bot)
    }

    override fun offline(account: Long) {
        restoreService.onBotOffline(account)
    }
}
