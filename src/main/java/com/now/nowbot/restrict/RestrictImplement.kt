package com.now.nowbot.restrict

import com.now.nowbot.qq.event.GroupMessageEvent
import com.now.nowbot.qq.event.MessageEvent
import com.now.nowbot.qq.message.MessageChain
import com.now.nowbot.qq.tencent.TencentMessageService
import com.now.nowbot.restrict.RestrictTargetType.*
import com.now.nowbot.service.MessageService
import com.now.nowbot.service.PassiveMessageHandler
import com.now.nowbot.throwable.TipsException
import com.now.nowbot.throwable.TipsRuntimeException
import com.now.nowbot.util.AsyncMessageUtil
import com.now.nowbot.util.ContextUtil
import com.now.nowbot.util.DataUtil.findCauseOfType
import com.now.nowbot.util.command.PATTERN_EXCLAMATION
import com.now.nowbot.util.command.PATTERN_IGNORE
import com.now.nowbot.util.command.PATTERN_SLASH
import jakarta.annotation.PostConstruct
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component
import java.util.concurrent.ConcurrentHashMap
import kotlin.time.Clock

@Component
class RestrictImplement(
    private val restrictRecordRepository: RestrictRecordRepository,
    private val passiveMessageHandlers: List<PassiveMessageHandler>,
) {
    companion object {
        private val log = LoggerFactory.getLogger(RestrictImplement::class.java)

        @Volatile
        private var instance: RestrictImplement? = null

        // 全局超级管理员列表
        // 如果你已经看到这里了，就随便你改咯，反正我认为你应该能遵守我们的协议，对吧？

        val SUPER_USERS: Set<Long> = setOf(
            -17064371, 365246692, 3228981717, 1340691940, 3145729213, 1563653406, 2070701187
        )

        // 服务映射表
        private val serviceMap = LinkedHashMap<String, MessageService<Any>>()
        private val serviceMap4TX = LinkedHashMap<String, TencentMessageService<Any>>()

        // 前置极速判断缓存：记录当前存在“有效封禁/屏蔽”的用户与群组 ID
        private val restrictedUsers = ConcurrentHashMap.newKeySet<Long>()
        private val restrictedGroups = ConcurrentHashMap.newKeySet<Long>()
        private val restrictedServices = ConcurrentHashMap.newKeySet<String>()

        // 指令快速匹配正则与前缀
        private val DICE_PATTERN = Regex("^($PATTERN_EXCLAMATION|$PATTERN_SLASH|(?<dice>\\d+))\\s*(?i)(ym)?(dice|roll|d(?!${PATTERN_IGNORE})).*").toPattern()
        private val PREFIX = "!！?？#＃/\\".toSet()

        /**
         * 极速消息预筛选器 (O(1) 过滤非指令消息)
         */
        private fun filterMessage(raw: String): Boolean {
            var i = 0
            while (i < raw.length && raw[i].isWhitespace()) i++
            if (i == raw.length) return false

            val firstChar = raw[i]
            if (firstChar in PREFIX) return true

            if (firstChar.isDigit()) {
                val matcher = DICE_PATTERN.matcher(raw)
                return matcher.region(i, raw.length).lookingAt()
            }
            return false
        }

        fun notifyWaiters(event: MessageEvent, isCommand: Boolean = filterMessage(event.textMessage)) {
            if (isCommand) {
                // 新指令取消旧的问答, 但仍需唤醒 AsyncLock.
                AsyncMessageUtil.cancelPrompts(event)
                AsyncMessageUtil.putLocks(event)
            } else {
                AsyncMessageUtil.put(event)
            }
        }

        fun onMessage(event: MessageEvent, errorHandle: (MessageEvent, Throwable) -> Unit) {
            val delegate = instance ?: throw IllegalStateException("RestrictImplement 未被 Spring 初始化，请检查启动流程！")
            delegate.onMessage(event, errorHandle)
        }

        fun onTencentMessage(event: MessageEvent, onMessage: (MessageChain?) -> Unit) {
            val delegate = instance ?: throw IllegalStateException("RestrictImplement 未被 Spring 初始化，请检查启动流程！")
            try {
                ContextUtil.setContext(ContextUtil.IS_TENCENT_MESSAGE, true)
                delegate.onTencentMessage(event, onMessage)
            } finally {
                ContextUtil.remove()
            }
        }
    }

    /**
     * 应用启动时加载所有的服务与初始化内存黑名单缓存
     */
    @Synchronized
    fun init(
        services: Map<String, MessageService<*>>,
        txServices: Map<String, TencentMessageService<*>>
    ) {
        serviceMap.clear()
        serviceMap4TX.clear()

        @Suppress("UNCHECKED_CAST")
        services.asSequence().sortedBy { it.key }.forEach { (name, service) ->
            serviceMap[name] = service as MessageService<Any>
        }

        @Suppress("UNCHECKED_CAST")
        txServices.asSequence().sortedBy { it.key }.forEach { (name, service) ->
            serviceMap4TX[name] = service as TencentMessageService<Any>
        }

        refreshCache()
        log.info("RestrictImplement 权限拦截服务初始化完成，受限用户数: {}, 受限群组数: {}", restrictedUsers.size, restrictedGroups.size)
    }

    @PostConstruct
    fun initSelf() {
        instance = this
    }

    /**
     * 从数据库刷新 restrictedUsers 和 restrictedGroups 内存缓存
     */
    fun refreshCache() {
        val now = Clock.System.now()
        val allEnabledRecords = restrictRecordRepository.findAllRestricting()

        // 过滤出当前时间点真正处于生效状态的记录
        val activeRecords = allEnabledRecords.filter { it.isCurrentlyActive(now) }

        restrictedUsers.clear()
        restrictedGroups.clear()
        restrictedServices.clear()

        activeRecords.forEach { record ->
            when (RestrictTargetType.getByIndex(record.targetType)) {
                USER -> restrictedUsers.add(record.targetID)
                GROUP -> restrictedGroups.add(record.targetID)
                ALL -> restrictedServices.add(record.service)
            }
        }
    }

    enum class BlockStatus {
        /** 没有命中任何封禁规则。 */
        NONE,

        /** 命中了针对当前用户或群组的封禁，需要静默拦截。 */
        RESTRICTED,

        /** 命中了所有用户的全局停用，需要给出关闭提示。 */
        GLOBAL,
    }

    /**
     * 一次判断当前请求的封禁状态。
     *
     * 用户、群组和全局规则共用同一次前置缓存快速过滤，命中全局规则时直接返回，
     * 避免调度流程里分别调用 isBlocked 和 isGloballyBlocked 造成重复查询。
     */
    fun getBlockStatus(userID: Long, groupID: Long?, service: String): BlockStatus {
        // 1. 超级管理员拥有绝对豁免权
        if (userID in SUPER_USERS) return BlockStatus.NONE

        // 2. 极速前置过滤：如果用户和群聊都不在受限名单中，说明没有任何拦截规则，直接放行
        val isUserPossiblyRestricted = userID in restrictedUsers
        val isGroupPossiblyRestricted = groupID != null && groupID in restrictedGroups
        // 全局关闭所有服务时，restrictedServices 里只有 GLOBAL，因此也要把 GLOBAL 算进来。
        val isServicePossiblyRestricted = service in restrictedServices || "GLOBAL" in restrictedServices

        if (!isUserPossiblyRestricted && !isGroupPossiblyRestricted && !isServicePossiblyRestricted) {
            return BlockStatus.NONE
        }

        // 3. 详细校验：查询数据库中的具体规则（包含 GLOBAL 与指定服务）
        val now = Clock.System.now()

        // 全局规则优先：同时存在个人/群组封禁时，仍需要按全局关闭给出提示。
        if (isServicePossiblyRestricted) {
            val serviceRules = restrictRecordRepository.findActiveRules(ALL.byte, 0L, service)
            if (serviceRules.any { it.isCurrentlyActive(now) }) return BlockStatus.GLOBAL
        }

        if (isUserPossiblyRestricted) {
            val userRules = restrictRecordRepository.findActiveRules(USER.byte, userID, service)
            if (userRules.any { it.isCurrentlyActive(now) }) return BlockStatus.RESTRICTED
        }

        if (isGroupPossiblyRestricted) {
            val groupRules = restrictRecordRepository.findActiveRules(GROUP.byte, groupID, service)
            if (groupRules.any { it.isCurrentlyActive(now) }) return BlockStatus.RESTRICTED
        }

        return BlockStatus.NONE
    }

    /**
     * 判断当前请求是否应该被拦截
     */
    fun isBlocked(userID: Long, groupID: Long?, service: String): Boolean {
        return getBlockStatus(userID, groupID, service) != BlockStatus.NONE
    }

    /**
     * 判断服务是否被全局停用（即 SwitchService 的操作对象为所有人，或关闭了所有服务）。
     *
     * 与 [isBlocked] 不同，这里只关心全局规则；用户或群组的单独封禁不会触发提示。
     */
    fun isGloballyBlocked(userID: Long, service: String): Boolean {
        return getBlockStatus(userID, null, service) == BlockStatus.GLOBAL
    }

    /**
     * 标准消息监听入口
     */
    fun onMessage(event: MessageEvent, errorHandle: (MessageEvent, Throwable) -> Unit) {
        val textMessage = event.textMessage
        val isCommand = filterMessage(textMessage)
        notifyWaiters(event, isCommand)

        if (!isCommand) {
            // 不是指令时，交给正在等待普通输入的会话（例如 !am 手动补录别名）。
            val messageText = textMessage.trim()

            for (handler in passiveMessageHandlers) {
                try {
                    if (handler.handlePassiveMessage(event, messageText)) break
                } catch (e: Throwable) {
                    errorHandle(event, e)
                    break
                }
            }
            return
        }

        val messageText = textMessage.trim()
        val uid = event.sender.contactID
        val gid = (event as? GroupMessageEvent)?.group?.contactID

        // 命中了全局关闭的服务时先记下来，但继续寻找是否有未关闭的服务可以处理。
        var globallyBlockedService: String? = null

        for ((name, service) in serviceMap) {
            try {
                if (checkStopListener()) break

                // 1. 只做指令匹配，不产生任何副作用。
                if (!service.isHandle(event, messageText)) continue

                // 2. 命中后先检查封禁。
                val blockStatus = getBlockStatus(uid, gid, name)
                if (blockStatus != BlockStatus.NONE) {
                    // 全局关闭：记录下来，继续看后面有没有未关闭的服务能处理。
                    if (blockStatus == BlockStatus.GLOBAL && globallyBlockedService == null) {
                        globallyBlockedService = name
                    }

                    log.debug("请求被权限拦截: 服务名={}, 用户={}, 群组={}", name, uid, gid)
                    continue
                }

                // 3. 未被拦截时才执行参数解析、权限校验、查询等副作用。
                val data = MessageService.DataValue<Any>()
                if (!service.beforeHandle(event, messageText, data)) continue

                service.handleMessage(event, data.value!!)
                globallyBlockedService = null
                break
            } catch (e: Throwable) {
                val blockStatus = getBlockStatus(uid, gid, name)
                if (blockStatus != BlockStatus.NONE) {
                    if (blockStatus == BlockStatus.GLOBAL && globallyBlockedService == null) {
                        globallyBlockedService = name
                    }

                    log.debug("错误信息或提示被权限拦截: 服务名={}, 用户={}, 群组={}", name, uid, gid)
                    break
                } else {
                    // 未封禁的服务真实处理时抛出的错误，按原流程交给 errorHandle，不再补发关闭提示。
                    globallyBlockedService = null
                    errorHandle(event, e)
                    break
                }
            }
        }

        if (globallyBlockedService != null) {
            event.replyAsync(GlobalServiceReply(globallyBlockedService))
        }
    }

    /**
     * 腾讯平台消息入口
     */
    fun onTencentMessage(event: MessageEvent, onMessage: (MessageChain?) -> Unit) {
        val textMessage = event.textMessage
        if (!filterMessage(textMessage)) return

        val trim = textMessage.trim()
//        val uid = event.sender.contactID
//        val gid = (event as? GroupMessageEvent)?.group?.contactID

        for ((name, service) in serviceMap4TX) {
            try {
                val data = service.accept(event, trim) ?: continue

//                if (isBlocked(uid, gid, name)) {
//                    log.debug("腾讯消息请求被权限拦截: 服务名={}, 用户={}", name, uid)
//                    onMessage(MessageChain("您或当前群聊已被限制使用 $name 服务。"))
//                    return
//                }

                val reply = service.reply(event, data) ?: MessageChain("服务 $name 无响应。")
                onMessage(reply)
                return
            } catch (e: Throwable) {
                val ex = e.findCauseOfType<TipsException>()
                val er = e.findCauseOfType<TipsRuntimeException>()

                if (ex != null) {
                    log.debug("腾讯消息类：出现错误：{}", e.message?.take(300))
                    onMessage(MessageChain(ex))
                } else if (er != null) {
                    log.debug("腾讯消息类：出现运行时错误：{}", e.message?.take(300))
                    onMessage(MessageChain(er))
                } else {
                    log.error("腾讯消息类：出现错误：", e)
                    onMessage(MessageChain("服务 $name 出现未识别的错误。"))
                }
            }
        }
        // 现在是没有任何处理的也会傻等10秒, 现在返回空
        onMessage(null)
        return
    }

    private fun checkStopListener(): Boolean {
        return ContextUtil.getContext("StopListener", Boolean::class.java) == true
    }

    private class GlobalServiceReply(service: String) {
        private val mixin: List<List<String>> = listOf(
            listOf("很抱歉，", "非常抱歉，", "注意，", "不好意思，"),
            listOf("$service 服务"),
            listOf("目前", "现在", "暂时"),
            listOf("被主动关闭。"),
            listOf("如果有问题，请和开发者反馈。", "可能在功能恢复后，会正常开放。"),
        )

        override fun toString(): String {
            return mixin.joinToString("") { mix ->
                if (mix.isNotEmpty()) mix.random() else ""
            }.ifEmpty { "这个功能目前无法使用。" }
        }
    }
}
