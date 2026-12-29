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
    private val slotIndex: Int,
    private val config: BrowserConfig,
) {
    companion object {
        private val log = LoggerFactory.getLogger(RenderSlot::class.java)
        private val DUMP_STAMP: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss-SSS")
    }

    private var playwright: Playwright? = null
    private var browser: Browser? = null
    private var context: BrowserContext? = null
    private var page: Page? = null

    val executor: ExecutorService = Executors.newSingleThreadExecutor { runnable ->
        Thread({
            try {
                runnable.run()
            } finally {
                // shutdownNow 可能丢弃排队的清理任务, Playwright 仍须由所属线程关闭.
                if (playwright != null) {
                    Thread.interrupted()
                    closeResources()
                }
            }
        }, "html-renderer-slot-$slotIndex").apply { isDaemon = true }
    }

    fun execute(html: String, options: ScreenshotOptions): ByteArray {
        val startedAt = System.nanoTime()
        val deadline = RenderDeadline(config.renderTimeoutMillis)
        val activePage = ensurePage(deadline)
        var diagnostics: PageDiagnostics? = null
        var result: ByteArray? = null
        var failure: Throwable? = null
        var geometryEvidence = ""

        try {
            val task = PageDiagnostics(activePage, options.allowedResourceUrls)
            diagnostics = task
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
                throw RenderException("等待 load 事件失败: ${e.message}", e)
            }
            awaitReady(activePage, deadline)
            task.requireHealthy()
            if (options.viewportFit != ViewportFit.FIXED) fitViewport(activePage, options, deadline)
            result = capture(activePage, options, deadline)
            task.requireHealthy()
        } catch (t: Throwable) {
            failure = t
            // close() 会把页面导航到 about:blank，所以必须在 finally 之前抓 DOM 证据。
            // 只在已有页面诊断时扫描，避免超时场景再阻塞一个 evaluate 超时。
            if (diagnostics?.summary()?.isNotBlank() == true) {
                geometryEvidence = runCatching { diagnostics?.geometryReport().orEmpty() }.getOrDefault("")
            }
        } finally {
            val cleanupOk = diagnostics?.let { task ->
                runCatching { task.close() }.getOrDefault(false)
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
            logFailure(cause, options, issueSummary, dumpFile)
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

    fun close(timeoutMillis: Long): Boolean {
        var interrupted = false
        var clean = true
        val deadlineNanos = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMillis)
        val cleanup = try {
            executor.submit(Callable { closeResources() })
        } catch (_: RejectedExecutionException) {
            null
        }
        if (cleanup == null) {
            clean = false
        } else {
            while (true) {
                val remaining = deadlineNanos - System.nanoTime()
                if (remaining <= 0L) {
                    executor.shutdownNow()
                    clean = false
                    break
                }
                try {
                    if (!cleanup.get(remaining, TimeUnit.NANOSECONDS)) {
                        clean = false
                    }
                    break
                } catch (_: InterruptedException) {
                    interrupted = true
                } catch (_: ExecutionException) {
                    clean = false
                    break
                } catch (_: TimeoutException) {
                    executor.shutdownNow()
                    clean = false
                    break
                }
            }
        }
        executor.shutdown()
        val remaining = deadlineNanos - System.nanoTime()
        if (remaining > 0L) {
            try {
                if (!executor.awaitTermination(remaining, TimeUnit.NANOSECONDS)) {
                    executor.shutdownNow()
                    clean = false
                }
            } catch (_: InterruptedException) {
                interrupted = true
                executor.shutdownNow()
                clean = false
            }
        } else if (!executor.isTerminated) {
            executor.shutdownNow()
            clean = false
        }
        if (interrupted) {
            Thread.currentThread().interrupt()
        }
        return clean
    }

    private fun awaitReady(page: Page, deadline: RenderDeadline) {
        val timeoutMillis = deadline.timeout("等待页面就绪")
        try {
            page.evaluate(READY_SCRIPT, timeoutMillis)
        } catch (e: PlaywrightException) {
            throw RenderException("等待页面就绪失败: ${e.message}", e)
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
            if (options.format != ScreenshotType.WEBP || !WebPCodec.isAvailable()) {
                throw RenderException("截图失败: ${e.message}", e)
            }
            log.warn("WebP 截图失败, 改用 PNG 转码: {}", e.message)
            val image = ImageIO.read(screenshot(ScreenshotType.PNG).inputStream())
                ?: throw RenderException("无法解码 PNG 截图", e)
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
            throw RenderException("初始化浏览器失败: ${e.message}", e)
        }
    }

    private fun launchBrowser(playwright: Playwright, deadline: RenderDeadline): Browser {
        val remaining = deadline.remainingMillis()
        if (remaining <= 0L) {
            throw RenderException("渲染超时: 启动浏览器")
        }
        val launchTimeout = minOf(config.launchTimeoutMillis, remaining)
        val launchOptions = BrowserType.LaunchOptions()
            .setHeadless(true)
            .setChromiumSandbox(config.chromiumSandbox)
            .setTimeout(launchTimeout.toDouble())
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

    private fun renderFailure(cause: Throwable, issueSummary: String): RenderException {
        val message = cause.message ?: cause::class.simpleName ?: "渲染失败"
        if (issueSummary.isBlank()) {
            return if (cause is RenderException) cause else RenderException(message, cause)
        }
        return RenderException(message + "\n" + issueSummary, cause)
    }

    private fun joinDiagnostics(vararg parts: String): String =
        parts.filter { it.isNotBlank() }.joinToString("\n")

    private fun logFailure(cause: Throwable, options: ScreenshotOptions, summary: String, dump: Path?) {
        log.warn(
            "渲染失败 slot={} {}x{} {}: {}",
            slotIndex,
            options.width,
            options.height,
            options.format,
            cause.message,
        )
        if (summary.isNotBlank()) {
            log.warn("页面诊断 slot={}:\n{}", slotIndex, summary)
        }
        if (dump != null) {
            log.warn("失败 HTML 已保存 slot={}: {}", slotIndex, dump)
        }
        log.debug("渲染失败堆栈 slot={}", slotIndex, cause)
    }

    /**
     * 失败时把实际送进浏览器的 HTML 落盘。控制台里的负宽 rect 错误不带元素信息，
     * 落盘后可以直接用 Chrome DevTools 打开、定位并复现。
     */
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
            Files.writeString(file, header + html, StandardCharsets.UTF_8)
            file
        }.onFailure {
            log.warn("保存失败 HTML 失败 slot={}", slotIndex, it)
        }.getOrNull()
    }
}

