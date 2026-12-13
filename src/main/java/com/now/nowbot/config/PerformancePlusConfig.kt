package com.now.nowbot.config

import org.springframework.boot.context.properties.ConfigurationProperties
import java.net.URI

/**
 * pp-plus（表现分加）计算服务，对应 `yumu.pp-plus`。
 *
 * 该服务基于 difficalcy-performanceplus，路由在 v1.0.0 发生过一次迁移：
 * - v1.0.0 及以后：`/api/calculators/osu/calculation`、`/api/calculators/osu/batch/calculation`
 * - v0.13.0 及以前：`/api/calculation`、`/api/batch/calculation`
 *
 * 因此这里只配置服务地址，路由版本交给 [version] 或自动探测决定。
 */
@ConfigurationProperties(prefix = "yumu.pp-plus", ignoreInvalidFields = true)
class PerformancePlusConfig {
    /**
     * 服务地址，带协议，可带端口与路径前缀。
     * 例如 `http://localhost:5000`、`http://127.0.0.1:8080/ppplus`。
     */
    var url: String = "http://localhost:5000"

    /**
     * 路由版本，可选 `auto` / `0` / `1` / `v0` / `v1`：
     * - `auto`：用 `/api/calculators/osu/info` 探测一次（该端点只有 v1.0.0 及以后才有），
     *   404 则回退旧版路由；探测结果会被缓存，不会每个请求都探测
     * - `1` / `v1`：只使用带 `/api/calculators/osu` 前缀的新版路由（difficalcy-performanceplus >= 1.0.0）
     * - `0` / `v0`：只使用不带前缀的旧版路由（difficalcy-performanceplus <= 0.13.0）
     */
    var version: String = "auto"

    val baseUri: URI
        get() {
            val trimmed = url.trim().removeSuffix("/")
            require(trimmed.contains("://")) {
                "yumu.pp-plus.url 需要带协议，例如 http://localhost:5000，当前值：'$url'"
            }
            return URI.create(trimmed)
        }
}
