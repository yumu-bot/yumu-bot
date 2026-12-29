package com.now.nowbot.image.remote

import com.github.benmanes.caffeine.cache.Cache
import com.github.benmanes.caffeine.cache.Caffeine
import com.github.benmanes.caffeine.cache.Ticker
import com.now.nowbot.config.BeatmapMirrorConfig
import com.now.nowbot.image.draw.RemoteImageSource
import com.now.nowbot.image.render.RenderBudget
import com.now.nowbot.image.resource.RenderResourceMediaTypes
import com.now.nowbot.util.JacksonUtil
import okhttp3.HttpUrl
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.MediaType
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Service
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.time.Duration
import java.util.*
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit

@Service
class SafeRemoteImageSource internal constructor(
    private val config: RemoteImageConfig,
    private val transport: RemoteImageTransport,
    ticker: Ticker,
    private val nanoTime: () -> Long,
    private val permits: Semaphore,
) : RemoteImageSource {
    @Autowired
    constructor(config: RemoteImageConfig, mirror: BeatmapMirrorConfig) : this(
        config,
        OkHttpRemoteImageTransport(config, mirror),
        Ticker.systemTicker(),
        { System.nanoTime() },
        Semaphore(config.maxConcurrentRequests),
    )

    private val urlPolicy = RemoteImageUrlPolicy(config)

    private val cache: Cache<String, ByteArray> = Caffeine.newBuilder()
        .expireAfterWrite(Duration.ofMillis(config.cacheTtlMillis))
        .maximumWeight(config.maxCacheBytes)
        .weigher<String, ByteArray> { key, value -> cacheWeight(key, value) }
        .ticker(ticker)
        .executor { command -> command.run() }
        .build()

    override fun read(url: String): ByteArray? = readAsset(url, useCache = true)

    internal fun readCached(url: String): ByteArray? = urlPolicy.parse(url)?.let { cachedCopy(it.toString()) }

    override fun readAsset(url: String, useCache: Boolean): ByteArray? {
        val target = urlPolicy.parse(url) ?: return null
        return fetch(if (useCache) target.toString() else null) { load(target) }
    }

    override fun readUncached(url: String, maxBytes: Long, timeoutMillis: Long): ByteArray? {
        val target = urlPolicy.parse(url) ?: return null
        val deadline = nanoTime() + TimeUnit.MILLISECONDS.toNanos(minOf(config.callTimeoutMillis, timeoutMillis))
        return fetch(null) { load(target, deadline, minOf(config.maxImageBytes, maxBytes)) }
    }

    override fun readDiffBackground(bid: Long): ByteArray? {
        if (bid <= 0) return null
        return fetch("diff-bg:$bid") { loadDiffBackground(bid) }
    }

    private fun fetch(key: String?, loader: () -> ByteArray?): ByteArray? {
        if (key != null) cachedCopy(key)?.let { return it }

        if (RenderBudget.assetMillis() == 0L || !acquirePermit()) return null
        try {
            if (key == null) return loader()
            cachedCopy(key)?.let { return it }
            val bytes = cache.get(key) { _ -> loader() ?: NOT_FOUND }
            if (bytes === NOT_FOUND) {
                // Caffeine 不缓存 null；用哨兵避免负缓存，并在返回前按值移除。
                cache.asMap().remove(key, NOT_FOUND)
                return null
            }
            return bytes.copyOf()
        } finally {
            permits.release()
        }
    }

    private fun cacheWeight(key: String, value: ByteArray): Int {
        // 长 URL 与 entry 本身也要占内存，按字节权重时一并计入，避免小图绕过上限。
        val weight = value.size.toLong() + key.length.toLong() * 2L + CACHE_ENTRY_OVERHEAD_BYTES
        return weight.coerceAtMost(Int.MAX_VALUE.toLong()).toInt().coerceAtLeast(1)
    }

    private fun cachedCopy(key: String): ByteArray? {
        val value = cache.getIfPresent(key) ?: return null
        if (value === NOT_FOUND) {
            cache.asMap().remove(key, NOT_FOUND)
            return null
        }
        return value.copyOf()
    }

    @Scheduled(fixedDelayString = "\${image.remote.cleanup-interval-millis:60000}")
    fun cleanUp() {
        cache.cleanUp()
    }

    private fun acquirePermit(): Boolean = try {
        permits.tryAcquire(minOf(config.acquireTimeoutMillis, RenderBudget.assetMillis()), TimeUnit.MILLISECONDS)
    } catch (e: InterruptedException) {
        Thread.currentThread().interrupt()
        false
    }

    private fun loadDiffBackground(bid: Long): ByteArray? {
        val bytes = try {
            val timeout = minOf(config.callTimeoutMillis, 2_000L, RenderBudget.assetMillis())
            if (timeout == 0L) return null
            transport.executeDiffBackground(bid, timeout)?.use { response ->
                if (response.statusCode != 200) return null
                val data = readBody(response) ?: return null
                val type = RenderResourceMediaTypes.detect(data)
                if (type != null) {
                    return data.takeIf { type.subtype != "svg+xml" && isAllowedContentType(response.contentType) }
                }
                data
            } ?: return null
        } catch (e: IOException) {
            log.debug("谱面背景请求失败: bid={}, error={}", bid, e.javaClass.simpleName)
            return null
        } catch (_: IllegalArgumentException) {
            return null
        }
        if (bytes.size > 64 * 1024) return null
        val text = bytes.toString(Charsets.UTF_8).trim()
        val target = urlPolicy.parse(text) ?: try {
            findBackgroundUrl(JacksonUtil.mapper.readValue(text, Any::class.java))
        } catch (_: RuntimeException) {
            null
        }
        return target?.let { load(it) }
    }

    private fun findBackgroundUrl(value: Any?, depth: Int = 0): HttpUrl? {
        if (value is String) return urlPolicy.parse(value)
        if (depth > 4) return null
        return when (value) {
            is Map<*, *> -> BACKGROUND_KEYS.firstNotNullOfOrNull { findBackgroundUrl(value[it], depth + 1) }
            is List<*> -> value.firstNotNullOfOrNull { findBackgroundUrl(it, depth + 1) }
            else -> null
        }
    }

    private fun load(
        start: HttpUrl,
        deadline: Long = nanoTime() + TimeUnit.MILLISECONDS.toNanos(config.callTimeoutMillis),
        maxBytes: Long = config.maxImageBytes,
    ): ByteArray? {
        var current = start
        var redirects = 0

        while (true) {
            val remaining = minOf(deadline - nanoTime(), TimeUnit.MILLISECONDS.toNanos(RenderBudget.assetMillis()))
            if (remaining <= 0L) return null
            val response = try {
                transport.execute(current, TimeUnit.NANOSECONDS.toMillis(remaining).coerceAtLeast(1L))
            } catch (e: IOException) {
                logFailure(current, e)
                return null
            }

            if (response.statusCode in 300..399) {
                val next = try {
                    response.use { redirect ->
                        if (redirects >= config.maxRedirects) return null
                        val location = redirect.location?.takeIf { it.isNotBlank() } ?: return null
                        urlPolicy.resolve(current, location) ?: return null
                    }
                } catch (e: IOException) {
                    logFailure(current, e)
                    return null
                }
                current = next
                redirects++
                continue
            }

            return try {
                response.use { image ->
                    if (image.statusCode in 200..299) readImage(image, maxBytes) else null
                }
            } catch (e: IOException) {
                logFailure(current, e)
                null
            }
        }
    }

    private fun readImage(response: RemoteImageResponse, maxBytes: Long): ByteArray? {
        if (!isAllowedContentType(response.contentType)) return null
        val bytes = readBody(response, maxBytes) ?: return null
        val mediaType = RenderResourceMediaTypes.detect(bytes) ?: return null
        if (mediaType.subtype.equals("svg+xml", ignoreCase = true)) return null
        return bytes
    }

    private fun readBody(response: RemoteImageResponse, maxBytes: Long = config.maxImageBytes): ByteArray? {
        if (response.contentLength > maxBytes) return null
        val body = response.body ?: return null
        return readLimited(body, maxBytes)?.takeIf { it.isNotEmpty() }
    }

    private fun readLimited(body: InputStream, limit: Long): ByteArray? {
        val initialSize = minOf(limit, 64L * 1024L).toInt().coerceAtLeast(0)
        val output = ByteArrayOutputStream(initialSize)
        val buffer = ByteArray(8 * 1024)
        var total = 0L
        while (true) {
            val read = body.read(buffer)
            if (read == -1) break
            if (read == 0) continue
            total += read
            if (total > limit) return null
            output.write(buffer, 0, read)
        }
        return output.toByteArray()
    }

    private fun isAllowedContentType(value: String?): Boolean {
        if (value.isNullOrBlank()) return true
        val mediaType = try {
            MediaType.parseMediaType(value)
        } catch (e: IllegalArgumentException) {
            return false
        }
        val type = mediaType.type.lowercase(Locale.ROOT)
        val subtype = mediaType.subtype.lowercase(Locale.ROOT)
        if (type == "*" || subtype.isBlank() || subtype == "*") return false
        if (type == "image" && subtype == "svg+xml") return false
        return type == "image" ||
            (type == "application" && subtype == "octet-stream") ||
            (type == "binary" && subtype == "octet-stream")
    }

    private fun logFailure(url: HttpUrl, error: IOException) {
        log.debug("远程图片请求失败: host={}, error={}", url.host, error.javaClass.simpleName)
    }

    private companion object {
        private const val CACHE_ENTRY_OVERHEAD_BYTES = 128L
        private val BACKGROUND_KEYS = listOf(
            "background", "background_url", "bg", "bg_url", "url", "path", "image", "image_url",
            "cover", "fullsize", "data", "result",
        )
        private val log = LoggerFactory.getLogger(SafeRemoteImageSource::class.java)
        private val NOT_FOUND = ByteArray(0)
    }
}