private class RenderDeadline(totalMillis: Long) {
    private val deadlineNanos = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(totalMillis)

    fun remainingMillis(): Long =
        TimeUnit.NANOSECONDS.toMillis(deadlineNanos - System.nanoTime()).coerceAtLeast(0L)

    fun timeout(stage: String): Double {
        val remaining = remainingMillis()
        if (remaining <= 0L) {
            throw RenderException("渲染超时: $stage")
        }
        return remaining.toDouble()
    }
}

private class PageDiagnostics(
    private val page: Page,
    allowedUrls: Set<String> = emptySet(),
) {
    private val context = page.context()
    private val allowedResourceUrls = RenderResourceAccessPolicy.normalizeAll(allowedUrls)
    private val pageErrors = CopyOnWriteArrayList<String>()
    private val consoleErrors = CopyOnWriteArrayList<String>()
    private val requestFailures = CopyOnWriteArrayList<String>()
    private val badResponses = CopyOnWriteArrayList<String>()
    private val blockedRequests = CopyOnWriteArrayList<String>()
    private val crashes = CopyOnWriteArrayList<String>()

    private val pageErrorHandler = java.util.function.Consumer<String> { pageErrors += it }
    private val consoleHandler = java.util.function.Consumer<ConsoleMessage> { message ->
        if (message.type() == "error") {
            consoleErrors += message.text() + " (" + message.location() + ")"
        }
    }
    private val requestFailedHandler = java.util.function.Consumer<Request> { request ->
        requestFailures += request.url() + " " + (request.failure() ?: "请求失败")
    }
    private val responseHandler = java.util.function.Consumer<Response> { response ->
        if (response.status() >= 400) {
            badResponses += response.status().toString() + " " + response.url()
        }
    }
    private val crashHandler = java.util.function.Consumer<Page> { crashes += "页面崩溃" }
    private val routeHandler = java.util.function.Consumer<Route> { route ->
        val url = route.request().url()
        if (RenderResourceAccessPolicy.isAllowed(url, allowedResourceUrls)) {
            route.resume()
        } else {
            blockedRequests += url
            route.abort()
        }
    }
    private val webSocketHandler = java.util.function.Consumer<WebSocketRoute> { socket ->
        blockedRequests += socket.url()
        socket.close()
    }

    fun install() {
        page.onPageError(pageErrorHandler)
        page.onConsoleMessage(consoleHandler)
        page.onRequestFailed(requestFailedHandler)
        page.onResponse(responseHandler)
        page.onCrash(crashHandler)
        context.route("**/*", routeHandler)
        context.routeWebSocket(Predicate<String> { true }, webSocketHandler)
    }

    fun requireHealthy() {
        if (issues().isNotEmpty()) {
            throw RenderException("页面存在脚本、控制台或资源错误")
        }
    }

    fun issues(): List<String> = buildList {
        if (crashes.isNotEmpty()) {
            add("页面崩溃")
        }
        addAll(pageErrors.summarize("页面脚本错误", 5))
        addAll(consoleErrors.summarize("控制台错误", 10))
        addAll(blockedRequests.summarize("已阻断外部请求", 5))
        addAll(requestFailures.summarize("资源加载失败", 5))
        addAll(badResponses.summarize("HTTP 错误", 5))
    }

    /**
     * 按内容去重并标注出现次数：原来 `take(4)` 会把同一条错误打印 4 遍，反而丢掉其他证据。
     */
    private fun List<String>.summarize(label: String, limit: Int): List<String> {
        if (isEmpty()) return emptyList()
        return groupingBy { it }.eachCount().entries.take(limit).map { (message, count) ->
            if (count > 1) "$label (×$count): $message" else "$label: $message"
        }
    }

    fun summary(): String {
        val issues = issues()
        return if (issues.isEmpty()) "" else "页面诊断:\n" + issues.joinToString("\n")
    }

    /**
     * 扫描 DOM 里已经非法（负宽/负高/负半径）的 SVG 节点。浏览器只会说
     * “A negative value is not valid”，不会告诉你是哪一个节点，这里补上元素路径和 outerHTML。
     */
    fun geometryReport(): String =
        runCatching {
            (page.evaluate(GEOMETRY_SCRIPT) as? String).orEmpty()
        }.getOrElse {
            "几何扫描失败: ${it.message}"
        }.trim()

    fun close(): Boolean {
        var clean = true
        clean = runCatching {
            page.navigate(
                "about:blank",
                Page.NavigateOptions()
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

private const val READY_SCRIPT = """async (timeoutMs) => {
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
      throw new Error('字体加载失败: ' + (failedFont.family || '未知字体'));
    }
  }

  const images = Array.from(document.images);
  await Promise.all(images.map(async image => {
    if (!image.complete) {
      await withDeadline(new Promise((resolve, reject) => {
        image.addEventListener('load', resolve, { once: true });
        image.addEventListener('error', () => reject(new Error('图片加载失败: ' + (image.currentSrc || image.src))), { once: true });
      }), '图片加载');
    }
    if (!image.naturalWidth || !image.naturalHeight) {
      throw new Error('图片尺寸无效: ' + (image.currentSrc || image.src));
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
  await Promise.all(Array.from(svgImageHrefs).map(async href => {
    const image = new Image();
    image.src = href;
    try {
      await withDeadline(image.decode(), 'SVG 图片解码');
    } catch (error) {
      throw new Error('SVG 图片解码失败: ' + href.slice(0, 96));
    }
  }));

  await withDeadline(
    new Promise(resolve => requestAnimationFrame(() => requestAnimationFrame(resolve))),
    '布局刷新'
  );
  return true;
}
"""

private const val GEOMETRY_SCRIPT = """() => {
  const issues = [];
  const limit = 10;
  const negative = (raw) => {
    if (raw == null || raw === '') return false;
    const value = Number.parseFloat(raw);
    return Number.isFinite(value) && value < 0;
  };
  const describe = (element) => {
    const parts = [];
    let node = element;
    for (let depth = 0; node && depth < 3; depth++, node = node.parentElement) {
      const attrs = Array.from(node.attributes || [])
        .slice(0, 6)
        .map(attr => attr.name + '="' + attr.value + '"')
        .join(' ');
      parts.unshift('<' + node.tagName.toLowerCase() + (attrs ? ' ' + attrs : '') + '>');
    }
    return parts.join(' > ');
  };
  const push = (element, detail) => {
    if (issues.length >= limit) return;
    issues.push((issues.length + 1) + '. ' + detail +
      '\n   路径: ' + describe(element) +
      '\n   节点: ' + element.outerHTML.replace(/\s+/g, ' ').slice(0, 400));
  };
  for (const element of document.querySelectorAll('rect, image, use')) {
    const width = element.getAttribute('width');
    const height = element.getAttribute('height');
    if (negative(width) || negative(height)) {
      push(element, '<' + element.tagName.toLowerCase() + '> width=' + width + ' height=' + height +
        ' x=' + element.getAttribute('x') + ' y=' + element.getAttribute('y'));
    }
  }
  for (const element of document.querySelectorAll('circle, ellipse')) {
    for (const name of ['r', 'rx', 'ry']) {
      const value = element.getAttribute(name);
      if (negative(value)) {
        push(element, '<' + element.tagName.toLowerCase() + '> ' + name + '=' + value);
      }
    }
  }
  if (!issues.length) return '';
  return '无效 SVG 几何 (' + issues.length + (issues.length >= limit ? '+' : '') + '):\n' + issues.join('\n');
}"""
