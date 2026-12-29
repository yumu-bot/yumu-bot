package com.now.nowbot.image.remote

import com.now.nowbot.config.BeatmapMirrorConfig
import okhttp3.CookieJar
import okhttp3.Dns
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.Closeable
import java.io.IOException
import java.io.InputStream
import java.net.Proxy
import java.util.concurrent.TimeUnit

internal fun interface RemoteImageTransport {
    @Throws(IOException::class)
    fun execute(url: HttpUrl, timeoutMillis: Long): RemoteImageResponse

    @Throws(IOException::class)
    fun executeDiffBackground(bid: Long, timeoutMillis: Long): RemoteImageResponse? = null
}

internal class RemoteImageResponse(
    val statusCode: Int,
    val location: String?,
    val contentType: String?,
    val contentLength: Long,
    val body: InputStream?,
    private val closeable: Closeable? = null,
) : Closeable {
    override fun close() {
        try {
            body?.close()
        } finally {
            closeable?.close()
        }
    }
}

internal class OkHttpRemoteImageTransport(config: RemoteImageConfig, mirror: BeatmapMirrorConfig) : RemoteImageTransport {
    private val client: OkHttpClient = OkHttpClient.Builder()
        .proxy(Proxy.NO_PROXY)
        .dns(PublicOnlyDns())
        .followRedirects(false)
        .followSslRedirects(false)
        .retryOnConnectionFailure(false)
        .cookieJar(CookieJar.NO_COOKIES)
        .connectTimeout(config.connectTimeoutMillis, TimeUnit.MILLISECONDS)
        .readTimeout(config.readTimeoutMillis, TimeUnit.MILLISECONDS)
        .writeTimeout(config.readTimeoutMillis, TimeUnit.MILLISECONDS)
        .callTimeout(config.callTimeoutMillis, TimeUnit.MILLISECONDS)
        .build()

    // 只有运维配置的镜像可使用内网地址. 镜像返回的 URL 必须走普通公网下载, 不转发认证头.
    private val mirrorClient = client.newBuilder().dns(Dns.SYSTEM).build()
    private val mirrorBase = mirror.url?.trim()?.toHttpUrlOrNull()
    private val backgroundPath = mirror.endpoint.background?.trim()?.trimStart('/')
    private val mirrorToken = mirror.token?.trim()

    override fun executeDiffBackground(bid: Long, timeoutMillis: Long): RemoteImageResponse? {
        val base = mirrorBase ?: return null
        val path = backgroundPath ?: return null
        if (bid <= 0 || "{bid}" !in path || base.username.isNotEmpty() || base.password.isNotEmpty()) return null
        val url = base.newBuilder().addPathSegments(path.replace("{bid}", bid.toString())).build()
        val request = Request.Builder().url(url).header("User-Agent", USER_AGENT)
        if (!mirrorToken.isNullOrBlank()) request.header("Authentication", "Bearer $mirrorToken")
        return execute(mirrorClient, request.build(), timeoutMillis)
    }

    override fun execute(url: HttpUrl, timeoutMillis: Long): RemoteImageResponse {
        val request = Request.Builder()
            .url(url)
            .get()
            .header("Accept", "image/*")
            .header("User-Agent", USER_AGENT)
            .build()
        return execute(client, request, timeoutMillis)
    }

    private fun execute(client: OkHttpClient, request: Request, timeoutMillis: Long): RemoteImageResponse {
        val call = client.newCall(request)
        call.timeout().timeout(timeoutMillis.coerceAtLeast(1L), TimeUnit.MILLISECONDS)
        val response = call.execute()
        val responseBody = response.body
        return RemoteImageResponse(
            statusCode = response.code,
            location = response.header("Location"),
            contentType = responseBody?.contentType()?.toString(),
            contentLength = responseBody?.contentLength() ?: -1L,
            body = if (response.code in 200..299) responseBody?.byteStream() else null,
            closeable = object : Closeable {
                override fun close() {
                    responseBody?.close()
                }
            },
        )
    }

    private companion object {
        private const val USER_AGENT = "yumu-remote-image/1.0"
    }
}
