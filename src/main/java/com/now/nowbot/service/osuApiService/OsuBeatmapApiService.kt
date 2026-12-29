package com.now.nowbot.service.osuApiService

import com.now.nowbot.model.BindUser
import com.now.nowbot.model.calculate.CosuResponse
import com.now.nowbot.model.calculate.CosuScore
import com.now.nowbot.model.enums.IDType
import com.now.nowbot.model.enums.OsuMode
import com.now.nowbot.model.osu.*
import com.now.nowbot.model.osu.Covers.Companion.CoverType
import com.now.nowbot.util.command.FLAG_ID
import com.now.nowbot.util.command.FLAG_TYPE
import tools.jackson.databind.JsonNode
import java.io.IOException
import java.util.regex.Matcher

interface OsuBeatmapApiService {
    fun getVoice(beatmapsetID: Number): ByteArray?

    fun getCover(covers: Covers, type: CoverType): ByteArray?

    fun asyncDownloadCover(covers: List<Covers>, type: CoverType)

    /**
     * @param noSave 如果为真，则不会尝试保留这个缓存，避免 js 删掉了
     * @param allowOfficial 如果为假，则不会直接向 osu 官网请求，只尝试本地、镜像站等其它来源
     */
    fun getBeatmapFileString(beatmapID: Long, noSave: Boolean = false, allowOfficial: Boolean = true): String?

    fun getBeatmapFileFromDirectory(beatmapID: Long): String?

    fun getBeatmapFileByte(beatmapID: Long): ByteArray?

    fun getBeatmapFilePath(beatmapID: Long): String

    /**
     * 返回已经下好的谱面，没法下载的就不存在在这个list里了
     */
    fun downloadBeatmapFile(beatmapIDs: Collection<Long>): List<Long>

    fun deleteBeatmapFileFromDirectory(beatmapID: Long): Boolean

    fun hasBeatmapFileFromDirectory(beatmapID: Long): Boolean

    fun refreshBeatmapFileFromDirectory(beatmapID: Long): Boolean

    // 查一下文件是否跟 checksum 是否对得上
    @Throws(IOException::class) fun checkBeatmap(beatmap: Beatmap?): Boolean

    @Throws(IOException::class) fun checkBeatmap(beatmapID: Long, checkStr: String?): Boolean

    @Throws(IOException::class) fun checkBeatmap(beatmap: Beatmap, fileStr: String): Boolean

    fun getBeatmap(beatmapID: Long): Beatmap

    fun getBeatmaps(beatmapIDs: Iterable<Long>): List<Beatmap>

    /**
     * @param type favourite, graveyard, guest, loved, nominated, pending, ranked
     * 注意，是英式英文的 favourite，有个 u
     */
    fun getUserBeatmapset(userID: Long, type: String = "favourite", offset: Int = 0, limit: Int = 100): List<Beatmapset>

    fun getUserMostPlayedBeatmaps(userID: Long, offset: Int = 0, limit: Int = 100): List<Beatmap>

    fun getBeatmapset(beatmapsetID: Long): Beatmapset

    fun getBeatmapset(beatmapsetIDs: Iterable<Long>): List<Beatmapset>

    fun extendBeatmapInSetFromAPI(sets: Iterable<Beatmapset>): List<Beatmapset>

    fun extendBeatmapInScoreFromAPI(scores: Iterable<LazerScore>): List<LazerScore>

    fun getBeatmapFromDatabase(beatmapID: Long): Beatmap

    /**
     * 批量从数据库读取谱面。数据库里没有的谱面会退回 [getBeatmap] 走网络获取。
     *
     * 返回顺序和 [beatmapIDs] 的首次出现顺序一致，缺失的谱面会被跳过。
     */
    fun getBeatmapsFromDatabase(beatmapIDs: Collection<Long>): List<Beatmap>

    fun getBeatmapsetFromDatabase(beatmapsetID: Long): Beatmapset

    fun isNotOverRating(beatmapID: Long): Boolean

    @Throws(Exception::class) fun getBeatmapObjectGrouping26(beatmap: Beatmap): IntArray

    fun getFailTime(beatmapID: Long, index: Int): Int

    fun getAllFailTime(all: Collection<Pair<Long, Int>>): List<Int>

    fun getAllBeatmapHitLength(beatmapIDs: Collection<Long>): List<Pair<Long, Int>>

    fun getPlayPercentage(score: LazerScore): Double

    fun getAttributes(id: Long, mode: OsuMode? = OsuMode.DEFAULT, mods: List<LazerMod>? = null): BeatmapDifficultyAttributes

    fun lookupBeatmap(checksum: String?, filename: String?, id: Long?): JsonNode?

    /**
     * 单次获取搜索结果
     */
    fun searchBeatmapset(query: Map<String, Any?>, user: BindUser? = null): BeatmapsetSearch

