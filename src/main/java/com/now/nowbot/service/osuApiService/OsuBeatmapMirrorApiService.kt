package com.now.nowbot.service.osuApiService

import com.now.nowbot.config.BeatmapMirrorConfig
import com.now.nowbot.util.exchangeToBody
import org.slf4j.Logger
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.stereotype.Service
import org.springframework.web.client.HttpClientErrorException
import org.springframework.web.client.RestClient
import java.util.concurrent.atomic.AtomicBoolean

@Service("OsuBeatmapMirrorApiService")
class OsuBeatmapMirrorApiService(
    @field:Qualifier("backgroundRestClient")
    private val backgroundRestClient: RestClient,
    mirrorConfig: BeatmapMirrorConfig
) {
    private val mirrorUrl = mirrorConfig.url
    private val mirrorToken = mirrorConfig.token
    private val backgroundEndpoint = mirrorConfig.endpoint.background
    private val osuFileEndpoint = mirrorConfig.endpoint.file
    private val osuAudioEndpoint = mirrorConfig.endpoint.audio

    /**
     * 从谱面文件镜像站获取谱面文件。
     *
     * GET {url}{endpoint}，endpoint 中的 {bid} 会替换为谱面 ID
     * Authentication: Bearer {token}
     *
     * @return .osu 文件内容；镜像站未配置、不可用或文件损坏时返回 null
     */
    fun getOsuFile(bid: Long): String? {
        val baseUrl = mirrorUrl
        if (baseUrl.isNullOrBlank()) return null

        val endpoint = osuFileEndpoint
        if (endpoint.isNullOrBlank()) {
            if (osuFileEndpointWarned.compareAndSet(false, true)) {
                log.warn("获取谱面 $bid 文件失败：未配置谱面文件镜像站的 endpoint")
            }
            return null
        }

        val authorization = mirrorToken
        if (authorization.isNullOrBlank()) {
            log.warn("获取谱面 $bid 文件失败：未配置谱面文件镜像站的 token")
            return null
        }

        val str = try {
            backgroundRestClient.get()
                .uri(baseUrl) {
                    it.path(endpoint).build(bid)
                }
                .header("Authentication", "Bearer $authorization")
                .exchangeToBody<String>()
        } catch (e: HttpClientErrorException) {
            if (e.statusCode.value() == 404) return null
            log.warn("获取谱面 $bid 文件失败：${e.message}")
            return null
        } catch (e: Exception) {
            log.warn("获取谱面 $bid 文件失败：${e.message}")
            return null
        }

        val sub = str.replaceBefore("osu", "")

        return if (sub.startsWith("osu file format")) {
            sub
        } else {
            log.warn("获取谱面 $bid 文件失败：文件损坏！\n谱面前 100 位是：${sub.take(100)}")
            null
        }
    }

    /**
     * 从谱面文件镜像站获取谱面音频。
     *
     * GET {url}{audioEndpoint}，audioEndpoint 中的 {bid} 会替换为谱面 ID
     * Authentication: Bearer {token}
     *
     * @return 音频字节；镜像站未配置、不可用或没有该谱面的音频时返回 null
     */
    fun getOsuAudio(bid: Long): ByteArray? {
        val baseUrl = mirrorUrl
        if (baseUrl.isNullOrBlank()) return null

        val endpoint = osuAudioEndpoint
        if (endpoint.isNullOrBlank()) {
            if (osuAudioEndpointWarned.compareAndSet(false, true)) {
                log.warn("获取谱面 $bid 音频失败：未配置谱面文件镜像站的 audio-endpoint")
            }
            return null
        }

        val authorization = mirrorToken
        if (authorization.isNullOrBlank()) {
            log.warn("获取谱面 $bid 音频失败：未配置谱面文件镜像站的 token")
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
            if (e.statusCode.value() == 404) return null
            log.warn("获取谱面 $bid 音频失败：${e.message}")
            null
        } catch (e: Exception) {
            log.warn("获取谱面 $bid 音频失败：${e.message}")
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
        val baseUrl = mirrorUrl
        if (baseUrl.isNullOrBlank()) return null

        val endpoint = backgroundEndpoint
        if (endpoint.isNullOrBlank()) {
            log.warn("获取谱面 $bid 背景失败：未配置背景镜像站的 endpoint")
            return null
        }

        val authorization = mirrorToken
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
            if (e.statusCode.value() == 404) return null
            log.warn("获取谱面 $bid 背景失败：${e.statusCode}")
            null
        } catch (e: Exception) {
            log.warn("获取谱面 $bid 背景失败：${e.message}")
            null
        }
    }

    companion object {
        private val log: Logger = LoggerFactory.getLogger(OsuBeatmapMirrorApiService::class.java)

        private val osuFileEndpointWarned = AtomicBoolean(false)
        private val osuAudioEndpointWarned = AtomicBoolean(false)
    }
}
