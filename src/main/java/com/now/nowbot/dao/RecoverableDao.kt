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
        task.status = status.name
        recoverableRepository.save(task)
        return true
    }

    @Transactional
    fun finish(id: Long): Boolean {
        return updateStatus(id, RecoverableStatus.FINISHED)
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

        tasks.forEach { it.status = RecoverableStatus.FINISHED.name }
        recoverableRepository.saveAll(tasks)
    }
}
