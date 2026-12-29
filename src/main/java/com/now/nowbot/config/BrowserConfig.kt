package com.now.nowbot.config

import jakarta.annotation.PostConstruct
import org.springframework.boot.context.properties.ConfigurationProperties
import org.springframework.context.annotation.Primary
import org.springframework.stereotype.Component
import org.springframework.validation.annotation.Validated
import java.time.ZoneId
import java.util.*

@Primary
@Validated
@Component("browserConfig")
@ConfigurationProperties(prefix = "browser", ignoreInvalidFields = true)
class BrowserConfig {
    /**
     * 浏览器可执行文件路径；留空时由 Playwright 自行发现 Chromium。
     * 仍需系统已安装浏览器及其依赖，不会自动下载。
     */
    var executablePath: String = ""

    var poolSize: Int = 1

    var idleTimeoutMillis: Long = 60_000L

    var deviceScaleFactor: Double = 1.0

    var renderTimeoutMillis: Long = 90_000L

    var acquireTimeoutMillis: Long = 30_000L

    var launchTimeoutMillis: Long = 30_000L

    var chromiumSandbox: Boolean = false

    var locale: String = "zh-CN"

    var timezone: String = "Asia/Shanghai"

    /** 调用端超时后允许槽位自行退出的时间, 不延长请求等待. */
    var resultWaitGraceMillis: Long = 30_000L

    var closeWaitTimeoutMillis: Long = 30_000L

    var closeCleanupTimeoutMillis: Long = 15_000L

    /**
     * 保存失败页面供排查布局. 即使替换了网络地址, 文件仍可能包含面板数据, 仅排查时开启.
     */
    var dumpFailedHtml: Boolean = false

    /** 失败 HTML 输出目录；留空则用 ${java.io.tmpdir}/yumu-render-dump。 */
    var dumpDir: String = ""

    @PostConstruct
    fun validate() {
        require(poolSize in 1..32) { "poolSize 必须在 1..32 之间: $poolSize" }
        require(idleTimeoutMillis in 1_000L..3_600_000L) {
            "idleTimeoutMillis 必须在 1000..3600000 之间: $idleTimeoutMillis"
        }
        require(deviceScaleFactor == 1.0) { "面板布局和图片合成仅支持 browser.device-scale-factor=1" }
        require(renderTimeoutMillis in 1_000L..600_000L) {
            "renderTimeoutMillis 必须在 1000..600000 之间: $renderTimeoutMillis"
        }
        require(resultWaitGraceMillis in 1_000L..600_000L) {
            "resultWaitGraceMillis 必须在 1000..600000 之间: $resultWaitGraceMillis"
        }
        require(acquireTimeoutMillis in 1L..600_000L) {
            "acquireTimeoutMillis 必须在 1..600000 之间: $acquireTimeoutMillis"
        }
        require(launchTimeoutMillis in 1_000L..600_000L) {
            "launchTimeoutMillis 必须在 1000..600000 之间: $launchTimeoutMillis"
        }
        require(closeWaitTimeoutMillis in 1_000L..900_000L) {
            "closeWaitTimeoutMillis 必须在 1000..900000 之间: $closeWaitTimeoutMillis"
        }
        require(closeCleanupTimeoutMillis in 1_000L..600_000L) {
            "closeCleanupTimeoutMillis 必须在 1000..600000 之间: $closeCleanupTimeoutMillis"
        }
        require(Locale.forLanguageTag(locale).language.isNotBlank()) { "locale 不是有效的语言标签: $locale" }
        require(runCatching { ZoneId.of(timezone) }.isSuccess) { "timezone 不是有效的时区: $timezone" }
    }
}
