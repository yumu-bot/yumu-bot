package com.now.nowbot.mapper

import com.now.nowbot.entity.UserProfileItem
import com.now.nowbot.entity.UserProfileKey
import jakarta.transaction.Transactional
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Modifying
import org.springframework.data.jpa.repository.Query
import java.util.*

interface UserProfileItemRepository : JpaRepository<UserProfileItem, UserProfileKey> {
    // 公开列表不展示群内审核的申请.
    @Query("select p from UserProfileItem p where p.verify = false and p.review.reviewId is null")
    fun getAllUnaudited(): List<UserProfileItem>

    @Query("select new com.now.nowbot.entity.UserProfileKey(p.userId, p.type) from UserProfileItem p where p.review.reviewId = :id")
    fun findReviewKey(id: UUID): UserProfileKey?

    @Query("select p from UserProfileItem p where p.userId = :userId and p.review.reviewId is not null order by p.lastUpdate desc, p.type")
    fun findPendingReviews(userId: Long): List<UserProfileItem>

    @Query(
        value = "SELECT 1 FROM pg_advisory_xact_lock(hashtext('custom'), hashtext(cast(:userId as text)))",
        nativeQuery = true
    )
    fun lockProfile(userId: Long): Int

    @Query("select p from UserProfileItem p where p.userId = :userId and p.verify = true")
    fun getAllByUserId(userId: Long): List<UserProfileItem>

    @Query("select p from UserProfileItem p where p.verify = false")
    fun getAllUnverified(): List<UserProfileItem>

    fun deleteAllByUserId(userId: Long): Int

    @Modifying
    @Transactional
    @Query("delete from UserProfileItem where userId = :#{#key.userId} and type = :#{#key.type}")
    fun deleteByUserIdAndType(key: UserProfileKey)

    @Modifying
    @Transactional
    @Query("update UserProfileItem set verify = true, audit = '' where userId = :#{#key.userId} and type = :#{#key.type}")
    fun verified(key: UserProfileKey)


    @Modifying
    @Transactional
    @Query("update UserProfileItem set verify = false, audit = :audit where userId = :#{#key.userId} and type = :#{#key.type}")
    fun unverified(key: UserProfileKey, audit: String)
}
