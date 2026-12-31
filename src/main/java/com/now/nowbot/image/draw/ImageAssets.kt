package com.now.nowbot.image.draw

import com.now.nowbot.config.LxnsConfig
import com.now.nowbot.config.NowbotConfig
import com.now.nowbot.entity.UserProfileLite
import com.now.nowbot.image.render.RenderBudget
import com.now.nowbot.image.svg.Svg
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.slf4j.LoggerFactory
import java.io.IOException
import java.nio.file.Files
import java.nio.file.InvalidPathException
import java.nio.file.Path
import java.util.*
import java.util.concurrent.ThreadLocalRandom

fun interface RenderAssetRegistry {
    fun registerImage(bytes: ByteArray): String
}

fun interface RemoteImageSource {
    fun read(url: String): ByteArray?

    fun readAsset(url: String, useCache: Boolean): ByteArray? = read(url)

    fun readUncached(url: String, maxBytes: Long, timeoutMillis: Long): ByteArray? =
        readAsset(url, false)?.takeIf { it.size <= maxBytes }

    fun readDiffBackground(bid: Long): ByteArray? = null
}

class RenderReport {
    private var localMisses = 0
    private var remoteMisses = 0
    private var fallbacks = 0
    private var missing = 0
    private var resolving = false

    internal fun miss(local: Boolean): Nothing? {
        if (local) localMisses++ else remoteMisses++
        if (!resolving) missing++
        return null
    }

    internal fun withFallback(resolve: () -> String?): String? {
        if (resolving) return resolve()
        val before = localMisses + remoteMisses
        resolving = true
        var result: String? = null
        try {
            result = resolve()
            return result
        } finally {
            resolving = false
            if (localMisses + remoteMisses > before) {
                if (result == null) missing++ else fallbacks++
            }
        }
    }

    internal fun logSummary() {
        if (localMisses + remoteMisses == 0) return
        val log = LoggerFactory.getLogger(RenderReport::class.java)
        val event = if (missing == 0) log.atDebug() else log.atWarn()
        event.log("渲染素材: 本地未命中={}, 远程未命中={}, 回退成功={}, 最终缺图={}", localMisses, remoteMisses, fallbacks, missing)
    }
}

