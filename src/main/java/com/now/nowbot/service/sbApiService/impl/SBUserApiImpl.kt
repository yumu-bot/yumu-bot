package com.now.nowbot.service.sbApiService.impl

import com.fasterxml.jackson.annotation.JsonProperty
import tools.jackson.databind.JsonNode
import com.now.nowbot.dao.BindDao
import com.now.nowbot.model.osu.OsuUser
import com.now.nowbot.model.ppysb.SBClan
import com.now.nowbot.model.ppysb.SBStatistics
import com.now.nowbot.model.ppysb.SBUser
import com.now.nowbot.service.sbApiService.SBUserApiService
import com.now.nowbot.throwable.TipsException
import com.now.nowbot.throwable.botRuntimeException.NetworkException
import com.now.nowbot.util.DataUtil.findCauseOfType
import com.now.nowbot.util.JacksonUtil
import com.now.nowbot.util.exchangeToBody
import io.netty.channel.unix.Errors
import io.netty.handler.timeout.ReadTimeoutException
import org.slf4j.Logger
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.web.client.HttpStatusCodeException
import org.springframework.web.client.RestClient
import java.util.*
import java.util.concurrent.CancellationException

@Service
class SBUserApiImpl(private val base: SBBaseService, private val bindDao: BindDao): SBUserApiService {

    override fun getAvatarByte(user: OsuUser): ByteArray {
        return try {
            request { client ->
                client.get().uri(user.avatarUrl).exchangeToBody<ByteArray>()
            }
        } catch (_: NetworkException) {
            log.error("获取玩家 ${user.userID} 头像失败，尝试返回默认头像")

            // 默认头像是个智乃
            request { client ->
                client.get().uri("https://a.ppy.sb/").exchangeToBody<ByteArray>()
            }
        }
    }

    override fun getUserID(username: String): Long? {
        data class Result(
            @field:JsonProperty("id")
            val id: Long,

            @field:JsonProperty("name")
            val username: String
        )

        val id = try {
            request { client ->
                client.get().uri { it
                    .path("/v1/search_players")
                    .queryParam("q", username)
                    .build()
                }.exchangeToBody<JsonNode>().let {
                        parseList<Result>(it, "result", "玩家结果")
                    }
            }.firstOrNull()?.id
        } catch (_: NetworkException.UserException) {
            return null
        }

        id?.let { bindDao.updateSBNameToID(it, username) }

        return id
    }

    override fun getUserOnlineCount(): Pair<Long, Long> {
        data class Count(
            @field:JsonProperty("online")
            val online: Long,

            @field:JsonProperty("total")
            val total: Long
        )

        val count = request { client ->
            client.get().uri { it
                .path("/v1/search_players")
                .build()
            }.exchangeToBody<JsonNode>().let {
                    parse<Count>(it, "counts", "玩家在线数量")
            }
        }

        return count.online to count.total

    }

    override fun getUser(id: Long?, username: String?, scope: String): SBUser? {
        data class User(
            @field:JsonProperty("info")
            val info: SBUser,

            @field:JsonProperty("clan")
            val clan: SBClan?,

            @field:JsonProperty("stats")
            val stats: Map<String, SBStatistics>
        )

        val u = try {
            request { client ->
                client.get().uri {
                    it.path("/v1/get_player_info")
                        .queryParamIfPresent("id", Optional.ofNullable(id))
                        .queryParamIfPresent("name", Optional.ofNullable(username))
                        .queryParam("scope", scope.ifEmpty { "all" })
                        .build()
                }.exchangeToBody<JsonNode>().let {
                        parse<User>(it, "player","玩家信息")
                }

            }
        } catch (_: NetworkException.UserException) {
            return null
        }

        val user = u.info

        u.clan?.let { user.clan = it }
        user.statistics = u.stats.values.toList()

        bindDao.updateSBNameToID(user)

        return user
    }

    override fun getUserOnlineStatus(id: Long?, username: String?): Pair<Boolean, Long> {
        data class Status(
            @field:JsonProperty("online")
            val online: Boolean,

            @field:JsonProperty("last_seen")
            val lastSeen: Long
        )

        val count = try {
            request { client ->
                client.get().uri { it
                    .path("/v1/get_player_status")
                    .queryParamIfPresent("id", Optional.ofNullable(id))
                    .queryParamIfPresent("name", Optional.ofNullable(username))
                    .build()
                }.exchangeToBody<JsonNode>().let {
                        parse<Status>(it, "player_status", "玩家在线状态")
                }
            }
        } catch (_: NetworkException.UserException) {
            return false to 0L
        }

        return count.online to count.lastSeen
    }

    /**
     * 错误包装
     */
    private fun <T> request(request: (RestClient) -> T): T {
        return try {
            request(base.sbApiRestClient)
        } catch (e: Exception) {
            val ex = e.findCauseOfType<HttpStatusCodeException>()

            if (ex != null) {
                when (ex.statusCode.value()) {
                    400 -> throw NetworkException.UserException.BadRequest()
                    401 -> throw NetworkException.UserException.Unauthorized()
                    403 -> throw NetworkException.UserException.Forbidden()
                    404 -> throw NetworkException.UserException.NotFound()
                    408 -> throw NetworkException.UserException.RequestTimeout()
                    422 -> throw NetworkException.UserException.UnprocessableEntity()
                    429 -> throw NetworkException.UserException.TooManyRequests()
                    500 -> throw NetworkException.UserException.InternalServerError()
                    502 -> throw NetworkException.UserException.BadGateWay()
                    503 -> throw NetworkException.UserException.ServiceUnavailable()
                    504 -> throw NetworkException.UserException.GatewayTimeout()
                }
            }

            if (e.findCauseOfType<Errors.NativeIoException>() != null) {
                throw NetworkException.UserException.GatewayTimeout()
            } else if (e.findCauseOfType<ReadTimeoutException>() != null) {
                throw NetworkException.UserException.RequestTimeout()
            } else {

                if (e !is CancellationException && e !is NetworkException.UserException) {
                    log.error("玩家请求：未定义的错误", e)
                    throw NetworkException.UserException.Undefined(e)
                } else {
                    throw e
                }
            }
        }
    }

    companion object {
        private val log: Logger = LoggerFactory.getLogger(SBUserApiService::class.java)

        private inline fun <reified T> parse(node: JsonNode, field: String, name: String): T {
            val status = node.get("status").asString("未知")

            if (status != "success") {
                throw TipsException("获取${name}失败。失败提示：${status}")
            } else try {
                return JacksonUtil.parseObject<T>(node[field])!!
            } catch (e : Exception) {
                log.error("生成${name}失败。", e)
                return T::class.objectInstance!!
            }
        }

        private inline fun <reified T> parseList(node: JsonNode, field: String, name: String): List<T> {
            val status = node.get("status").asString("未知")

            if (status != "success") {
                throw TipsException("获取${name}失败。失败提示：${status}")
            } else try {
                return JacksonUtil.parseObjectList(node[field])
            } catch (e : Exception) {
                log.error("生成${name}失败。", e)
                return listOf()
            }
        }
    }
}
