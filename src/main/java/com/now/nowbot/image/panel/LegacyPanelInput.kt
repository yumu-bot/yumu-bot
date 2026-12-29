package com.now.nowbot.image.panel

import com.now.nowbot.model.osu.OsuUser
import com.now.nowbot.util.JacksonUtil
import java.net.URI

internal class LegacyPanelUser(value: Any?) {
    private val raw = value as? Map<*, *>
    val qq = (raw?.get("qq") as? Number)?.toLong()?.takeIf { it > 0 }
    val card = qq?.let { "https://q1.qlogo.cn/g?b=qq&nk=$it&s=640" }
        ?: remoteRef((raw?.get("profile") as? Map<*, *>)?.get("card") as? String)
    val user: OsuUser? = when (value) {
        is OsuUser -> value
        is Map<*, *> -> {
            val country = value["country"] as? Map<*, *>
            val data = if (country != null && country["name"] == null) {
                value.entries.associate { it.key.toString() to it.value } +
                    ("country" to OsuUser.Country(country["code"]?.toString().orEmpty(), ""))
            } else value
            JacksonUtil.mapper.convertValue(data, OsuUser::class.java).apply {
                avatarUrl = remoteRef(avatarUrl).orEmpty()
                coverUrl = remoteRef(coverUrl).orEmpty()
                cover?.let { it.url = remoteRef(it.url) }
                team = team?.let { it.copy(flag = remoteRef(it.flag)) }
            }
        }
        else -> null
    }

    private fun remoteRef(value: String?): String? {
        if (value.isNullOrBlank()) return null
        val uri = runCatching { URI(value.trim()) }.getOrNull() ?: return null
        if (uri.scheme?.lowercase() !in setOf("http", "https") || uri.userInfo != null || uri.host.isNullOrBlank()) return null
        return uri.toString()
    }
}

internal fun legacyCounts(value: Any?): IntArray = when (value) {
    null, is Map<*, *> -> intArrayOf()
    is IntArray -> value
    else -> JacksonUtil.mapper.convertValue(value, IntArray::class.java)
}
