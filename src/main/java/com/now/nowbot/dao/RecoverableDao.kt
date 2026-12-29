package com.now.nowbot.dao

import com.now.nowbot.entity.Recoverable
import com.now.nowbot.mapper.RecoverableRepository
import com.now.nowbot.model.enums.RecoverableStatus
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Transactional
import kotlin.jvm.optionals.getOrNull

/**
 * 可恢复任务表的读写入口。
 *
 * 只负责持久化，不关心任务如何暂停和恢复，避免和
 * [com.now.nowbot.service.RecoverableManager] 形成循环依赖。
 */
@Component
class RecoverableDao(
    private val recoverableRepository: RecoverableRepository,
) {
    fun findUnfinished(): List<Recoverable> {
        return recoverableRepository.findAllByStatusIn(RecoverableStatus.RESUMABLE)
    }

    fun find(id: Long): Recoverable? {
        return recoverableRepository.findById(id).getOrNull()
    }

    @Transactional
    fun updateStatus(id: Long, status: RecoverableStatus): Boolean {
        val task = recoverableRepository.findById(id).getOrNull() ?: return false
        if (status == RecoverableStatus.RUNNING && task.status !in RecoverableStatus.RESUMABLE) {
            // 已经结束的任务不能再被恢复流程改回 RUNNING，否则会“死灰复燃”。
            return false
        }
        task.status = status.name
        // 终态不再保存任务快照，避免已经结束的任务留下用户/群聊/游戏数据。
        if (status == RecoverableStatus.FINISHED || status == RecoverableStatus.FAILED) {
            task.param = null
        }
        recoverableRepository.save(task)
        return true
    }

    /**
     * 快照里还有别的任务在运行时，用剩余任务的新参数替换旧参数。
     *
     * 只允许刷新仍可恢复的记录，不能把已经完成/失败的任务重新变成可恢复状态。
     */
    @Transactional
    fun updateSnapshot(id: Long, snapshot: Recoverable): Boolean {
        val task = recoverableRepository.findById(id).getOrNull() ?: return false
        if (task.status !in RecoverableStatus.RESUMABLE) return false

        task.param = snapshot.param
        recoverableRepository.save(task)
        return true
    }

    @Transactional
    fun finish(id: Long): Boolean {
        return updateStatus(id, RecoverableStatus.FINISHED)
    }

    /**
     * 彻底从数据库删除一条可恢复记录。
     *
     * 用于一次性全局状态（例如机器人令牌）：恢复使用后或者过期后都不应该继续保留。
     *
     * @return false 表示记录已经不存在
     */
    @Transactional
    fun delete(id: Long): Boolean {
        if (!recoverableRepository.existsById(id)) return false
        recoverableRepository.deleteById(id)
        return true
    }

    @Transactional
    fun fail(id: Long): Boolean {
        return updateStatus(id, RecoverableStatus.FAILED)
    }

    /**
     * 用新的快照替换某个服务上一次留下的未完成记录。
     *
     * @param name 服务的 Bean 名称
     * @param snapshot 服务暂停时返回的实体；null 表示该服务当前没有任务
     */
    @Transactional
    fun replaceUnfinished(name: String, snapshot: Recoverable?): Recoverable? {
        val old = recoverableRepository.findAllByNameAndStatusIn(name, RecoverableStatus.RESUMABLE)

        if (snapshot == null) {
            finishAll(old)
            return null
        }

        snapshot.name = name
        snapshot.status = RecoverableStatus.INTERRUPTED.name

        val saved = recoverableRepository.save(snapshot)

        val others = old.filter { it.id != saved.id }
        finishAll(others)

        return saved
    }

    /**
     * 停机时把所有仍在运行的任务标记为中断。
     *
     * 进程被强制杀死时不会走到这里，那些任务会保持
     * [RecoverableStatus.RUNNING]，启动时同样会被恢复。
     */
    @Transactional
    fun interruptAllRunning(): Int {
        val tasks = recoverableRepository.findAllByStatus(RecoverableStatus.RUNNING.name)
        if (tasks.isEmpty()) return 0

        tasks.forEach { it.status = RecoverableStatus.INTERRUPTED.name }
        recoverableRepository.saveAll(tasks)
        return tasks.size
    }

    private fun finishAll(tasks: List<Recoverable>) {
        if (tasks.isEmpty()) return

        tasks.forEach {
            it.status = RecoverableStatus.FINISHED.name
            it.param = null
        }
        recoverableRepository.saveAll(tasks)
    }
}