class ImageAssets(
    private val registry: RenderAssetRegistry,
    private val remote: RemoteImageSource? = null,
    rootPath: Path? = defaultRoot(),
    private val report: RenderReport = RenderReport(),
    private val profiles: Map<Any, UserProfileLite> = emptyMap(),
    internal val lxnsAssetHost: String = LxnsConfig.DEFAULT_ASSET_HOST,
) {
    private val cache = HashMap<String, String?>()
    private val registeredUrls = HashSet<String>()
    private val root: Path? = rootPath?.let { path ->
        try {
            if (Files.isDirectory(path)) path.toRealPath() else null
        } catch (e: IOException) {
            null
        }
    }

    fun profile(target: Any?): UserProfileLite? = target?.let(profiles::get)

    fun withFallback(resolve: () -> String?): String? = report.withFallback(resolve)

    fun local(name: String): String? = probeLocal(name) ?: report.miss(local = true)

    internal fun probeLocal(name: String): String? {
        val key = "local:$name"
        if (key !in cache) cache[key] = readLocal(name)?.let(::register)
        return cache[key]
    }

    fun resolveRef(ref: String?): String? = resolveRef(ref, useCache = true)

    fun resolveRef(ref: String?, useCache: Boolean): String? {
        val value = ref?.trim().orEmpty()
        if (value.isEmpty()) return null
        if (value in registeredUrls) return value
        if (profiles.values.any { value == it.card || value == it.banner || value == it.mascot }) {
            val path = try {
                Path.of(value)
            } catch (_: InvalidPathException) {
                return null
            }
            if (path.isAbsolute) {
                val key = "profile:$value"
                if (key !in cache) cache[key] = loadProfile(path)
                return cache[key] ?: report.miss(true)
            }
        }
        return if (isHttpUrl(value)) remote(value, useCache) else local(value)
    }

    private fun loadProfile(path: Path): String? {
        val bg = NowbotConfig.BG_PATH ?: return null
        return try {
            val root = Path.of(bg, "user-profile").toRealPath()
            val file = path.toRealPath()
            if (file.parent != root || !Files.isRegularFile(file)) return null
            register(Files.readAllBytes(file))
        } catch (_: IOException) {
            null
        }
    }

    fun remote(url: String?): String? = remote(url, useCache = true)

    internal fun prefetch(requests: Map<String, Boolean>) {
        val source = remote ?: return
        val pending = requests.filterKeys { isHttpUrl(it) && it !in registeredUrls && "remote:$it" !in cache }
        if (pending.isEmpty()) return
        // 只并发下载, 缓存和 lease 注册仍由渲染线程按顺序处理.
        runBlocking(RenderBudget.context()) {
            for (batch in pending.entries.chunked(8)) {
                if (RenderBudget.assetMillis() == 0L) {
                    batch.forEach { cache["remote:${it.key}"] = null }
                    continue
                }
                val downloads = batch.map { (url, useCache) ->
                    async(Dispatchers.IO) { source.readAsset(url, useCache) }
                }
                batch.forEachIndexed { i, entry -> storeRemote(entry.key, downloads[i].await()) }
            }
        }
    }

    fun remote(url: String?, useCache: Boolean): String? {
        val value = url?.trim().orEmpty()
        if (value.isEmpty()) return null
        if (!isHttpUrl(value)) return report.miss(local = false)
        val key = "remote:$value"
        if (key !in cache) storeRemote(value, remote?.readAsset(value, useCache))
        return cache[key] ?: report.miss(local = false)
    }

    private fun storeRemote(url: String, bytes: ByteArray?) {
        cache["remote:$url"] = bytes?.let(::register)
    }

    fun diffBackground(bid: Long): String? {
        if (bid <= 0 || remote == null) return null
        val key = "diff-bg:$bid"
        if (key !in cache) {
            cache[key] = remote.readDiffBackground(bid)?.let(::register)
        }
        return cache[key] ?: report.miss(local = false)
    }

    fun countryFlag(code: String?, x: Double, y: Double, height: Double): String? {
        return withFallback { resolveFlag(code, x, y, height) }
    }

    private fun resolveFlag(code: String?, x: Double, y: Double, height: Double): String? {
        var normalized = code?.trim()?.uppercase(Locale.ROOT).orEmpty()
        if (normalized.isEmpty() || !FLAG_CODE.matches(normalized)) return null

        val width = (height - 4) * 1.5
        if (normalized == "TW") {
            val image = local("flag-TW.png")
            if (image != null) {
                return Svg.image(x - 2, y + 4 + 2, width, height - 4, image, 1.0, "xMidYMid slice")
            }
            normalized = "CN"
        }

        if (normalized == "XX") {
            val image = local("Flags/XX") ?: local("Flags/XX.png")
            if (image != null) {
                return Svg.image(x - 2, y + 4 + 2, width, height - 4, image, 1.0, "xMidYMid slice")
            }
            return null
        }

        val body = flagBody(normalized) ?: return report.miss(local = true)
        return "<g transform=\"translate(${Svg.number(x)} ${Svg.number(y)}) scale(${Svg.number(height / 30)})\">$body</g>"
    }

    fun localBanner(index: Int? = null): String? {
        val value = (index ?: ThreadLocalRandom.current().nextInt(1, 9)).coerceIn(1, 8)
        return withFallback { local("Banner/c$value.webp") ?: local("card-default.webp") }
    }

    fun flagBody(code: String?): String? {
        val normalized = code?.trim()?.uppercase(Locale.ROOT).orEmpty()
        if (normalized.isEmpty() || !FLAG_CODE.matches(normalized)) return null
        val candidates = listOf("Flags/$normalized", "Flags/$normalized.svg")
        for (candidate in candidates) {
            val text = readLocalSvg(candidate) ?: continue
            if (text.contains("<svg", ignoreCase = true)) {
                return Svg.bodyOf(text).takeIf { it.isNotBlank() }
            }
        }
        return null
    }

    fun localSvgText(name: String): String? = readLocalSvg(name) ?: report.miss(local = true)

    private fun readLocalSvg(name: String): String? {
        val path = resolveLocal(name) ?: return null
        return try {
            svgFiles.read(path)
        } catch (_: IOException) {
            null
        }
    }

    fun readLocal(name: String): ByteArray? {
        val path = resolveLocal(name) ?: return null
        return try {
            Files.readAllBytes(path)
        } catch (e: IOException) {
            null
        }
    }

    private fun register(bytes: ByteArray): String? {
        return try {
            registry.registerImage(bytes).also { registeredUrls += it }
        } catch (e: IllegalArgumentException) {
            null
        }
    }

    private fun resolveLocal(name: String): Path? {
        val root = root ?: return null
        if (name.isBlank() || name.contains('\u0000') || name.contains('\\')) return null
        if (name.startsWith("/") || name.startsWith("\\")) return null
        val relative = try {
            Path.of(name)
        } catch (e: InvalidPathException) {
            return null
        }
        if (relative.isAbsolute) return null
        for (part in relative) {
            if (part.toString() == "..") return null
        }
        val resolved = root.resolve(relative).normalize()
        if (!resolved.startsWith(root)) return null
        val real = try {
            resolved.toRealPath()
        } catch (e: IOException) {
            return null
        }
        if (!real.startsWith(root)) return null
        if (!Files.isRegularFile(real)) return null
        return real
    }

    private fun isHttpUrl(value: String): Boolean {
        val uri = runCatching { java.net.URI(value) }.getOrNull() ?: return false
        if (uri.scheme?.lowercase(Locale.ROOT) !in setOf("http", "https")) return false
        if (uri.userInfo != null || uri.host.isNullOrBlank()) return false
        return true
    }

    companion object {
        private val FLAG_CODE = Regex("""[A-Z0-9]{2,3}""")
        private val svgFiles = SvgFileCache()

        fun defaultRoot(): Path? {
            val path = NowbotConfig.EXPORT_FILE_PATH ?: return null
            if (path.isBlank()) return null
            return runCatching { Path.of(path) }.getOrNull()
        }
    }
}
