package com.now.nowbot.dao

import com.now.nowbot.entity.ServiceCallStatProjection
import com.now.nowbot.entity.ServiceCallStatistic
import com.now.nowbot.entity.ServiceHeritage
import com.now.nowbot.entity.ScoreVSProjection
import com.now.nowbot.mapper.ServiceCallStatisticRepository
import com.now.nowbot.qq.event.MessageEvent
import com.now.nowbot.util.JacksonUtil
import org.springframework.stereotype.Component
import java.time.LocalDateTime

@Component class ServiceCallStatisticsDao(
    private val serviceCallStatisticRepository: ServiceCallStatisticRepository
) {
    fun saveService(
        data: ServiceCallStatistic
    ) = serviceCallStatisticRepository.save(data)

    fun getBetween(
        from: LocalDateTime,
        to: LocalDateTime = LocalDateTime.now()
    ): List<ServiceCallStatistic> {
        return serviceCallStatisticRepository.getBetween(from, to)
    }

    fun getBetweenInGroup(
        groupID: Long,
        from: LocalDateTime,
        to: LocalDateTime = LocalDateTime.now()
    ): List<ServiceCallStatistic> {
        return serviceCallStatisticRepository.getBetweenInGroup(groupID, from, to)
    }

    fun getAggregatedBetween(
        from: LocalDateTime,
        to: LocalDateTime = LocalDateTime.now()
    ): List<ServiceCallStatProjection> {
        return serviceCallStatisticRepository.getAggregatedBetween(from, to)
    }

    fun countDistinctUsersBetween(
        from: LocalDateTime,
        to: LocalDateTime = LocalDateTime.now()
    ): Long {
        return serviceCallStatisticRepository.countDistinctUsersBetween(from, to)
    }

    fun getLastBeatmapsetID(
        groupID: Long,
        name: String?,
        from: LocalDateTime,
        to: LocalDateTime = LocalDateTime.now()
    ): Long? {
        return if (name.isNullOrEmpty()) {
            serviceCallStatisticRepository.getLastAvailableBeatmapsetIDByGroup(groupID, from, to)
        } else {
            serviceCallStatisticRepository.getLastAvailableBeatmapsetIDByGroupAndName(groupID, name, from, to)
        }
    }

    fun getLast10BeatmapsetIDs(
        groupID: Long,
        name: String,
        from: LocalDateTime,
        to: LocalDateTime = LocalDateTime.now()
    ): List<Long> {
        return serviceCallStatisticRepository.getLast10BeatmapsetIDs(groupID, name, from, to)
    }

    /*

    fun getLastBeatmapsetID(
        groupID: Long,
        name: String?,
        from: LocalDateTime,
        to: LocalDateTime = LocalDateTime.now()
    ): Long? {
        val calls = getBetweenInGroup(groupID, from, to)
        
        return calls
            .filter { name?.equals(it.name, ignoreCase = true) ?: true }
            .mapNotNull { getHeritage(it.param) }
            .lastOrNull { !it.sids.isNullOrEmpty() }
            ?.sids
            ?.firstOrNull()
    }

     */

    fun getLastMatchID(
        groupID: Long,
        from: LocalDateTime,
        to: LocalDateTime = LocalDateTime.now()
    ): Long? {
        return serviceCallStatisticRepository.getLastAvailableMatchIDByGroup(groupID, from, to)
    }

    fun getLastRoomID(
        groupID: Long,
        from: LocalDateTime,
        to: LocalDateTime = LocalDateTime.now()
    ): Long? {
        return serviceCallStatisticRepository.getLastAvailableRoomIDByGroup(groupID, from, to)
    }

    fun getLastBeatmapID(
        event: MessageEvent,
        name: String? = null,
        from: LocalDateTime = LocalDateTime.now().minusHours(24L),
        to: LocalDateTime = LocalDateTime.now()
    ): Long? {
        return getLastBeatmapID(event.subject.contactID, name, from, to)
    }

    fun getLastBeatmapID(
        groupID: Long,
        name: String? = null,
        from: LocalDateTime = LocalDateTime.now().minusHours(24L),
        to: LocalDateTime = LocalDateTime.now()
    ): Long? {
        return if (name.isNullOrEmpty()) {
            serviceCallStatisticRepository.getLastAvailableBeatmapIDByGroup(groupID, from, to)
        } else {
            serviceCallStatisticRepository.getLastAvailableBeatmapIDByGroupAndName(groupID, name, from, to)
        }
    }

    /**
     * 获取上一次可用于 view 的谱面查询记录。
     *
     * 记录必须只有一个 bid，并且同时带有 uid 和 mode 参数。
     */
    fun getLastProjection(
        event: MessageEvent,
        name: String? = null,
        from: LocalDateTime = LocalDateTime.now().minusHours(24L),
        to: LocalDateTime = LocalDateTime.now()
    ): ScoreVSProjection? {
        return getLastProjection(event.subject.contactID, name, from, to)
    }

    fun getLastProjection(
        groupID: Long,
        name: String? = null,
        from: LocalDateTime = LocalDateTime.now().minusHours(24L),
        to: LocalDateTime = LocalDateTime.now()
    ): ScoreVSProjection? {
        return if (name.isNullOrEmpty()) {
            serviceCallStatisticRepository.getLastScoreProjectionByGroup(groupID, from, to)
        } else {
            serviceCallStatisticRepository.getLastScoreProjectionByGroupAndName(groupID, name, from, to)
        }
    }

    /**
     * 获取上一次只记录了单个成绩 ID 的查询记录中的成绩 ID。
     */
    fun getLastScoreID(
        event: MessageEvent,
        name: String? = null,
        from: LocalDateTime = LocalDateTime.now().minusHours(24L),
        to: LocalDateTime = LocalDateTime.now()
    ): Long? {
        return getLastScoreID(event.subject.contactID, name, from, to)
    }

    fun getLastScoreID(
        groupID: Long,
        name: String? = null,
        from: LocalDateTime = LocalDateTime.now().minusHours(24L),
        to: LocalDateTime = LocalDateTime.now()
    ): Long? {
        return if (name.isNullOrEmpty()) {
            serviceCallStatisticRepository.getLastScoreIDByGroup(groupID, from, to)
        } else {
            serviceCallStatisticRepository.getLastScoreIDByGroupAndName(groupID, name, from, to)
        }
    }

    fun getLastMaiSongID(
        groupID: Long,
        name: String?,
        from: LocalDateTime,
        to: LocalDateTime = LocalDateTime.now()
    ): Long? {
        return if (name.isNullOrEmpty()) {
            serviceCallStatisticRepository.getLastAvailableMaiSongIDByGroup(groupID, from, to)
        } else {
            serviceCallStatisticRepository.getLastAvailableMaiSongIDByGroupAndName(groupID, name, from, to)
        }
    }


    /*

    fun getLastBeatmapID(
        groupID: Long,
        name: String?,
        from: LocalDateTime,
        to: LocalDateTime = LocalDateTime.now()
    ): Long? {
        val calls = getBetweenInGroup(groupID, from, to)

        return calls
            .filter { name?.equals(it.name, ignoreCase = true) ?: true }
            .mapNotNull { getHeritage(it.param) }
            .lastOrNull { !it.bids.isNullOrEmpty() }
            ?.bids
            ?.firstOrNull()
    }

     */

    fun getHeritage(param: String?): ServiceHeritage? {
        if (param == null) return null

        val node = JacksonUtil.toNode(param)

        val bids = node.get("bids")?.mapNotNull { it.asLong() }
        val sids = node.get("sids")?.mapNotNull { it.asLong() }
        val uids = node.get("uids")?.mapNotNull { it.asLong() }
        val mids = node.get("mids")?.mapNotNull { it.asLong() }
        val rids = node.get("rids")?.mapNotNull { it.asLong() }
        val modes = node.get("modes")?.mapNotNull { it.asInt() }
        val eids = node.get("eids")?.mapNotNull { it.asLong() }

        return ServiceHeritage(
            bids,
            sids,
            uids,
            mids,
            rids,
            eids,
            modes,
        )
    }
}
