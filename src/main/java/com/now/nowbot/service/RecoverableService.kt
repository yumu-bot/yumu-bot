package com.now.nowbot.service

import com.now.nowbot.entity.Recoverable

/**
 * 可恢复服务。
 *
 * 需要跨重启继续运行的服务实现该接口。实现类必须指定稳定的 Bean 名称，
 * 例如 `@Service("MATCH_LISTENER")`；该名称会写入 [Recoverable.name]，
 * 启动时 [RecoverableManager] 按名称把任务路由回来。
 *
 * 方法形状参考 [com.now.nowbot.qq.tencent.TencentMessageService]：
 * - [pause] 类似 accept，返回 null 表示当前没有需要保存的任务；
 * - [resume] 类似 reply，返回 true 表示当前服务已经接管。
 *
 * [pause] 只会在应用停机时调用一次，不会在每条消息到达时调用。只有仍然持有
 * 进行中任务的服务才需要返回 [Recoverable]；没有任务时返回 null，管理器不会
 * 为它写入任何记录。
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
     *
     * @return true 表示当前服务已经接管并开始恢复
     */
    fun resume(recoverable: Recoverable): Boolean
}
