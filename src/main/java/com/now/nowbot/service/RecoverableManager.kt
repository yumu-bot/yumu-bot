package com.now.nowbot.service

import com.now.nowbot.dao.RecoverableDao
import com.now.nowbot.entity.Recoverable
import com.now.nowbot.model.enums.RecoverableStatus
import org.slf4j.LoggerFactory
import org.springframework.boot.context.event.ApplicationReadyEvent
import org.springframework.context.ApplicationContext
import org.springframework.context.event.ContextClosedEvent
import org.springframework.context.event.EventListener
import org.springframework.core.Ordered
import org.springframework.core.annotation.Order
import org.springframework.stereotype.Service

/**
 * 可恢复任务管理器。
 *
 * - 启动：读取所有未结束的 [Recoverable]，按 [Recoverable.name] 找到对应的
 *   [RecoverableService]，调用 [RecoverableService.resume]；
 * - 停机：对所有 [RecoverableService] 调用 [RecoverableService.pause]，
 *   把返回的实体保存为中断状态，供下次启动恢复。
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
    }

    fun fail(id: Long?) {
        val taskID = id ?: return
        recoverableDao.fail(taskID)
    }

    fun find(id: Long): Recoverable? {
        return recoverableDao.find(id)
    }

    /**
     * 启动完成后恢复未结束的任务。
     */
    @EventListener(ApplicationReadyEvent::class)
    fun restore() {
        val tasks = try {
            recoverableDao.findUnfinished()
        } catch (e: Exception) {
            log.error("读取未完成的可恢复任务失败", e)
            return
        }

        if (tasks.isEmpty()) return

        val services = try {
            serviceMap
        } catch (e: Throwable) {
            log.error("获取可恢复服务列表失败，跳过任务恢复", e)
            return
        }

        log.info("发现 {} 个未完成的可恢复任务，开始恢复...", tasks.size)

        tasks.forEach { task ->
            val taskID = task.id
            if (taskID == null) {
                log.warn("可恢复任务的 id 为空，跳过: name={}", task.name)
                return@forEach
            }

            val service = services[task.name]
            if (service == null) {
                log.error("没有找到可恢复服务: id={}, name={}，标记为失败", taskID, task.name)
                runCatching { recoverableDao.fail(taskID) }
                return@forEach
            }

            try {
                task.status = RecoverableStatus.RUNNING.name
                recoverableDao.updateStatus(taskID, RecoverableStatus.RUNNING)

                if (service.resume(task)) {
                    log.info("可恢复任务恢复成功: id={}, name={}", taskID, task.name)
                } else {
                    log.warn("可恢复服务拒绝恢复任务: id={}, name={}", taskID, task.name)
                    recoverableDao.fail(taskID)
                }
            } catch (e: Throwable) {
                log.error("可恢复任务恢复失败: id={}, name={}", taskID, task.name, e)
                runCatching { recoverableDao.fail(taskID) }
            }
        }
    }

    /**
     * 停机时暂停所有可恢复服务。
     *
     * 对每个服务调用 [RecoverableService.pause]：
     * - 返回实体：替换该服务上一次留下的未完成快照；
     * - 返回 null：说明任务已经正常结束，把旧快照标记为完成；
     * - 抛出异常：保留旧快照，避免因为一次暂停失败而丢掉任务。
     *
     * 放在最高优先级，保证在其它服务开始清理任务之前先落库。
     */
    @EventListener(ContextClosedEvent::class)
    @Order(Ordered.HIGHEST_PRECEDENCE)
    fun pauseAll() {
        try {
            serviceMap.forEach { (name, service) ->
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
