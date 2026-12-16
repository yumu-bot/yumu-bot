package com.now.nowbot.service.osuApiService

import com.now.nowbot.config.BeatmapMirrorConfig
import com.now.nowbot.config.BeatmapBackgroundConfig
import com.now.nowbot.util.exchangeToBody
import org.slf4j.Logger
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.stereotype.Service
import org.springframework.web.client.HttpClientErrorException
import org.springframework.web.client.RestClient

@Service("OsuBeatmapMirrorApiService")
class OsuBeatmapMirrorApiService(
    @field:Qualifier("backgroundRestClient")
    private val backgroundRestClient: RestClient,
    @field:Qualifier("imageRestClient")
    private val imageRestClient: RestClient,
    beatmapMirrorConfig: BeatmapMirrorConfig,
    backgroundConfig: BeatmapBackgroundConfig
) {
    private val url = beatmapMirrorConfig.url
    private val token = beatmapMirrorConfig.token ?: "unknown"
    private val backgroundUrl = backgroundConfig.url
    private val backgroundEndpoint = backgroundConfig.endpoint
    private val backgroundToken = backgroundConfig.token

    fun getOsuFile(bid: Long): String? {

        if (url.isNullOrEmpty()) return null


        // TODO 镜像站有问题，别用了
        return null


        val str = try {
            imageRestClient.get()
                .uri(url) { it.path("/api/mirror/beatmap/osufile/{bid}").build(bid) }
                .header("X-TOKEN", token)
                .exchangeToBody<String>()
        } catch (e: Exception) {
            log.warn("谱面镜像站：请求谱面 $bid 失败：${e.message}")
            return null
        }

        val sub = str.replaceBefore("osu", "")

        return if (sub.startsWith("osu file format")) {
            sub
        } else {
            log.warn("谱面镜像站：谱面 $bid 文件损坏！\n谱面前 100 位是：${sub.take(100)}")
            null
        }
    }

    /**
     * 从背景镜像站获取谱面的完整背景图片。
     *
     * GET {url}{endpoint}，endpoint 中的 {bid} 会替换为谱面 ID
     * Authentication: Bearer {token}
     *
     * @return 图片字节；镜像站未配置、不可用或没有该谱面的背景时返回 null
     */
    fun getFullBackground(bid: Long): ByteArray? {
        val baseUrl = backgroundUrl
        if (baseUrl.isNullOrBlank()) return null

        val endpoint = backgroundEndpoint
        if (endpoint.isNullOrBlank()) {
            log.warn("获取谱面 $bid 背景失败：未配置背景镜像站的 endpoint")
            return null
        }

        val authorization = backgroundToken
        if (authorization.isNullOrBlank()) {
            log.warn("获取谱面 $bid 背景失败：未配置背景镜像站的 token")
            return null
        }

        return try {
            backgroundRestClient.get()
                .uri(baseUrl) {
                    it.path(endpoint).build(bid)
                }
                .header("Authentication", "Bearer $authorization")
                .exchangeToBody<ByteArray>()
        } catch (e: HttpClientErrorException) {
            log.warn("获取谱面 $bid 背景失败：${e.statusCode}")
            null
        } catch (e: Exception) {
            log.warn("获取谱面 $bid 背景失败：${e.message}")
            null
        }
    }

    companion object {
        private val log: Logger = LoggerFactory.getLogger(OsuBeatmapMirrorApiService::class.java)
    }
}
