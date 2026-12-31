package com.now.nowbot.mapper

import com.now.nowbot.entity.bind.QQBindLite
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.JpaSpecificationExecutor
import org.springframework.data.jpa.repository.Modifying
import org.springframework.data.jpa.repository.Query
import org.springframework.transaction.annotation.Transactional

interface BindQQMapper : JpaRepository<QQBindLite, Long>, JpaSpecificationExecutor<QQBindLite> {
    @Query("select qb from QQBindLite qb where qb.osuUser.id = :id")
    fun findByID(id: Long): QQBindLite?

    @Query("select qb from QQBindLite qb where qb.osuUser.userID in (:userIDs)")
    fun findAllByUserID(userIDs: Iterable<Long>): List<QQBindLite>

    // 一个 osu 账号原则上只绑定一个 QQ；历史数据可能因旧版本未清理而产生重复行，
    // 这里限制返回一条，避免单条查询直接抛 NonUniqueResultException。
    @Query("select qb from QQBindLite qb where qb.osuUser.userID = :userID order by qb.qq asc limit 1")
    fun findByUserID(userID: Long): QQBindLite?

    @Query("select count(o) from OsuBindUserLite o where o.userID = :userID")
    fun countByUserID(userID: Long): Int

    @Modifying @Transactional @Query("delete from QQBindLite qb where qb.osuUser.userID = :userID and qb.qq != :qq")
    fun deleteOutdatedBind(userID: Long, qq: Long): Int

    @Modifying(clearAutomatically = true)
    @Transactional @Query("delete from QQBindLite qb where qb.osuUser.userID = :userID")
    fun unBind(userID: Long): Int

    @Query("select qb.qq as qid, qb.osuUser.userID as uid, qb.osuUser.username as name from QQBindLite qb where qb.qq in (:qq)")
    fun findAllUserByQQ(qq: Iterable<Long>): List<QQBindLite.QQUser>
}
