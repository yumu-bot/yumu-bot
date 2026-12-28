package com.now.nowbot.model.osu

import com.now.nowbot.entity.IDUser
import com.now.nowbot.model.osu.OsuUser.Team
import com.now.nowbot.model.osu.OsuUser.UserGroup
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeFormatterBuilder

/**
 * 从数据库记录重建出来的玩家信息，并附带 QQ 绑定关系。
 */
data class RecordUser(
    var qq: Long = -1L,

    override var userID: Long = 0L,
    override var username: String = "",

    var avatarUrl: String? = null,
    var coverUrl: String? = null,
    var defaultGroup: String? = null,

    override var isActive: Boolean = false,
    override var isBot: Boolean = false,
    override var isDeleted: Boolean = false,
    override var isOnline: Boolean = false,
    override var isSupporter: Boolean = false,

    var lastVisitString: String? = null,

    override var pmFriendsOnly: Boolean? = false,

    var profileColor: String? = null,
    var cover: Cover? = null,
    var countryCode: String = "",

    override var country: OsuUser.Country? = null,
    override var isMutual: Boolean = false,
    var groups: List<UserGroup> = listOf(),

    override var statistics: Statistics? = null,
    override var supportLevel: Byte? = null,
    override var team: Team? = null,

    // 各张表中重建出这份记录时使用的数据时间
    var infoCreatedAt: LocalDate? = null,
    var infoUpdatedAt: LocalDate? = null,
    var statisticsCreatedAt: LocalDate? = null,
    var statisticsUpdatedAt: LocalDate? = null,
    var rankDate: LocalDate? = null,
    var rankPercentDate: LocalDate? = null,
) : IDUser, UserProfile, Comparable<RecordUser> {

    override val lastVisitTime: LocalDateTime?
        get() {
            if (lastVisitString != null) return LocalDateTime.parse(lastVisitString!!, formatter)
            return null
        }

    override fun compareTo(other: RecordUser): Int = userID.compareTo(other.userID)

    override fun toString(): String {
        return "RecordUser(qq=$qq, userID=$userID, username='$username', statistics=$statistics)"
    }

    companion object {
        private val formatter: DateTimeFormatter = DateTimeFormatterBuilder()
            .appendPattern("yyyy-MM-dd")
            .appendLiteral("T")
            .appendPattern("HH:mm:ss")
            .appendZoneId()
            .toFormatter()
    }
}
