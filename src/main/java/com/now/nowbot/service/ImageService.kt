package com.now.nowbot.service

import com.github.benmanes.caffeine.cache.Caffeine
import com.now.nowbot.browser.RenderException
import com.now.nowbot.entity.IDUser
import com.now.nowbot.entity.UserProfileLite
import com.now.nowbot.image.render.PanelRenderDispatcher
import com.now.nowbot.image.render.RenderRequests
import com.now.nowbot.mapper.UserProfileRepository
import com.now.nowbot.model.YearSummary
import com.now.nowbot.model.enums.OsuMode
import com.now.nowbot.model.osu.Beatmap
import com.now.nowbot.model.osu.LazerScore
import com.now.nowbot.model.osu.OsuUser
import com.now.nowbot.model.ppminus.PPMinus
import com.now.nowbot.throwable.botRuntimeException.NetworkException
import com.now.nowbot.util.command.REGEX_CRLF
import org.slf4j.Logger
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import java.time.Duration
import java.util.IdentityHashMap
import java.util.Optional
import java.util.concurrent.CancellationException
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.TimeoutException

@Service("NOWBOT_IMAGE")
class ImageService(
    private val dispatcher: PanelRenderDispatcher,
    private val requests: RenderRequests,
    private val userProfileRepository: UserProfileRepository
) {
    /**
     * @param name 面板的内部编号，并非功能编号
     */
    fun getPanel(body: Map<String, Any>, name: String): ByteArray {
        return getPanel(any = body, name = name)
    }

    fun getPanel(any: Any?, name: String): ByteArray {
        return dispatch(name) { dispatcher.render(name, any, profilesFor(any)) }
    }

    fun getPanelYear(summary: YearSummary): List<ByteArray> {
        return withRenderErrors("Year") { dispatcher.renderYear(summary) }.onEach { requireContent("Year", it) }
    }

    @Deprecated("Use getPanelA6")
    fun getMarkdownImage(markdown: String): ByteArray = getMarkdownImage(markdown, 1500)

    @Deprecated("Use getPanelA6")
    fun getMarkdownImage(markdown: String, width: Int): ByteArray {
        return dispatch("md") { dispatcher.renderMarkdown(markdown, width) }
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
        return getPanel(mapOf("user" to user, "markdown" to markdown, "name" to name, "width" to width), "A6")
    }

    fun getPanelAlpha(vararg lines: String?): ByteArray {
        return dispatch("Alpha") { dispatcher.renderAlpha(lines.toList()) }
    }

    fun getPanelGamma(score: LazerScore): ByteArray {
        return getPanel(score, "Gamma")
    }

    fun getPanelGamma(user: IDUser): ByteArray {
        return getPanel(user, "Gamma")
    }

    fun getPanelGamma(user: OsuUser?, mode: OsuMode, my: PPMinus?): ByteArray {
        return dispatch("Gamma") { dispatcher.renderGamma(user, mode, my) }
    }

    fun getPanelDelta(beatmap: Beatmap, round: String, mod: String, position: Short, hasBG: Boolean): ByteArray {
        return dispatch("Delta") { dispatcher.renderDelta(beatmap, round, mod, position, hasBG) }
    }

    fun getPanelAlpha(sb: StringBuilder): ByteArray {
        return getPanelAlpha(*sb.toString().split(REGEX_CRLF).dropLastWhile { it.isEmpty() }.toTypedArray())
    }

    private fun dispatch(panel: String, block: () -> ByteArray): ByteArray {
        return withRenderErrors(panel, block).also { requireContent(panel, it) }
    }

    private fun <T> withRenderErrors(panel: String, block: () -> T): T {
        return try {
            requests.execute(block)
        } catch (e: CancellationException) {
            throw e
        } catch (e: NetworkException) {
            throw e
        } catch (e: Throwable) {
            throw mapRenderFailure(panel, e)
        }
    }

    private fun requireContent(panel: String, bytes: ByteArray) {
        if (bytes.isEmpty()) {
            log.error("渲染模块：面板 {} 返回空数据", panel)
            throw NetworkException.RenderModuleException.NoContent()
        }
    }

    private fun mapRenderFailure(panel: String, error: Throwable): NetworkException.RenderModuleException {
        val causes = generateSequence(error) { it.cause }.take(6).toList()
        causes.filterIsInstance<CancellationException>().firstOrNull()?.let { throw it }
        if (error is InterruptedException) Thread.currentThread().interrupt()
        if (causes.any { it is RejectedExecutionException }) {
            log.warn("渲染容量不足: panel={}", panel)
            return NetworkException.RenderModuleException.ServiceUnavailable()
        }
        log.error("面板渲染失败: panel={}, cause={}", panel, causes.last().javaClass.simpleName)
        if (causes.any { it is TimeoutException || it is InterruptedException || it is RenderException && isTimeout(it) }) {
            return NetworkException.RenderModuleException.GatewayTimeout()
        }
        return when (error) {
            is IllegalArgumentException,
            is IllegalStateException,
            is UnsupportedOperationException,
            -> NetworkException.RenderModuleException.BadRequest()

            is RenderException -> when {
                error.cause is IllegalArgumentException || error.cause is IllegalStateException ->
                    NetworkException.RenderModuleException.BadRequest()

                else -> NetworkException.RenderModuleException.Undefined(error)
            }

            else -> NetworkException.RenderModuleException.Undefined(error)
        }
    }

    private fun isTimeout(error: RenderException): Boolean {
        val message = error.message ?: return false
        return message.contains("超时") || message.contains("timeout", ignoreCase = true)
    }

    private fun profilesFor(body: Any?): Map<Any, UserProfileLite> {
        // 只绑定顶层对象, 不让列表里同 ID 的另一份用户继承资料.
        val profiles = IdentityHashMap<Any, UserProfileLite>()
        fun attach(value: Any?) {
            if (value == null) return
            val id = when (value) {
                is OsuUser -> value.userID
                is LazerScore -> value.user.userID
                else -> return
            }
            if (id > 0) getCachedUserProfile(id)?.let { profiles[value] = it }
        }
        if (body is Map<*, *>) {
            for ((key, value) in body) if (key is String) attach(value)
        } else {
            attach(body)
        }
        return profiles
    }

    private fun getCachedUserProfile(userId: Long): UserProfileLite? {
        return USER_PROFILE_CACHE.get(userId) { id ->
            Optional.ofNullable(userProfileRepository.findTopById(id))
        }.orElse(null)
    }

    companion object {
        private val log: Logger = LoggerFactory.getLogger(ImageService::class.java)
        private val USER_PROFILE_CACHE = Caffeine.newBuilder()
            .maximumSize(4096)
            .expireAfterWrite(Duration.ofMinutes(10))
            .build<Long, Optional<UserProfileLite>>()

        fun evictUserProfileCache(userId: Long) {
            USER_PROFILE_CACHE.invalidate(userId)
        }
    }
}
