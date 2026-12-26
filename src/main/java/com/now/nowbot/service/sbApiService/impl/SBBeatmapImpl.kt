package com.now.nowbot.service.sbApiService.impl

import tools.jackson.databind.JsonNode
import com.now.nowbot.model.ppysb.SBBeatmap
import com.now.nowbot.service.sbApiService.SBBeatmapApiService
import com.now.nowbot.throwable.TipsException
import com.now.nowbot.throwable.botRuntimeException.NetworkException
import com.now.nowbot.util.DataUtil.findCauseOfType
import com.now.nowbot.util.JacksonUtil
import org.slf4j.Logger
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.web.client.HttpStatusCodeException
import org.springframework.web.client.RestClient
import java.util.*
import java.util.concurrent.CancellationException

@Service
class SBBeatmapImpl(private val base: SBBaseService): SBBeatmapApiService {

    override fun getBeatmap(id: Long?, md5: String?): SBBeatmap? {
        return request { client ->
            client.get().uri { it
                .path("/v1/get_map_info")
                .queryParamIfPresent("id", Optional.ofNullable(id))
                .queryParamIfPresent("md5", Optional.ofNullable(md5))
                .build()
            }.retrieve()
                .body(JsonNode::class.java)?.let {
                    parse<SBBeatmap>(it, "map", "谱面信息")
                }!!
        }
    }

    /**
     * 错误包装
     */
    private fun <T> request(request: (RestClient) -> T): T {
        return try {
            request(base.sbApiRestClient)
        } catch (e: Exception) {
            val cause = e.findCauseOfType<HttpStatusCodeException>()
            when (cause?.statusCode?.value()) {
                400 -> throw NetworkException.BeatmapException.BadRequest()
                401 -> throw NetworkException.BeatmapException.Unauthorized()
                403 -> throw NetworkException.BeatmapException.Forbidden()
                404 -> throw NetworkException.BeatmapException.NotFound()
                408 -> throw NetworkException.BeatmapException.RequestTimeout()
                422 -> throw NetworkException.BeatmapException.UnprocessableEntity()
                429 -> throw NetworkException.BeatmapException.TooManyRequests()
                500 -> throw NetworkException.BeatmapException.InternalServerError()
                502 -> throw NetworkException.BeatmapException.BadGateWay()
                503 -> throw NetworkException.BeatmapException.ServiceUnavailable()
                504 -> throw NetworkException.BeatmapException.GatewayTimeout()

                else -> {
                    if (e !is CancellationException && e !is NetworkException.BeatmapException) {
                        log.error("谱面请求：未定义的错误：", e)
                        throw NetworkException.BeatmapException.Undefined(e)
                    } else {
                        throw e
                    }
                }
            }
        }
    }

    companion object {
        private val log: Logger = LoggerFactory.getLogger(SBBeatmapApiService::class.java)

        private inline fun <reified T> parse(node: JsonNode, field: String, name: String): T? {
            val status = node.path("status").asString("未知")

            if (status != "success") {
                log.warn("获取{}失败，状态异常：{}", name, status)
                throw TipsException("获取${name}失败。失败提示：${status}")
            }

            val fieldNode = node.get(field) ?: run {
                log.error("解析{}失败：未找到字段 {}", name, field)
                return null
            }

            return try {
                JacksonUtil.parseObject<T>(fieldNode)
            } catch (e: Exception) {
                log.error("解析{}失败，字段名：{}", name, field, e)
                null
            }
        }

        private inline fun <reified T> parseList(node: JsonNode, field: String, name: String): List<T> {
            val status = node.get("status").asString("未知")

            if (status != "success") {
                throw TipsException("获取${name}失败。失败提示：${status}")
            }

            try {
                return JacksonUtil.parseObjectList<T>(node[field])
            } catch (e : Exception) {
                log.error("生成${name}失败。", e)
                return emptyList()
            }
        }
    }
}
