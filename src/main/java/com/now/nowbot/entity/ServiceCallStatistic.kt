package com.now.nowbot.entity

import com.now.nowbot.model.enums.OsuMode
import com.now.nowbot.qq.event.MessageEvent
import com.now.nowbot.util.JacksonUtil
import io.hypersistence.utils.hibernate.type.json.JsonBinaryType
import jakarta.persistence.*
import org.hibernate.annotations.Type
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId

@Entity
@Table(
    name = "service_call_stat",
    indexes = [
        Index(name = "idx_call_user_time", columnList = "user_id, time DESC"),
        Index(name = "idx_call_group_time", columnList = "group_id, time DESC"),
        Index(name = "idx_call_group_name_time", columnList = "group_id, name, time DESC"),
    ]
)
class ServiceCallStatistic(
    @Id @GeneratedValue(strategy = GenerationType.SEQUENCE) var id: Long? = null,

    @Column(name = "name") var name: String = "",

    @Column(name = "user_id") var userID: Long = -1L,

    @Column(name = "group_id") var groupID: Long = -1L,

    @Column(name = "time") var createTime: LocalDateTime = LocalDateTime.now(),

    @Column(name = "duration") var duration: Long = -1L,

    @Type(JsonBinaryType::class)
    @Column(name = "param", columnDefinition = "JSONB", nullable = true) var param: String? = null,

    ) {

    companion object {

        /**
         * 写了个更方便的转换方法
         */
        fun build(
            event: MessageEvent,
            beatmapID: Long? = null,
            beatmapsetID: Long? = null,
            userID: Long? = null,
            mode: OsuMode? = null,
        ): ServiceCallStatistic {
            return builds(event,
                beatmapID?.let { listOf(it) },
                beatmapsetID?.let { listOf(it) },
                userID?.let { listOf(it) },
                mode?.let { listOf(it) }
            )
        }

        /**
         * 写了个更方便的转换法
         */
        fun builds(
            event: MessageEvent,
            beatmapIDs: Collection<Long>? = null,
            beatmapsetIDs: Collection<Long>? = null,
            userIDs: Collection<Long>? = null,
            modes: Collection<OsuMode>? = null,
            scoreIDs: Collection<Long>? = null,
        ): ServiceCallStatistic {
            val map = mapOf(
                "bids" to beatmapIDs,
                "sids" to beatmapsetIDs,
                "uids" to userIDs,
                "modes" to modes?.map { it.modeValue },
                "eids" to scoreIDs,
            ).filterNot { it.value.isNullOrEmpty() }

            return if (map.isEmpty()) {
                building(event, null)
            } else {
                building(event, map)
            }
        }

        /**
         * 最原始的记录方法。
         * 如果你需要自由记录数据，或是完全不用记录任何数据，请使用此方法。
         */
        fun building(
            event: MessageEvent,
            data: Any? = null,
            other: ServiceCallStatistic.() -> Unit = {}
        ): ServiceCallStatistic {
            val param = if (data != null) {
                JacksonUtil.toJson(data)
            } else {
                null
            }
            val result = ServiceCallStatistic(
                param = param,
                userID = event.sender.contactID,
                groupID = event.subject.contactID,
            )
            result.other()
            return result
        }

        private val ZONE: ZoneId = ZoneId.systemDefault()
    }

    fun setOther(name: String, time: Long, duration: Long) {
        createTime = Instant.ofEpochMilli(time)
            .atZone(ZONE)
            .toLocalDateTime()
        this.name = name
        this.duration = duration
    }

    fun setParam(data: Any?) {
        if (data != null) {
            param = JacksonUtil.toJson(data)
        }
    }
}

class ServiceHeritage(
    val bids: List<Long>? = null,
    val sids: List<Long>? = null,
    val uids: List<Long>? = null,
    val mids: List<Long>? = null,
    val rids: List<Long>? = null,
    val eids: List<Long>? = null,
    val modes: List<Int>? = null,
)

/**
 * 单张谱面查询记录的轻量投影，供 ScoreVS 读取上一次 view 使用。
 */
interface ScoreVSProjection {
    val bid: Long
    val uid: Long
    val mode: Int
}

/**
 * 服务调用统计的聚合投影。
 *
 * 统计在数据库里完成（count / avg / percentile），Java 侧每个服务只保留一行，
 * 避免把整段时间的明细（尤其是 param JSONB）全部读进堆里。
 */
interface ServiceCallStatProjection {
    val name: String
    val total: Long
    val average: Double
    val p90: Long
    val p50: Long
    val p10: Long
    val users: Long
}
