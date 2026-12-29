package com.now.nowbot.browser

import com.microsoft.playwright.*
import com.microsoft.playwright.options.LoadState
import com.microsoft.playwright.options.ScreenshotType
import com.microsoft.playwright.options.WaitUntilState
import com.now.nowbot.config.BrowserConfig
import dev.matrixlab.webp4j.WebPCodec
import org.slf4j.LoggerFactory
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.*
import java.util.concurrent.*
import java.util.function.Predicate
import javax.imageio.ImageIO

internal class RenderSlot(
    val slotIndex: Int,
    private val config: BrowserConfig,
    private val onClosed: (RenderSlot, Boolean) -> Unit,
) {
    companion object {
        private val log = LoggerFactory.getLogger(RenderSlot::class.java)
        private val DUMP_STAMP: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss-SSS")
        private val DUMP_URL = Regex("""(?i)\b(?:https?|wss?)://[^\s"'<>()]+""")
    }

    private var playwright: Playwright? = null
    private var browser: Browser? = null
    private var context: BrowserContext? = null
    private var page: Page? = null
    private var activeDiagnostics: PageDiagnostics? = null
    private var worker: Thread? = null

    val executor: ExecutorService = Executors.newSingleThreadExecutor { runnable ->
        Thread({
            try {
                runnable.run()
            } finally {
                // 即使已隔离, Playwright 也只能由所属线程关闭.
                Thread.interrupted()
                onClosed(this@RenderSlot, closeResources())
            }
        }, "html-renderer-slot-$slotIndex").apply { isDaemon = true }.also { worker = it }
    }

    fun shutdown(interrupt: Boolean) {
        executor.shutdown()
        val thread = worker
        if (thread == null || !thread.isAlive) {
            onClosed(this, true)
        } else if (interrupt) {
            thread.interrupt()
        }
    }

    fun execute(html: String, options: ScreenshotOptions, deadline: RenderDeadline): ByteArray {
        val startedAt = System.nanoTime()
        deadline.timeout("初始化浏览器")
        val activePage = ensurePage(deadline)
        var diagnostics: PageDiagnostics? = null
        var result: ByteArray? = null
        var failure: Throwable? = null
        var geometryEvidence = ""

        try {
            val task = PageDiagnostics(activePage, options.allowedResourceUrls)
            diagnostics = task
            activeDiagnostics = task
            task.install()

            activePage.setViewportSize(options.width, options.height)
            activePage.setContent(
                html,
                Page.SetContentOptions()
                    .setWaitUntil(WaitUntilState.DOMCONTENTLOADED)
                    .setTimeout(deadline.timeout("加载 HTML")),
            )
            try {
                activePage.waitForLoadState(
                    LoadState.LOAD,
                    Page.WaitForLoadStateOptions().setTimeout(deadline.timeout("等待 load 事件")),
                )
            } catch (e: PlaywrightException) {
                throw RenderException("等待 load 事件失败: ${safeMessage(e)}")
            }
            val missing = awaitReady(activePage, deadline, options.optionalSvgImages)
            task.requireHealthy()
            if (options.viewportFit != ViewportFit.FIXED) fitViewport(activePage, options, deadline)
            result = capture(activePage, options, deadline)
            task.requireHealthy()
            if (missing > 0) log.warn("跳过解码失败的可选 SVG 图片 slot={} 数量={}", slotIndex, missing)
        } catch (t: Throwable) {
            failure = t
            // close() 会把页面导航到 about:blank，所以必须在 finally 之前抓 DOM 证据。
            // 只在已有页面诊断时扫描，避免超时场景再阻塞一个 evaluate 超时。
            if (deadline.remainingMillis() > 0 && diagnostics?.summary()?.isNotBlank() == true) {
                geometryEvidence = runCatching { diagnostics?.geometryReport().orEmpty() }.getOrDefault("")
            }
        } finally {
            activeDiagnostics = null
            val cleanupOk = diagnostics?.let { task ->
                runCatching { task.close(deadline) }.getOrDefault(false)
            } ?: true
            if (!cleanupOk) {
                resetPage()
            }
        }

        val cause = failure
        if (cause != null) {
            val issueSummary = joinDiagnostics(diagnostics?.summary().orEmpty(), geometryEvidence)
            val dumpFile = dumpFailedHtml(html, issueSummary)
            resetPage()
            logFailure(cause, options, issueSummary, dumpFile, deadline.totalMillis)
            if (cause is Error) {
                throw cause
            }
            throw renderFailure(cause, issueSummary)
        }

        val rendered = result ?: throw RenderException("渲染未产生截图")
        log.debug(
            "渲染完成 slot={} {}x{} {} 耗时={}ms",
            slotIndex,
            options.width,
            options.height,
            options.format,
            TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startedAt),
        )
        return rendered
    }

    private fun awaitReady(page: Page, deadline: RenderDeadline, optionalSvgImages: Boolean): Int {
        val timeoutMillis = deadline.timeout("等待页面就绪")
        try {
            return (page.evaluate(READY_SCRIPT, listOf(timeoutMillis, optionalSvgImages)) as Number).toInt()
        } catch (e: PlaywrightException) {
            throw RenderException("等待页面就绪失败: ${safeMessage(e)}")
        }
    }

    private fun fitViewport(page: Page, options: ScreenshotOptions, deadline: RenderDeadline) {
        val size = page.evaluate("""() => {
            const rect = document.body.getBoundingClientRect();
            return [Math.ceil(rect.width), Math.ceil(rect.height)];
        }""") as List<*>
        val width = (size[0] as Number).toInt()
        val height = (size[1] as Number).toInt()
        if (options.viewportFit == ViewportFit.BODY_HEIGHT) {
            require(height in 1..16384) { "页面高度超出限制: $height" }
            page.setViewportSize(options.width, height)
        } else {
            page.setViewportSize(width.coerceIn(1, 16384), height.coerceIn(1, 16384))
        }
        page.evaluate("""timeout => new Promise((resolve, reject) => {
            const timer = setTimeout(() => reject(new Error('布局刷新超时')), timeout);
            requestAnimationFrame(() => requestAnimationFrame(() => { clearTimeout(timer); resolve(true); }));
        })""", deadline.timeout("等待布局刷新"))
    }

    private fun capture(page: Page, options: ScreenshotOptions, deadline: RenderDeadline): ByteArray {
        fun screenshot(format: ScreenshotType): ByteArray {
            val screenshotOptions = Page.ScreenshotOptions()
                .setFullPage(options.fullPage)
                .setOmitBackground(options.omitBackground)
                .setType(format)
                .setTimeout(deadline.timeout("截图"))
            if (format != ScreenshotType.PNG) {
                screenshotOptions.setQuality(options.jpegQuality)
            }
            return page.screenshot(screenshotOptions)
        }

        return try {
            screenshot(options.format)
        } catch (e: PlaywrightException) {
            if (e is TimeoutError || options.format != ScreenshotType.WEBP || !WebPCodec.isAvailable()) {
                throw RenderException("截图失败: ${safeMessage(e)}")
            }
            log.warn("WebP 截图失败, 改用 PNG 转码: {}", e.javaClass.simpleName)
            val image = ImageIO.read(screenshot(ScreenshotType.PNG).inputStream())
                ?: throw RenderException("无法解码 PNG 截图")
            WebPCodec.encodeImage(image, options.jpegQuality.toFloat(), false, false)
        }
    }

    private fun ensurePage(deadline: RenderDeadline): Page {
        try {
            if (playwright == null || browser?.isConnected() != true) {
                closeResources()
                playwright = Playwright.create(
                    Playwright.CreateOptions().setEnv(
                        HashMap(System.getenv()).apply {
                            put("PLAYWRIGHT_SKIP_BROWSER_DOWNLOAD", "1")
                        },
                    ),
                )
                browser = launchBrowser(playwright!!, deadline)
            }
            if (context == null || context!!.isClosed()) {
                context = browser!!.newContext(
                    Browser.NewContextOptions()
                        .setDeviceScaleFactor(config.deviceScaleFactor)
                        .setLocale(config.locale)
                        .setTimezoneId(config.timezone),
                )
                // unrouteAll 不清理 WebSocket 路由, 每个 context 只安装一次.
                context!!.routeWebSocket(Predicate<String> { true }) { socket ->
                    activeDiagnostics?.recordBlockedRequest()
                    socket.close()
                }
            }
            val current = page
            if (current == null || current.isClosed()) {
                page = context!!.newPage()
            }
            return page!!
        } catch (e: Exception) {
            closeResources()
            if (e is RenderException) {
                throw e
            }
            throw RenderException("初始化浏览器失败: ${safeMessage(e)}")
        }
    }

    private fun launchBrowser(playwright: Playwright, deadline: RenderDeadline): Browser {
        val launchTimeout = minOf(config.launchTimeoutMillis.toDouble(), deadline.timeout("启动浏览器"))
        val launchOptions = BrowserType.LaunchOptions()
            .setHeadless(true)
            .setChromiumSandbox(config.chromiumSandbox)
            .setTimeout(launchTimeout)
        if (config.executablePath.isNotBlank()) {
            val executable = Path.of(config.executablePath)
            if (!Files.isRegularFile(executable)) {
                throw RenderException("浏览器不存在: $executable")
            }
            if (!Files.isExecutable(executable)) {
                throw RenderException("浏览器不可执行: $executable")
            }
            launchOptions.setExecutablePath(executable)
        }
        return playwright.chromium().launch(launchOptions)
    }

    private fun resetPage() {
        var clean = true
        clean = runCatching { page?.close() }.also { page = null }.isSuccess && clean
        clean = runCatching { context?.close() }.also { context = null }.isSuccess && clean
        if (!clean || browser?.isConnected() != true) {
            closeResources()
        }
    }

    private fun closeResources(): Boolean {
        var clean = true
        clean = runCatching { page?.close() }.isSuccess && clean
        page = null
        clean = runCatching { context?.close() }.isSuccess && clean
        context = null
        clean = runCatching { browser?.close() }.isSuccess && clean
        browser = null
        clean = runCatching { playwright?.close() }.isSuccess && clean
        playwright = null
        return clean
    }

    // Playwright 异常和页面消息可能携带私有资源地址, 不能透传给上层日志.
    private fun safeMessage(cause: Throwable): String = when {
        cause is RenderException -> cause.message.orEmpty()
        cause is TimeoutError || cause is TimeoutException || cause is InterruptedException -> "渲染超时"
        isTimeoutMessage(cause.message) -> "渲染超时"
        else -> cause.javaClass.simpleName
    }

    private fun renderFailure(cause: Throwable, issueSummary: String): RenderException =
        RenderException(joinDiagnostics(safeMessage(cause), issueSummary))

    private fun joinDiagnostics(vararg parts: String): String =
        parts.filter { it.isNotBlank() }.joinToString("\n")

    private fun logFailure(cause: Throwable, options: ScreenshotOptions, summary: String, dump: Path?, timeout: Long) {
        log.warn(
            "渲染失败 slot={} {}x{} {} 上限={}ms: {}",
            slotIndex,
            options.width,
            options.height,
            options.format,
            timeout,
            safeMessage(cause),
        )
        if (summary.isNotBlank()) {
            log.warn("页面诊断 slot={}:\n{}", slotIndex, summary)
        }
        if (dump != null) {
            log.warn("失败 HTML 已保存 slot={}: {}", slotIndex, dump)
        }
    }

    private fun dumpFailedHtml(html: String, summary: String): Path? {
        if (!config.dumpFailedHtml) return null
        return runCatching {
            val directory = config.dumpDir.ifBlank {
                Path.of(System.getProperty("java.io.tmpdir"), "yumu-render-dump").toString()
            }
            val dir = Files.createDirectories(Path.of(directory))
            val stamp = LocalDateTime.now().format(DUMP_STAMP)
            val file = dir.resolve("render-fail-$stamp-slot$slotIndex.html")
            val header = buildString {
                append("<!-- yumu render failure ").append(stamp).append(" slot=").append(slotIndex).append('\n')
                if (summary.isNotBlank()) append(summary).append('\n')
                append("-->\n")
            }
            Files.writeString(file, header + DUMP_URL.replace(html, "about:blank"), StandardCharsets.UTF_8)
            file
        }.onFailure {
            log.warn("保存失败 HTML 失败 slot={}: {}", slotIndex, it.javaClass.simpleName)
        }.getOrNull()
    }
}

