package com.now.nowbot.model.osu

import com.now.nowbot.entity.IDUser
import java.time.LocalDate

/**
 * 从数据库记录重建出来的玩家信息，并附带 QQ 绑定关系。
 *
 * 只包含数据库真实能提供的字段，不为了兼容 MicroUser 而保留头像、在线状态等资料。
 */
data class RecordUser(
    var qq: Long = -1L,

    override var userID: Long = 0L,
    override var username: String = "",

    var beatmapPlaycount: Int = 0,
    var achievementsCount: Int = 0,

    override var statistics: Statistics? = null,

    // 各张表中重建出这份记录时使用的数据时间
    var infoCreatedAt: LocalDate? = null,
    var infoUpdatedAt: LocalDate? = null,
    var statisticsCreatedAt: LocalDate? = null,
    var statisticsUpdatedAt: LocalDate? = null,
    var rankDate: LocalDate? = null,
    var rankPercentDate: LocalDate? = null,
) : IDUser, UserProfile, Comparable<RecordUser> {

    override fun compareTo(other: RecordUser): Int = userID.compareTo(other.userID)

    override fun toString(): String {
        return "RecordUser(qq=$qq, userID=$userID, username='$username', statistics=$statistics)"
    }
}
