package com.now.nowbot.config

import org.springframework.boot.context.properties.ConfigurationProperties
import org.springframework.context.annotation.Primary
import org.springframework.validation.annotation.Validated

/**
 * 谱面镜像站配置，对应 yumu.mirror。
 *
 * 请求方式：GET {url}{endpoint.xxx}，端点中的 {bid} 会替换为谱面 ID
 * 请求头：Authentication: Bearer {token}
 */
@Primary
@Validated
@ConfigurationProperties(prefix = "yumu.mirror", ignoreInvalidFields = true)
class BeatmapMirrorConfig {
    var url: String? = ""

    var token: String? = ""
        get() = if (field.isNullOrEmpty()) System.getenv("API_TOKEN") else field

    var endpoint: Endpoint = Endpoint()

    class Endpoint {
        var background: String? = null

        var file: String? = null

        var audio: String? = null
    }
}
