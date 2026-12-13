package com.now.nowbot.service


import com.fasterxml.jackson.annotation.JsonIgnore
import tools.jackson.databind.PropertyNamingStrategies
import tools.jackson.databind.annotation.JsonNaming
import com.fasterxml.jackson.annotation.JsonIgnoreProperties
import com.fasterxml.jackson.annotation.JsonProperty
import com.now.nowbot.config.PerformancePlusConfig
import com.now.nowbot.model.osu.LazerMod
import com.now.nowbot.model.osu.LazerScore
import com.now.nowbot.model.calculate.PPPlus
import com.now.nowbot.service.osuApiService.OsuBeatmapApiService
import com.now.nowbot.throwable.botRuntimeException.IllegalStateException
import com.now.nowbot.throwable.botRuntimeException.NetworkException
import com.now.nowbot.util.DataUtil.findCauseOfType
import com.now.nowbot.util.FastPower095
import org.slf4j.Logger
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.core.ParameterizedTypeReference
import org.springframework.stereotype.Component
import org.springframework.web.client.HttpClientErrorException
import org.springframework.web.client.RestClient
import org.springframework.web.client.RestClientResponseException
import org.springframework.web.util.UriComponentsBuilder
import java.net.SocketException
import java.net.URI

@Component
class PerformancePlusAPIService(
    private val beatmapApiService: OsuBeatmapApiService,
    private val config: PerformancePlusConfig,
    @param:Qualifier("restClient") private val restClient: RestClient
) {

    /**
     * difficalcy-performanceplus 的两套路由。v1.0.0 起加上了 `/api/calculators/osu` 前缀。
     */
    private enum class Route(val batchPath: String, val singlePath: String) {
        V1("/api/calculators/osu/batch/calculation", "/api/calculators/osu/calculation"),
        V0("/api/batch/calculation", "/api/calculation"),
    }

    /**
     * 已经确定的路由。为 null 表示还没探测过（[config] 也没强制指定）。
     */
    @Volatile
    private var route: Route? = parseRoute(config.version)

    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy::class)
    @JsonIgnoreProperties(ignoreUnknown = true)
    private data class PlusRetrieveData(
        @JsonIgnore
        val beatmapID: Long = 0,

        @JsonIgnore
        val mods: List<LazerMod>? = null,

        val perfects: Int? = null,
        val greats: Int? = null,
        val goods: Int? = null,
        val oks: Int? = null,
        val mehs: Int? = null,
        val misses: Int? = null,

        val combo: Int? = null,
    ) {
        @get:JsonProperty("beatmapId")
        val beatmapIDStr: String
            get() = beatmapID.toString()

        @get:JsonProperty("mods")
        val cleanMods: List<LazerModLite>?
            get() = mods?.map { LazerModLite(it) }
    }

    @JsonNaming(PropertyNamingStrategies.SnakeCaseStrategy::class)
    @JsonIgnoreProperties(ignoreUnknown = true)
    data class LazerModLite(
        @JsonIgnore
        val mod: LazerMod
    ) {
        @get:JsonProperty("acronym")
        val acronym: String = mod.acronym

        @get:JsonProperty("settings")
        val settings: Any? = mod.settings
    }

    fun getMapPerformancePlus(beatmapID: Long, mods: List<LazerMod>?, retryCount: Int = 3): PPPlus? {
        // 单图可以直接用 GET 单图接口：不需要本地谱面文件，也少一个来回。
        // 但 GET 只支持用逗号分隔的 mod 简写，带 settings（DT 倍速、DA 等）的 mod 会丢信息，必须走批量接口。
        if (canQueryMods(mods)) {
            runCatching { return getMapPerformancePlusSingle(beatmapID, mods) }.onFailure { e ->
                log.debug("表现分加：单图接口失败，回退批量接口：{}", e.message)
            }
        }

        val has = refreshFile(listOf(beatmapID)).toSet()

        if (has.isEmpty()) return null

        val requests = listOf(
            PlusRetrieveData(beatmapID, mods),
        )

        runCatching { return post(requests).firstOrNull() }.onFailure {
            log.warn("表现分加：批量计算失败，启动排雷程序...")

            beatmapApiService.deleteBeatmapFileFromDirectory(beatmapID)

            val has = beatmapApiService.downloadBeatmapFile(listOf(beatmapID)).toSet()

            if (has.isEmpty()) {
                log.warn("表现分加：有无法下载的文件：${beatmapID}。")
                return null
            }

            return getMapPerformancePlus(beatmapID, mods, retryCount - 1)
        }

        throw NetworkException.ComponentException.RequestTimeout()
    }

    private fun canQueryMods(mods: List<LazerMod>?): Boolean =
        mods.isNullOrEmpty() || mods.all { it.settings == null }

    /**
     * `GET /api/calculators/osu/calculation?beatmapId=...&mods=HD,DT`
     *
     * 注意：查询参数里的 mods 只能是 acronym 列表，服务端会按无 settings 的 mod 计算，
     * 返回的是满连击、满 acc 的 difficulty / performance。
     */
    private fun getMapPerformancePlusSingle(beatmapID: Long, mods: List<LazerMod>?): PPPlus {
        val query = mutableMapOf("beatmapId" to beatmapID.toString())
        val acronyms = mods.orEmpty().joinToString(",") { it.acronym }
        if (acronyms.isNotBlank()) query["mods"] = acronyms

        return callWithRoute { route ->
            restClient.get()
                .uri(uri(route.singlePath, query))
                .retrieve()
                .body(PPPlus::class.java)!!
        }
    }

    fun getMapPerformancePlus(beatmapIDs: Collection<Long>, mods: List<List<LazerMod>>): List<PPPlus> {
        val has = refreshFile(beatmapIDs).toSet()

        val mos: List<List<LazerMod>> = beatmapIDs.mapIndexed { index, id ->
            if (has.contains(id)) {
                mods.getOrNull(index)
            } else {
                null
            }
        }.mapNotNull { it }

        val requests = has.zip(mos)
            .map { (a, b) -> PlusRetrieveData(a, b)}

        return post(requests)
    }

    // 第一个是当前acc，第二个是满，如果算不出来，就是空的
    fun getScorePerformancePlus(score: LazerScore, retryCount: Int = 3): List<PPPlus> {
        val has = refreshFile(listOf(score.beatmapID)).toSet()

        if (has.isEmpty()) return emptyList()

        val retrieve = PlusRetrieveData(
            beatmapID = score.beatmapID,
            mods = score.mods,
            perfects = score.statistics.perfect,
            greats = score.statistics.great,
            goods = score.statistics.good,
            oks = score.statistics.ok,
            mehs = score.statistics.meh,
            misses = score.statistics.miss,
            combo = score.maxCombo
        )

        val retrieveMax = PlusRetrieveData(
            beatmapID = score.beatmapID,
            mods = score.mods,
        )

        runCatching {
            return post(listOf(retrieve, retrieveMax))
        }.onFailure { e ->
            if (e.findCauseOfType<SocketException>() != null) {
                log.info("表现分加：服务未启动，排雷取消。")
                throw IllegalStateException.NotInProgress("PP+")
            }

            log.warn("表现分加：批量计算失败，启动排雷程序...")

            beatmapApiService.deleteBeatmapFileFromDirectory(score.beatmapID)

            val has = beatmapApiService.downloadBeatmapFile(listOf(score.beatmapID)).toSet()

            if (has.isEmpty()) {
                log.warn("表现分加：有无法下载的文件：${score.beatmapID}，已经跳过")
            }

            return getScorePerformancePlus(score, retryCount - 1)
        }

        throw NetworkException.ComponentException.RequestTimeout()
    }

    fun getScoresPerformancePlus(scores: List<LazerScore>, retryCount: Int = 3, potentialBadBIDs: Collection<Long> = emptyList()): List<PPPlus> {
        runCatching {
            // 尝试正常的批量请求
            return getScoresPerformancePlusRaw(scores)
        }.onFailure { e ->
            if (e.findCauseOfType<SocketException>() != null) {
                log.info("表现分加：服务未启动，二分排雷取消。")
                throw IllegalStateException.NotInProgress("PP+")
            }

            if (retryCount <= 0) {
                log.info("表现分加：重试失败。")
                throw e
            }

            log.warn("表现分加：批量计算失败，启动二分排雷程序...")

            // 进入排雷模式，寻找坏 ID
            val badBIDs = findBadBeatmapIDs(scores).toSet()

            if (badBIDs.isNotEmpty()) {
                if (potentialBadBIDs.isNotEmpty() && badBIDs.size >= potentialBadBIDs.size) {
                    log.warn("表现分加：发现损坏的文件 ID: ${badBIDs.joinToString(", ")}，但是没法修复。跳过中...")

                    return getScoresPerformancePlus(scores.filterNot { it.beatmapID in badBIDs }, retryCount - 1, emptyList())
                }

                log.warn("表现分加：发现损坏的文件 ID: ${badBIDs.joinToString(", ")}，正在清理并尝试修复...")

                badBIDs.forEach {
                    beatmapApiService.deleteBeatmapFileFromDirectory(it)
                }

                val has = beatmapApiService.downloadBeatmapFile(badBIDs).toSet()

                val disabled = badBIDs.subtract(has)

                if (disabled.isNotEmpty()) {
                    log.warn("表现分加：有无法下载的文件：${disabled.joinToString(", ")}，已经跳过")
                }

                // 3. 递归重试整个批量请求
                return getScoresPerformancePlus(scores.filterNot { it.beatmapID in has }, retryCount - 1, badBIDs)
            }
        }

        throw NetworkException.ComponentException.RequestTimeout()
    }

    private fun getScoresPerformancePlusRaw(scores: List<LazerScore>): List<PPPlus> {
        val has = refreshFile(scores.map { it.beatmapID }).toSet()

        val ss: List<LazerScore> = scores.mapIndexed { index, score ->
            if (has.contains(score.beatmapID)) {
                scores.getOrNull(index)
            } else {
                null
            }
        }.mapNotNull { it }

        val retrieves = ss.map { score ->
            PlusRetrieveData(
                beatmapID = score.beatmapID,
                mods = score.mods,
                perfects = score.statistics.perfect,
                greats = score.statistics.great,
                goods = score.statistics.good,
                oks = score.statistics.ok,
                mehs = score.statistics.meh,
                misses = score.statistics.miss,
                combo = score.maxCombo
            )
        }

        return post(retrieves)
    }

    fun getUserPerformancePlusStats(bests: List<LazerScore>): PPPlus.Stats {
        val results = getScoresPerformancePlus(bests)

        return collect(results.map { it.performance })
    }

    fun findBadBeatmapIDs(scores: List<LazerScore>): List<Long> {
        val results = mutableListOf<Long>()

        fun check(subList: List<LazerScore>) {
            if (subList.isEmpty()) return

            try {
                // 调用原始请求方法（确保它在 400/500 时抛出异常）
                getScoresPerformancePlusRaw(subList)
            } catch (_: Exception) {
                // 如果单条也报错，说明这个就是坏的
                if (subList.size == 1) {
                    results.add(subList[0].beatmapID)
                } else {
                    // 继续二分拆解
                    val mid = subList.size / 2
                    check(subList.subList(0, mid))
                    check(subList.subList(mid, subList.size))
                }
            }
        }

        check(scores)
        return results
    }

    private fun refreshFile(beatmapIDs: Collection<Long>): List<Long> {
        val all = beatmapIDs.toSet()

        val exists = all.filter { beatmapApiService.hasBeatmapFileFromDirectory(it) }.toSet()
        val notExists = beatmapApiService.downloadBeatmapFile(all.subtract(exists))

        val hasFile = exists + notExists

        return all.filter { hasFile.contains(it) }
    }


    private fun post(body: List<PlusRetrieveData>): List<PPPlus> {
        return callWithRoute { route ->
            restClient.post()
                .uri(uri(route.batchPath))
                .body(body)
                .retrieve()
                .body(object : ParameterizedTypeReference<List<PPPlus>>() {})!!
        }
    }

    /**
     * 按已确定的路由发请求；还没确定时先试新版路由，只有 404 才回退旧版并记住结果。
     *
     * 404 通常意味着服务版本和路由前缀对不上（或服务根本没部署在这个地址上），
     * 其它错误（400 谱面算不出来、5xx、连接失败）都原样抛出，避免把真实错误误判成版本问题。
     */
    private fun <T> callWithRoute(call: (Route) -> T): T {
        route?.let { return call(it) }

        return try {
            call(Route.V1).also {
                route = Route.V1
                log.info("表现分加：使用新版路由（/api/calculators/osu）")
            }
        } catch (e: Exception) {
            if (!isNotFound(e)) throw e

            val result = try {
                call(Route.V0)
            } catch (_: Exception) {
                throw e
            }

            route = Route.V0
            log.info("表现分加：新版路由不可用（404），已回退到旧版路由（/api）")
            result
        }
    }

    private fun isNotFound(e: Throwable): Boolean =
        e is HttpClientErrorException.NotFound ||
                (e is RestClientResponseException && e.statusCode.value() == 404)

    private fun uri(path: String, query: Map<String, String> = emptyMap()): URI {
        val builder = UriComponentsBuilder.fromUri(config.baseUri).path(path)
        query.forEach { (key, value) -> builder.queryParam(key, value) }
        return builder.encode().build().toUri()
    }

    companion object {

        private val log: Logger = LoggerFactory.getLogger(PerformancePlusAPIService::class.java)

        /**
         * 解析 `yumu.pp-plus.version`，可选 `auto` / `0` / `1` / `v0` / `v1`，返回 null 表示自动探测。
         */
        private fun parseRoute(version: String): Route? =
            when (version.trim().lowercase()) {
                "", "auto" -> null
                "1", "v1" -> Route.V1
                "0", "v0" -> Route.V0
                else -> throw IllegalArgumentException(
                    "无法识别的 yumu.pp-plus.version: '$version'，可选值: auto / 0 / 1 / v0 / v1"
                )
            }

        fun collect(stats: List<PPPlus.Stats?>): PPPlus.Stats {
            fun sortSum(selector: (PPPlus.Stats) -> Double): Double {
                return (stats)
                    .mapNotNull { plus -> plus?.let(selector) }
                    .sortedDescending()
                    .mapIndexed { index, value ->
                        value * FastPower095.pow(index)
                    }
                    .sum()
            }

            // 每一个维度都会触发一次独立的 map + sort
            return PPPlus.Stats(
                aim = sortSum { it.aim },
                jumpAim = sortSum { it.jumpAim },
                flowAim = sortSum { it.flowAim },
                precision = sortSum { it.precision },
                speed = sortSum { it.speed },
                stamina = sortSum { it.stamina },
                accuracy = sortSum { it.accuracy },
                total = sortSum { it.total }
            )
        }
    }
}