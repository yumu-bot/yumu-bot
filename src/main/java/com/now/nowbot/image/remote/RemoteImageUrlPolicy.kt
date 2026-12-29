package com.now.nowbot.image.remote

import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

internal class RemoteImageUrlPolicy(private val config: RemoteImageConfig) {
    fun parse(value: String): HttpUrl? {
        if (value.length > config.maxUrlLength) return null
        return value.trim().toHttpUrlOrNull()?.takeIf(::allowed)
    }

    fun resolve(base: HttpUrl, location: String): HttpUrl? {
        if (location.length > config.maxUrlLength) return null
        val next = base.resolve(location.trim()) ?: return null
        if (base.isHttps && !next.isHttps) return null
        return next.takeIf(::allowed)
    }

    private fun allowed(url: HttpUrl): Boolean {
        if (!url.isHttps && !config.allowHttp) return false
        if (url.username.isNotEmpty() || url.password.isNotEmpty()) return false
        if (url.toString().length > config.maxUrlLength || !RemoteImageAddresses.isValidHost(url.host)) return false
        return config.allowedHosts.isEmpty() || config.allowedHosts.any {
            url.host == it || url.host.endsWith(".$it")
        }
    }
}
