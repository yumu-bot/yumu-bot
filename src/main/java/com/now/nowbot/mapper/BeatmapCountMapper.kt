package com.now.nowbot.mapper

import com.now.nowbot.entity.BeatmapCountLite
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.query.Param
import org.springframework.stereotype.Repository

@Repository
interface BeatmapCountMapper : JpaRepository<BeatmapCountLite, Long> {

    @Query("""
        select density, hash from beatmap_count 
        where id = :beatmapID
        limit 1
        """, nativeQuery = true)
    fun getDensityResultByBeatmapID(
        @Param("beatmapID") beatmapID: Long
    ): BeatmapCountLite.DensityResult?

    @Query("""
        select density from beatmap_count 
        where id = :beatmapID 
        limit 1
        """, nativeQuery = true)
    // 数据库里的 density 数组中可能存在 NULL 元素，不能直接映射到原始类型 int[]，
    // 否则 Spring 的集合转数组转换会因 null 无法赋给 int 而抛出 ConversionFailedException。
    fun getDensityByBeatmapID(@Param("beatmapID") beatmapID: Long): Array<Int?>?

    @Query("""
        SELECT b.beatmapID as beatmapID, b.delta as delta 
        FROM BeatmapCountLite b 
        WHERE b.beatmapID IN :beatmapIDs
    """)
    fun getTimeStampByBeatmapIDs(@Param("beatmapIDs") beatmapIDs: Collection<Long>): List<BeatmapCountLite.TimeResult>
}
