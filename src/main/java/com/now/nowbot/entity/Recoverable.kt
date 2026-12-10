package com.now.nowbot.entity

import com.now.nowbot.model.enums.RecoverableStatus
import io.hypersistence.utils.hibernate.type.json.JsonBinaryType
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.GeneratedValue
import jakarta.persistence.GenerationType
import jakarta.persistence.Id
import jakarta.persistence.Index
import jakarta.persistence.Table
import jakarta.persistence.Transient
import org.hibernate.annotations.Type
import java.time.LocalDateTime

/**
 * 可恢复任务快照。
 *
 * 服务停机时通过 [com.now.nowbot.service.RecoverableService.pause] 生成一条记录，
 * 状态标记为 [RecoverableStatus.INTERRUPTED]；下次启动时再按 [name] 交给对应的
 * [com.now.nowbot.service.RecoverableService] 恢复。
 *
 * 这里只在停机时记录任务快照，不记录运行期间的消息历史。
 *
 * 参数建议使用 [com.now.nowbot.model.recoverable.RecoverableParam] 包装，
 * 这样除了任务自己的数据，还会保留机器人、群聊和触发消息。
 */
@Entity
@Table(
    name = "recoverable",
    indexes = [Index(name = "idx_recoverable_status", columnList = "status")],
)
class Recoverable(
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "id", nullable = false)
    var id: Long? = null,

    /** 任务触发的时间 */
    @Column(name = "time", nullable = false, updatable = false)
    var time: LocalDateTime = LocalDateTime.now(),

    /**
     * 过期时间，单位秒，从 [time] 开始计算。
     *
     * 为空时使用 [DEFAULT_EXPIRE_SECONDS]。
     */
    @Column(name = "expire", nullable = true)
    var expire: Long? = null,

    /** 任务名称，启动时按它查找对应的处理器 */
    @Column(name = "name", nullable = false, length = 64)
    var name: String = "",

    /** 任务状态，见 [RecoverableStatus] */
    @Column(name = "status", nullable = false, length = 16)
    var status: String = RecoverableStatus.RUNNING.name,

    /** 任务参数，JSON 文本 */
    @Type(JsonBinaryType::class)
    @Column(name = "param", columnDefinition = "JSONB", nullable = true)
    var param: String? = null,
) {
    @get:Transient
    val expired: Boolean
        get() = LocalDateTime.now().isAfter(time.plusSeconds(expire ?: DEFAULT_EXPIRE_SECONDS))

    companion object {
        /** 默认 7 天 */
        const val DEFAULT_EXPIRE_SECONDS: Long = 7L * 24 * 60 * 60
    }
}
