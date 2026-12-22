package com.now.nowbot.service

import com.now.nowbot.controller.RenderWebSocketHandler
import com.now.nowbot.entity.IDUser
import com.now.nowbot.entity.UserProfileLite
import com.now.nowbot.mapper.UserProfileRepository
import com.now.nowbot.model.YearPanelResponse
import com.now.nowbot.model.YearSummary
import com.now.nowbot.model.enums.OsuMode
import com.now.nowbot.model.osu.*
import com.now.nowbot.model.ppminus.PPMinus
import com.now.nowbot.throwable.botRuntimeException.NetworkException
import com.now.nowbot.util.JacksonUtil
import com.now.nowbot.util.command.REGEX_CRLF
import org.slf4j.Logger
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.http.HttpEntity
import org.springframework.http.HttpHeaders
import org.springframework.http.MediaType
import org.springframework.stereotype.Service
import java.nio.ByteBuffer
import java.util.*
import java.util.concurrent.CancellationException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

@Service("NOWBOT_IMAGE")
class ImageService(
//    @field:Qualifier("imageRestClient")
//    private val imageRestClient: RestClient,

    @field:Qualifier("renderWebSocketHandler")
    private val renderWebSocketHandler: RenderWebSocketHandler,
    private val userProfileRepository: UserProfileRepository
) {
    /**
     * @param name 面板的内部编号，并非功能编号
     */
    fun getPanel(body: Map<String, Any>, name: String): ByteArray {
        val headers = defaultHeader
        val httpEntity = HttpEntity(body, headers)
        return doPost("panel_$name", httpEntity)
    }

    /**
     * @param name 面板的内部编号，并非功能编号
     */
    fun getPanel(any: Any?, name: String): ByteArray {
        val headers = defaultHeader
        val httpEntity = HttpEntity(any, headers)
        return doPost("panel_$name", httpEntity)
    }

    fun getPanelYear(summary: YearSummary): List<ByteArray> {
        val bytes = doPost("panel_Year", HttpEntity(summary, defaultHeader))
        val response = try {
            val json = Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString()
            JacksonUtil.mapper.readValue(json, YearPanelResponse::class.java)
        } catch (_: Exception) {
            throw NetworkException.RenderModuleException("年度总结渲染响应不是有效的 UTF-8 JSON.")
        }
        if (response == null || response.status != "ok" || response.images == null) {
            throw NetworkException.RenderModuleException("年度总结渲染响应格式错误或渲染失败.")
        }
        return response.images.map { image ->
            if (image == null || image.mode == null || image.mode !in 0..3 ||
                image.mime != "image/png" || image.base64.isNullOrBlank()
            ) {
                throw NetworkException.RenderModuleException("年度总结渲染返回的图片信息无效.")
            }
            val decoded = try {
                Base64.getDecoder().decode(image.base64)
            } catch (_: IllegalArgumentException) {
                throw NetworkException.RenderModuleException("年度总结图片 Base64 解码失败.")
            }
            if (decoded.isEmpty()) throw NetworkException.RenderModuleException.NoContent()
            decoded
        }
    }

    /**
     * 获取 md 图片，现已经弃用，被 panel A6 代替
     *
     * @param markdown md 字符串
     * @return 图片流
     */
    @Deprecated("")
    fun getMarkdownImage(markdown: String): ByteArray {
        val headers = defaultHeader

        val body: Map<String, Any> = mapOf("md" to markdown, "width" to 1500)
        val httpEntity = HttpEntity(body, headers)
        return doPost("md", httpEntity)
    }

    /***
     * 获取 md 图片，现已经弃用，被 panel A6 代替
     * 宽度是px,最好600以上
     * @param markdown md 字符串
     * @param width 宽度
     * @return 图片流
     */
    @Deprecated("")
    fun getMarkdownImage(markdown: String, width: Int): ByteArray {
        val headers = defaultHeader

        val body: Map<String, Any> = mapOf("md" to markdown, "width" to width)
        val httpEntity = HttpEntity(body, headers)
        return doPost("md", httpEntity)
    }

    /**
     * Markdown 页面，用于帮助和维基 MD/H/W，user 默认 Optional.empty，width 默认 1840， data 默认 ""
     */
    fun getPanelA6(markdown: String): ByteArray {
        return getPanelA6(null, markdown, "", 1840)
    }

    /**
     * Markdown 页面，用于帮助和维基 MD/H/W，user 默认 Optional.empty，width 默认 1840
     */
    fun getPanelA6(markdown: String, name: String): ByteArray {
        return getPanelA6(null, markdown, name, 1840)
    }

    /**
     * Markdown 页面，用于帮助和维基 MD/H/W， width 默认 1840， data 默认 null
     */
    fun getPanelA6(user: OsuUser?, markdown: String): ByteArray {
        return getPanelA6(user, markdown, "", 1840)
    }

    /**
     * Markdown 页面，用于帮助和维基 MD/H/W， width 默认 1840
     */
    fun getPanelA6(user: OsuUser?, markdown: String, name: String): ByteArray {
        return getPanelA6(user, markdown, name, 1840)
    }

    /**
     * Markdown 页面，用于帮助和维基 MD/H/W
     *
     * @param user     左上角的玩家，可以为 Optional.empty
     * @param markdown md 字符串
     * @param name     名字，仅支持 null、wiki、help
     * @param width    默认 1840
     * @return 图片流
     */
    fun getPanelA6(user: OsuUser?, markdown: String, name: String, width: Int = 1840): ByteArray {
        val headers = defaultHeader

        val body = mutableMapOf<String, Any>(
            "markdown" to markdown, "name" to name, "width" to width
        )

        if (user != null) {
            body["user"] = user
        }

        val httpEntity = HttpEntity<Map<String, Any>>(body, headers)
        return doPost("panel_A6", httpEntity)
    }

    fun getPanelAlpha(vararg lines: String?): ByteArray {
        val headers = defaultHeader
        val body: MutableMap<String, Any> = HashMap()
        body["strs"] = lines
        val httpEntity = HttpEntity<Map<String, Any>>(body, headers)
        return doPost("panel_Alpha", httpEntity)
    }

    /*
    fun getPanelBeta(s: LazerScore?): ByteArray {
        val headers = defaultHeader
        val httpEntity = HttpEntity(s, headers)
        return doPost("panel_Beta", httpEntity)
    }

     */

    fun getPanelGamma(score: LazerScore): ByteArray {
        val headers = defaultHeader
        val body = mapOf(
            "score" to score,
            "panel" to "score"
        )
        val httpEntity = HttpEntity(body, headers)
        return doPost("panel_Gamma", httpEntity)
    }

    fun getPanelGamma(user: IDUser): ByteArray {
        val headers = defaultHeader
        val body: MutableMap<String, Any> = HashMap()
        body["user"] = user
        body["panel"] = "info"
        val httpEntity = HttpEntity<Map<String, Any>>(body, headers)
        return doPost("panel_Gamma", httpEntity)
    }

    fun getPanelGamma(user: OsuUser?, mode: OsuMode, my: PPMinus?): ByteArray {
        val cardA1 = if (user == null) emptyList() else listOf(user)

        val cardB = if (my == null) emptyMap() else mapOf(
            "ACC" to my.value1,
            "PTT" to my.value2,
            "STA" to my.value3,
            (if (mode == OsuMode.MANIA) "PRE" else "STB") to my.value4,
            "EFT" to my.value5,
            "STH" to my.value6,
            "OVA" to my.value7,
            "SAN" to my.value8
        )

        val statistics: Map<String, Any> = mapOf("is_vs" to false, "mode_int" to mode.modeValue)

        val headers = defaultHeader

        val body = mapOf(
            "users" to cardA1, "my" to cardB, "stat" to statistics, "panel" to "sanity"
        )

        val httpEntity = HttpEntity<Map<String, Any?>>(body, headers)
        return doPost("panel_Gamma", httpEntity)
    }

    fun getPanelDelta(beatmap: Beatmap, round: String, mod: String, position: Short, hasBG: Boolean): ByteArray {
        val headers = defaultHeader
        val body = mapOf(
            "beatmap" to beatmap, "round" to round, "mod" to mod, "position" to position, "hasBG" to hasBG
        )
        val httpEntity = HttpEntity(body, headers)
        return doPost("panel_Delta", httpEntity)
    }

    fun getPanelAlpha(sb: StringBuilder): ByteArray {
        return getPanelAlpha(*sb.toString().split(REGEX_CRLF).dropLastWhile { it.isEmpty() }.toTypedArray())
    }

    private val defaultHeader: HttpHeaders
        get() {
            val headers = HttpHeaders()
            headers.contentType = MediaType.APPLICATION_JSON
            return headers
        }

    /*
    private fun doPost(path: String, entity: HttpEntity<*>): ByteArray {

        val request = imageRestClient
            .post()
            .uri(IMAGE_PATH + path)
            .headers { it.addAll(entity.headers) }

        if (entity.hasBody()) {
            request.body(entity.body!!)
        }

        try {
            val b = request.exchangeToBody<ByteArray>()

            if (b.isEmpty()) {
                throw NetworkException.RenderModuleException.NoContent()
            }

            return b
        } catch (e: Throwable) {
            val ex = e.findCauseOfType<HttpStatusCodeException>()

            when(ex?.statusCode?.value()) {
                400 -> throw NetworkException.RenderModuleException.BadRequest()
                404 -> throw NetworkException.RenderModuleException.NotFound()
                408 -> throw NetworkException.RenderModuleException.ServiceUnavailable()
                500 -> throw NetworkException.RenderModuleException.InternalServerError()
                502 -> throw NetworkException.RenderModuleException.BadGateway()
                504 -> throw NetworkException.RenderModuleException.GatewayTimeout()

                else -> {
                    if (e !is CancellationException) {
                        log.error("渲染模块：未识别的错误", e)
                        throw NetworkException.RenderModuleException.Undefined(e)
                    } else {
                        throw e
                    }
                }
            }

        }
    }

     */

    private fun doPost(path: String, entity: HttpEntity<*>): ByteArray {
        try {
            val payload = attachUserProfile(entity.body)

            // 1. 发送 WebSocket 指令并拿到 Future
            val future = renderWebSocketHandler.sendTask(path, payload)

            val bytes = future.get(20, TimeUnit.SECONDS)

            if (bytes.isEmpty()) {
                throw NetworkException.RenderModuleException.NoContent()
            }

            return bytes

        } catch (e: Throwable) {
            when (e) {
                is TimeoutException -> {
                    log.error("渲染模块：WS 请求超时")
                    throw NetworkException.RenderModuleException.GatewayTimeout()
                }

                is IllegalStateException -> {
                    log.error("渲染模块：JS 客户端不在线")
                    throw NetworkException.RenderModuleException.ServiceUnavailable()
                }

                else -> {
                    val cause = e.cause
                    if (cause !is CancellationException && cause !is NetworkException) {
                        log.error("渲染模块：WS 内部错误", e)
                        throw NetworkException.RenderModuleException.Undefined(cause ?: e)
                    } else {
                        throw e
                    }
                }
            }
        }
    }

    private fun attachUserProfile(body: Any?): Any? {
        if (body == null) return null
        val trans = mutableMapOf<String, Any>()
        return if (body is Map<*, *>) {
            for ((key, value) in body) {
                if (key !is String) continue
                trans[key] = wrapWithProfile(value) ?: continue
            }
            if (trans.isEmpty()) {
                body
            } else {
                body + trans
            }
        } else {
            wrapWithProfile(body)
        }
    }

    private fun wrapWithProfile(target: Any?): Any? {
        return when (target) {
            is LazerScore -> {
                val userId = target.user.userID.takeIf { it > 0L } ?: return target
                val profile = getCachedUserProfile(userId) ?: return target
                ScoreWithUserProfile(target, profile)
            }

            is OsuUser -> {
                val userId = target.userID.takeIf { it > 0L } ?: return target
                val profile = getCachedUserProfile(userId) ?: return target
                OsuUserPlus(target, profile)
            }

            else -> target
        }
    }

    private fun getCachedUserProfile(userId: Long): UserProfileLite? {
        return USER_PROFILE_CACHE.computeIfAbsent(userId) { id ->
            Optional.ofNullable(userProfileRepository.findTopById(id))
        }.orElse(null)
    }

    companion object {
        private val log: Logger = LoggerFactory.getLogger(ImageService::class.java)
        private val USER_PROFILE_CACHE = ConcurrentHashMap<Long, Optional<UserProfileLite>>()

        fun evictUserProfileCache(userId: Long) {
            USER_PROFILE_CACHE.remove(userId)
        }
    }

}