private fun isTimeoutMessage(message: String?): Boolean = message != null && (
    message.contains("超时") || message.contains("timeout", ignoreCase = true) ||
        message.contains("timed out", ignoreCase = true) || message.contains("ERR_TIMED_OUT")
    )

private class PageDiagnostics(
    private val page: Page,
    allowedUrls: Set<String> = emptySet(),
) {
    private val context = page.context()
    private val allowedResourceUrls = RenderResourceAccessPolicy.normalizeAll(allowedUrls)
    private val issues = linkedMapOf<String, Int>()

    private fun record(label: String) {
        issues[label] = (issues[label] ?: 0) + 1
    }

    fun recordBlockedRequest() = record("已阻断外部请求")

    private val pageErrorHandler = java.util.function.Consumer<String> {
        record(if (isTimeoutMessage(it)) "页面脚本超时" else "页面脚本错误")
    }
    private val consoleHandler = java.util.function.Consumer<ConsoleMessage> { message ->
        if (message.type() == "error") record(if (isTimeoutMessage(message.text())) "控制台超时" else "控制台错误")
    }
    private val requestFailedHandler = java.util.function.Consumer<Request> {
        record(if (isTimeoutMessage(it.failure())) "资源加载超时" else "资源加载失败")
    }
    private val responseHandler = java.util.function.Consumer<Response> { response ->
        if (response.status() >= 400) record("HTTP ${response.status()}")
    }
    private val crashHandler = java.util.function.Consumer<Page> { record("页面崩溃") }
    private val routeHandler = java.util.function.Consumer<Route> { route ->
        val url = route.request().url()
        if (RenderResourceAccessPolicy.isAllowed(url, allowedResourceUrls)) {
            route.resume()
        } else {
            recordBlockedRequest()
            route.abort()
        }
    }

    fun install() {
        page.onPageError(pageErrorHandler)
        page.onConsoleMessage(consoleHandler)
        page.onRequestFailed(requestFailedHandler)
        page.onResponse(responseHandler)
        page.onCrash(crashHandler)
        context.route("**/*", routeHandler)
    }

    fun requireHealthy() {
        if (issues.isNotEmpty()) throw RenderException("页面存在脚本, 控制台或资源错误")
    }

    fun summary(): String = issues.entries.joinToString(", ") { (label, count) -> "$label: $count" }

    fun geometryReport(): String =
        runCatching {
            (page.evaluate(GEOMETRY_SCRIPT) as? String).orEmpty()
        }.getOrElse {
            "几何扫描失败: ${it.javaClass.simpleName}"
        }.trim()

    fun close(deadline: RenderDeadline): Boolean {
        var clean = true
        clean = runCatching {
            page.navigate(
                "about:blank",
                Page.NavigateOptions()
                    .setTimeout(deadline.timeout("清空页面"))
                    .setWaitUntil(WaitUntilState.DOMCONTENTLOADED),
            )
        }.isSuccess && clean
        clean = runCatching { context.unrouteAll() }.isSuccess && clean
        clean = runCatching { page.offPageError(pageErrorHandler) }.isSuccess && clean
        clean = runCatching { page.offConsoleMessage(consoleHandler) }.isSuccess && clean
        clean = runCatching { page.offRequestFailed(requestFailedHandler) }.isSuccess && clean
        clean = runCatching { page.offResponse(responseHandler) }.isSuccess && clean
        clean = runCatching { page.offCrash(crashHandler) }.isSuccess && clean
        clean = runCatching { context.clearCookies() }.isSuccess && clean
        return clean
    }
}

