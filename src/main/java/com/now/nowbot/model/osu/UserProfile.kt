package com.now.nowbot.model.osu

import com.now.nowbot.entity.IDUser
import java.time.LocalDateTime

/**
 * [com.now.nowbot.model.filter.MicroUserClassifier] 筛选所需的最小玩家信息。
 *
 * [MicroUser] 和 [RecordUser] 都满足这个接口，分类器无需区分玩家信息来源。
 */
interface UserProfile : IDUser {
    val isActive: Boolean
    val isBot: Boolean
    val isOnline: Boolean
    val isDeleted: Boolean
    val isSupporter: Boolean
    val lastVisitTime: LocalDateTime?
    val pmFriendsOnly: Boolean?
    val country: OsuUser.Country?
    val isMutual: Boolean
    val team: OsuUser.Team?
    val supportLevel: Byte?
    val statistics: Statistics?
}
