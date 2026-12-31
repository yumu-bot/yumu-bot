package com.now.nowbot.config

import org.springframework.boot.context.properties.ConfigurationProperties
import org.springframework.validation.annotation.Validated

@Validated
@ConfigurationProperties(prefix = "yumu.lxns", ignoreInvalidFields = true)
class LxnsConfig {
    /**
     * 接口路径, 一般不用改
     */
    var url: String = "https://maimai.lxns.net"

    var assetHost: String = DEFAULT_ASSET_HOST

    /**
     * 开发者 token，自己申请
     */
    var token: String? = ""

    var maimai: String = "Maimai"

    var chunithm: String = "Chunithm"

    companion object {
        const val DEFAULT_ASSET_HOST = "assets2.lxns.net"
    }
}