    /**
     * 多次获取搜索结果
     */
    fun searchBeatmapsetParallel(
        query: Map<String, Any?>,
        tries: Int = 4,
        quantity: Int = 5,
        awaitMillis: Long = 200,
        user: BindUser? = null
    ): BeatmapsetSearch

    fun getBeatmapPassed(
        userID: Long,
        beatmapsetIDs: List<Long>,
        mode: OsuMode? = OsuMode.DEFAULT,
        excludeConverts: Boolean? = true,
        isLegacy: Boolean? = false,
        noDiffReductionMods: Boolean? = false,
    ): List<Beatmap>

    // 给同一张图的成绩添加完整的谱面
    fun applyBeatmapExtendForSameScore(scores: Collection<LazerScore>, beatmap: Beatmap)

    // 给成绩添加完整的谱面，但是走网络获取
    fun applyBeatmapExtendFromAPI(score: LazerScore)

    // 给成绩添加完整的谱面，但是走网络获取
    fun applyBeatmapExtendFromAPI(scores: Collection<LazerScore>)

    // 给成绩添加完整的谱面，但是你已经有谱面了
    fun applyBeatmapExtend(score: LazerScore, extended: Beatmap)

    // 给成绩添加完整的谱面，但是走本地高速获取
    fun applyBeatmapExtend(score: LazerScore)

    // 给成绩添加完整的谱面，但是走本地高速获取
    fun applyBeatmapExtend(scores: Collection<LazerScore>)

    fun applyBeatmapExtend(scoreMap: Map<*, LazerScore>) {
        applyBeatmapExtend(scoreMap.values)
    }

    fun applyBeatmapsetExtend(sets: Iterable<Beatmapset>)

    // 获取Q区谱面大致的上架时间
    fun getBeatmapsetRankedTime(beatmap: Beatmap): String

    // 获取谱面大致的上架时间
    fun getBeatmapsetRankedTimeMap(): Map<Long, String>

    fun applyBeatmapsetRankedTime(beatmapsets: Collection<Beatmapset>)

    fun updateBeatmapTagLibraryDatabase()

    fun extendBeatmapTag(beatmap: Beatmap)

    fun updateExtendedBeatmapFailTimes(): Pair<Int, Int>

    // 给 lazerscorelite 用的
    fun applyVersion(scores: Collection<LazerScore>)

    fun getAttributesFromLocal(beatmapID: Long, mode: OsuMode, score: CosuScore? = null, isRetry: Boolean = false): CosuResponse?

    fun applyExtend(beatmaps: Collection<Beatmap>)

    fun applyExtendFromAPI(beatmaps: Collection<Beatmap>)

    fun getBeatmapsetIDFromBeatmapIDByExtend(beatmapID: Long): Long?

    fun getBeatmapFromAnyID(inputType: IDType, inputID: Long?, groupIDFn: () -> Long? = { null }): Beatmap

    fun getBeatmapFromAnyID(matcher: Matcher, groupIDFn: () -> Long? = { null }): Beatmap {
        val (inputType, inputID) = IDType.parse(matcher.group(FLAG_TYPE), matcher.group(FLAG_ID))

        return getBeatmapFromAnyID(inputType, inputID, groupIDFn)
    }

    fun getBeatmapsetAndTopBeatmapFromAnyID(inputType: IDType, inputID: Long?, groupIDFn: () -> Long? = { null }): Pair<Beatmapset, Beatmap>

    fun getBeatmapsetAndTopBeatmapFromAnyID(matcher: Matcher, groupIDFn: () -> Long? = { null }): Pair<Beatmapset, Beatmap> {
        val (inputType, inputID) = IDType.parse(matcher.group(FLAG_TYPE), matcher.group(FLAG_ID))

        return getBeatmapsetAndTopBeatmapFromAnyID(inputType, inputID, groupIDFn)
    }

    fun applyAlias(score: LazerScore) {
        applyAlias(listOf(score))
    }

    fun applyAlias(scores: Collection<LazerScore>)

    fun applyAlias(scoresMap: Map<*, LazerScore>) {
        applyAlias(scoresMap.values)
    }

    /**
     * 给谱面集挂别名。用于只渲染谱面集卡、没有成绩可挂载的面板。
     */
    fun applyAlias(beatmapset: Beatmapset)

    /**
     * 批量给谱面集挂别名，一次查库。
     */
    fun applyAlias(beatmapsets: List<Beatmapset>)

    /**
     * 给谱面挂别名，实际挂到它所属的谱面集上。用于只渲染谱面卡（没有成绩）的面板。
     */
    fun applyAlias(beatmap: Beatmap) {
        beatmap.beatmapset?.let { applyAlias(it) }
    }

    /**
     * 批量给谱面挂别名。不能和 [applyAlias] 的 List 重载同名，否则擦除后签名冲突。
     */
    fun applyAliasForBeatmaps(beatmaps: Collection<Beatmap>) {
        applyAlias(beatmaps.mapNotNull { it.beatmapset })
    }
}
