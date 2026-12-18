package com.now.nowbot.service

import com.now.nowbot.dao.RecoverableDao
import com.now.nowbot.entity.Recoverable
import com.now.nowbot.model.enums.RecoverableStatus
import org.slf4j.LoggerFactory
import org.springframework.context.ApplicationContext
import org.springframework.context.event.ContextClosedEvent
import org.springframework.context.event.EventListener
import org.springframework.core.Ordered
import org.springframework.core.annotation.Order
import org.springframework.stereotype.Service

/**
 * 可恢复任务管理器。
 *
 * 启动后的任务恢复由 [RecoverableRestoreService] 负责：它会等待机器人上线，
 * 拿到机器人所在的群聊，匹配到目标群之后才发送恢复提示并调用
 * [RecoverableService.resume]。
 *
 * 本管理器只负责：
 * - 任务结束/失败的状态更新；
 * - 停机时调用各服务的 [RecoverableService.pause]，把当前状态保存为快照。
 *
 * 服务的 Bean 名称就是任务名称，因此实现 [RecoverableService] 时务必使用
 * 稳定的 Bean 名称，例如 `@Service("MATCH_LISTENER")`。
 *
 * [ApplicationContext] 只用来延迟获取服务集合，避免服务反向注入本管理器时
 * 产生构造循环依赖。
 */
@Service
class RecoverableManager(
    private val recoverableDao: RecoverableDao,
    private val recoverableRestoreService: RecoverableRestoreService,
    private val applicationContext: ApplicationContext,
) {
    companion object {
        private val log = LoggerFactory.getLogger(RecoverableManager::class.java)
    }

    private val serviceMap: Map<String, RecoverableService> by lazy {
        applicationContext.getBeansOfType(RecoverableService::class.java)
    }

    fun finish(id: Long?) {
        val taskID = id ?: return
        recoverableDao.finish(taskID)
        recoverableRestoreService.forget(taskID)
    }

    fun fail(id: Long?) {
        val taskID = id ?: return
        recoverableDao.fail(taskID)
        recoverableRestoreService.forget(taskID)
    }

    /**
     * 同一个快照里只有部分任务结束时，刷新 param，只保留仍在运行的任务。
     *
     * @return false 表示记录已经不在可恢复状态，或记录不存在
     */
    fun updateSnapshot(id: Long?, snapshot: Recoverable): Boolean {
        val taskID = id ?: return false
        return recoverableDao.updateSnapshot(taskID, snapshot)
    }

    fun find(id: Long): Recoverable? {
        return recoverableDao.find(id)
    }

    /**
     * 停机时暂停所有可恢复服务。
     *
     * 对每个服务调用 [RecoverableService.pause]：
     * - 返回实体：替换该服务上一次留下的未完成快照；
     * - 返回 null：说明任务已经正常结束，把旧快照标记为完成；
     * - 抛出异常：保留旧快照，避免因为一次暂停失败而丢掉任务。
     *
     * 如果某个服务还有尚未恢复成功的任务（例如机器人一直没上线），
     * 则跳过该服务的快照替换，保留数据库里的原任务。
     *
     * 放在最高优先级，保证在其它服务开始清理任务之前先落库。
     */
    @EventListener(ContextClosedEvent::class)
    @Order(Ordered.HIGHEST_PRECEDENCE + 1)
    fun pauseAll() {
        recoverableRestoreService.shutdown()

        val pendingNames = try {
            recoverableDao.findUnfinished()
                .asSequence()
                .filter { it.id != null && !recoverableRestoreService.isRestored(it.id!!) }
                .map { it.name }
                .toSet()
        } catch (e: Exception) {
            log.error("停机：读取未完成任务失败，保留所有未完成快照", e)
            null
        }

        if (pendingNames == null) {
            return
        }

        try {
            serviceMap.forEach { (name, service) ->
                if (name in pendingNames) {
                    log.warn("停机：服务 {} 仍有未恢复的任务，保留旧快照", name)
                    return@forEach
                }

                try {
                    val snapshot = service.pause(service)

                    if (snapshot != null) {
                        snapshot.name = name
                        snapshot.status = RecoverableStatus.INTERRUPTED.name
                    }

                    recoverableDao.replaceUnfinished(name, snapshot)

                    if (snapshot != null) {
                        log.info("停机：已保存可恢复服务 {} 的任务快照", name)
                    }
                } catch (e: Throwable) {
                    log.error("暂停可恢复服务失败，保留上一次快照: {}", name, e)
                }
            }
        } catch (e: Throwable) {
            log.error("获取可恢复服务列表失败，跳过任务暂停", e)
        }

        // 兜底：如果某个服务的 pause 抛异常，它的旧快照仍然是 RUNNING，
        // 这里统一标记为 INTERRUPTED，保证下次启动能恢复。
        try {
            val count = recoverableDao.interruptAllRunning()
            if (count > 0) {
                log.info("停机：已将 {} 个未归属的可恢复任务标记为中断", count)
            }
        } catch (e: Exception) {
            log.error("停机：标记可恢复任务状态失败", e)
        }
    }
}
