package com.now.nowbot.model.osu

import com.now.nowbot.entity.IDUser

/**
 * 数据库能够重建出的玩家信息，供 [com.now.nowbot.model.filter.MicroUserClassifier] 筛选。
 *
 * [MicroUser] 和 [RecordUser] 都满足这个接口，分类器无需区分玩家信息来源。
 * 只包含 [IDUser] 的基本信息以及统计信息；头像、在线状态等实时资料不在数据库里。
 */
interface UserProfile : IDUser {
    val statistics: Statistics?
}
