package com.now.nowbot.config

import org.springframework.boot.context.properties.ConfigurationProperties
import org.springframework.validation.annotation.Validated

/**
 * 谱面背景镜像站配置，对应 yumu.background。
 *
 * 请求方式：GET {url}{endpoint}，endpoint 中的 {bid} 会替换为谱面 ID
 * 请求头：Authentication: Bearer {token}
 */
@Validated
@ConfigurationProperties(prefix = "yumu.background", ignoreInvalidFields = true)
class BeatmapBackgroundConfig {
    var url: String? = null

    var endpoint: String? = null

    var token: String? = null
}
