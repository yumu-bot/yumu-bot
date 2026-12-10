package com.now.nowbot.model.enums

/**
 * 可恢复任务的状态。
 *
 * 数据库里按字符串保存，方便直接查看和以后扩展。
 */
enum class RecoverableStatus {
    /** 正在执行 */
    RUNNING,

    /** 因为停机或进程异常退出而中断，下次启动时恢复 */
    INTERRUPTED,

    /** 正常结束 */
    FINISHED,

    /** 恢复或执行失败，不再自动恢复 */
    FAILED;

    companion object {
        /** 启动时需要恢复的状态 */
        val RESUMABLE: Set<String> = setOf(RUNNING.name, INTERRUPTED.name)
    }
}