private const val READY_SCRIPT = """async ([timeoutMs, optionalSvgImages]) => {
  const deadline = Date.now() + Math.max(0, timeoutMs);
  const remaining = () => Math.max(0, deadline - Date.now());
  const withDeadline = (promise, label) => new Promise((resolve, reject) => {
    const timer = setTimeout(() => reject(new Error('等待 ' + label + ' 超时')), remaining());
    Promise.resolve(promise).then(
      value => { clearTimeout(timer); resolve(value); },
      error => { clearTimeout(timer); reject(error); }
    );
  });

  if (window.__RENDER_READY__ != null) {
    await withDeadline(window.__RENDER_READY__, '__RENDER_READY__');
  }

  if (document.fonts) {
    await withDeadline(document.fonts.ready, 'document.fonts.ready');
    const failedFont = Array.from(document.fonts).find(face => face.status === 'error');
    if (failedFont) {
      throw new Error('字体加载失败');
    }
  }

  const images = Array.from(document.images);
  await Promise.all(images.map(async image => {
    if (!image.complete) {
      await withDeadline(new Promise((resolve, reject) => {
        image.addEventListener('load', resolve, { once: true });
        image.addEventListener('error', () => reject(new Error('图片加载失败')), { once: true });
      }), '图片加载');
    }
    if (!image.naturalWidth || !image.naturalHeight) {
      throw new Error('图片尺寸无效');
    }
    if (typeof image.decode === 'function') {
      await withDeadline(image.decode(), '图片解码');
    }
  }));

  const svgImageHrefs = new Set();
  Array.from(document.querySelectorAll('image')).forEach(node => {
    const raw = (node.href && node.href.baseVal) ||
      node.getAttribute('href') || node.getAttribute('xlink:href') || '';
    const href = raw.trim();
    if (href && !href.startsWith('#')) {
      svgImageHrefs.add(href);
    }
  });
  let missing = 0;
  await Promise.all(Array.from(svgImageHrefs).map(async href => {
    const image = new Image();
    image.src = href;
    try {
      await withDeadline(image.decode(), 'SVG 图片解码');
    } catch (error) {
      if (!optionalSvgImages || error.name !== 'EncodingError') throw error;
      missing++;
    }
  }));

  await withDeadline(
    new Promise(resolve => requestAnimationFrame(() => requestAnimationFrame(resolve))),
    '布局刷新'
  );
  return missing;
}
"""

private const val GEOMETRY_SCRIPT = """() => {
  const issues = [];
  const limit = 10;
  for (const tag of ['rect', 'image', 'use', 'circle', 'ellipse']) {
    const names = tag === 'circle' || tag === 'ellipse' ? ['r', 'rx', 'ry'] : ['width', 'height'];
    for (const [index, element] of document.querySelectorAll(tag).entries()) {
      for (const name of names) {
        const value = Number.parseFloat(element.getAttribute(name));
        if (Number.isFinite(value) && value < 0) {
          issues.push(tag + '[' + index + '] ' + name + '=' + value);
          if (issues.length >= limit) return issues.join(', ');
        }
      }
    }
  }
  return issues.join(', ');
}"""
