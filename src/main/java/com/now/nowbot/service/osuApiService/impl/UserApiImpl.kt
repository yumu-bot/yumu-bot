package com.now.nowbot.service.osuApiService.impl

import tools.jackson.databind.JsonNode
import com.now.nowbot.dao.BindDao
import com.now.nowbot.dao.OsuUserInfoDao
import com.now.nowbot.entity.Team
import com.now.nowbot.model.BindUser
import com.now.nowbot.model.calculate.ETXDuelRating
import com.now.nowbot.model.enums.OsuMode
import com.now.nowbot.model.enums.OsuMode.Companion.orElse
import com.now.nowbot.model.multiplayer.RoomInfo
import com.now.nowbot.model.osu.*
import com.now.nowbot.service.osuApiService.OsuUserApiService
import com.now.nowbot.service.web.Quickplay
import com.now.nowbot.service.web.QuickplayLeaderboardItem
import com.now.nowbot.service.web.TopPlays
import com.now.nowbot.service.web.parseQuickplayLeaderboard
import com.now.nowbot.service.web.parseTopPlays
import com.now.nowbot.throwable.botRuntimeException.BindException
import com.now.nowbot.throwable.botRuntimeException.NetworkException
import com.now.nowbot.throwable.botRuntimeException.NoSuchElementException
import com.now.nowbot.throwable.botRuntimeException.UnsupportedOperationException
import com.now.nowbot.util.AsyncMethodExecutor
import com.now.nowbot.util.DataUtil.findCauseOfType
import com.now.nowbot.util.JacksonUtil
import com.now.nowbot.util.exchangeToBody
import com.now.nowbot.util.exchangeToBodies
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.stereotype.Service
import org.springframework.web.client.HttpClientErrorException
import org.springframework.web.client.HttpStatusCodeException
import org.springframework.web.client.RestClient
import org.springframework.web.util.UriComponentsBuilder
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.security.MessageDigest
import java.util.*
import java.util.concurrent.Callable
import java.util.concurrent.CancellationException

@Service class UserApiImpl(
    private val base: OsuApiBaseService,
    private val bindDao: BindDao,
    private val userInfoDao: OsuUserInfoDao,
    @param:Qualifier("etxApiRestClient") private val etxApiRestClient: RestClient
) : OsuUserApiService {
    override fun getAvatarByte(user: OsuUser): ByteArray {
        return try {
            request { client ->
                client.get().uri(user.avatarUrl).exchangeToBody<ByteArray>()
            }
        } catch (_: Exception) {
            log.error("获取玩家 ${user.userID} 头像失败，尝试返回默认头像")

            request { client ->
                client.get().uri("https://a.ppy.sh/").exchangeToBody<ByteArray>()
            }
        }
    }

    override fun isPlayerExist(name: String): Boolean {
        return try {
            request { client ->
                client.head()
                    .uri("https://osu.ppy.sh/users/@{name}", name) // 注意：URI 变量通常不带 @
                    .headers(base::insertHeader)
                    .retrieve()
                    .onStatus({ it.value() == 404 }) { _, _ ->
                        throw NoSuchElementException.Player()
                    }
                    .toBodilessEntity()
            }
            true
        } catch (_: NoSuchElementException.Player) {
            false
        } catch (e: Exception) {
            log.error("检测玩家 $name 失败: ${e.message}")
            false
        }
    }

    override fun getOauthUrl(state: String, full: Boolean): String {
        return UriComponentsBuilder.fromUriString("https://osu.ppy.sh/oauth/authorize")
            .queryParam("client_id", base.oauthID).queryParam("redirect_uri", base.redirectUrl)
            .queryParam("response_type", "code").queryParam(
                "scope", if (full) "chat.read chat.write chat.write_manage forum.write friends.read identify public"
                else "friends.read identify public"
            ).queryParam("state", state).build().encode().toUriString()
    }

    /**
     * 这个方法适用于需要传递玩家 token 的请求之前——绑定玩家需要有立即可用的 token。
     */
    override fun refreshUserTokenInstant(user: BindUser?, isMyself: Boolean): BindUser {
        if (user == null) {
            if (isMyself) {
                throw BindException.NotBindException.YouNotBind()
            } else {
                throw BindException.NotBindException.UserNotBind()
            }
        }

        if (user.isTokenAvailable == null) {
            throw BindException.Oauth2Exception.NeedUpgrade()
        }

        if (user.isExpired) {
            try {
                base.syncUserToken(user, false)
            } catch (_: Exception) {
                throw BindException.Oauth2Exception.NeedRefresh()
            }
        }

        val result = bindDao.getBindUserOrNull(user.userID)!!

        if (user.isTokenAvailable == null) {
            throw BindException.Oauth2Exception.NeedRefresh()
        }

        return result
    }

    override fun getUserTokenOrBotToken(user: BindUser): String? {
        // 这里需要有效的
        return if (user.hasToken) {
            base.syncUserToken(user, false)
        } else {
            base.getBotToken()
        }
    }

    override fun isBotTokenAvailable(): Boolean {
        return base.isBotTokenAvailable()
    }

    override fun syncUserToken(user: BindUser, isFirstTime: Boolean): String? {
        return base.syncUserToken(user, isFirstTime)
    }

    override fun applyBindUserDetails(user: BindUser) {
        getOsuUser(user).apply {
            user.userID = this.userID
            user.username = this.username
            user.mode = this.mode
        }
    }

    override fun getOsuUser(bindUser: BindUser, mode: OsuMode): OsuUser {
        if (bindUser.isTokenAvailable == null) return getOsuUser(bindUser.userID, mode)

        val user = request { client -> client
            .get().uri("me/{mode}", mode.shortName)
            .headers { headers ->
                base.insertHeader(headers, bindUser)
            }.exchangeToBody<OsuUser>()
        }

        bindUser.userID = user.userID
        bindUser.username = user.username
        bindUser.mode = mode

        user.mode = mode.orElse(user.defaultMode)

        userInfoDao.upsertUserTodayAsync(user)
        bindDao.updateNameToIDAsync(user)

        return user
    }

    override fun getOsuUser(name: String, mode: OsuMode): OsuUser {
        val user = request { client ->
            client.get().uri {
                    it.path("users/{data}/{mode}").build("@$name", mode.shortName)
            }.headers(base::insertHeader).exchangeToBody<OsuUser>()
        }

        user.mode = mode.orElse(user.defaultMode)

        userInfoDao.upsertUserTodayAsync(user)
        bindDao.updateNameToIDAsync(user)

        return user
    }

    override fun getOsuUser(id: Long, mode: OsuMode): OsuUser {
        val user = request { client ->
            client.get().uri {
                it.path("users/{id}/{mode}").build(id, mode.shortName)
            }.headers(base::insertHeader)
                .exchangeToBody<OsuUser>()
        }

        user.mode = mode.orElse(user.defaultMode)

        userInfoDao.upsertUserTodayAsync(user)
        bindDao.updateNameToIDAsync(user)

        return user
    }

    override fun getOsuUserWithToken(tokenOwner: BindUser, id: Long, mode: OsuMode): OsuUser {
        val user = request { client ->
            client.get().uri {
                it.path("users/{id}/{mode}").build(id, mode.shortName)
            }.headers { headers ->
                base.insertHeader(headers, tokenOwner)
            }.exchangeToBody<OsuUser>()
        }

        user.mode = mode.orElse(user.defaultMode)

        userInfoDao.upsertUserTodayAsync(user)
        bindDao.updateNameToIDAsync(user)

        return user
    }

    override fun getOsuUserWithToken(tokenOwner: BindUser, name: String, mode: OsuMode): OsuUser {
        val user = request { client ->
            client.get().uri {
                it.path("users/{data}/{mode}").build("@$name", mode.shortName)
            }.headers { headers ->
                base.insertHeader(headers, tokenOwner)
            }.exchangeToBody<OsuUser>()
        }

        user.mode = mode.orElse(user.defaultMode)

        userInfoDao.upsertUserTodayAsync(user)
        bindDao.updateNameToIDAsync(user)

        return user
    }

    override fun getOsuUsers(ids: List<Long>, mode: OsuMode, batchSize: Int, latencyMillis: Long): List<OsuUser> {
        require(latencyMillis > 0) {
            "延迟必须大于 0"
        }

        val actions = ids.map {
            Callable {
                try {
                    it to getOsuUser(it)
                } catch (_: Exception) {
                    it to OsuUser(-1L)
                }
            }
        }

        val results = AsyncMethodExecutor.awaitBatch(actions)
            .filter { it.second.userID > 0 }
            .toMap()

        return ids.map { results[it] ?: OsuUser(it) }
    }

    override fun getOsuID(name: String): Long {
        val id = bindDao.getOsuID(name)

        if (id != null) {
            return id
        }

        val user = getOsuUser(name)

        return user.userID
    }


    /**
     * 批量获取用户信息
     *
     * @param users 注意, 单次请求数量无限制
     * @param isVariant 是否获取玩家的多模式信息
     */
    override fun <T : Number> getMicroUsers(users: Collection<T>, isVariant: Boolean, isBackground: Boolean, isAsyncSave: Boolean): List<MicroUser> {
        if (users.size <= 50) {
            return getMicroUsersPrivate(users = users, isVariant = isVariant, isBackground = isBackground, isAsyncSave = isAsyncSave)
        } else {
            val idChunk = users.chunked(50)

            val callables = idChunk.map {
                Callable {
                    getMicroUsersPrivate(it, isVariant = isVariant, isBackground = isBackground, isAsyncSave = isAsyncSave)
                }
            }

            return AsyncMethodExecutor.awaitList(callables).flatten()
        }
    }

    data class BatchUsers(
        val users: List<MicroUser>
    )

    /**
     * 批量获取用户信息
     *
     * @param users 注意, 单次请求数量必须小于50
     * @param isVariant 是否获取玩家的多模式信息
     */
    private fun <T : Number> getMicroUsersPrivate(users: Iterable<T>, isVariant: Boolean, isBackground: Boolean, isAsyncSave: Boolean = true): List<MicroUser> {
        val data = request(isBackground = isBackground) { client ->
            client.get().uri {
                val ids = users.map { u -> u.toLong() }.toList()
                    it.path("users")
                        .queryParam("ids[]", *ids.toTypedArray())
                        .queryParam("include_variant_statistics", isVariant)
                        .build()
            }.headers(base::insertHeader).exchangeToBody<BatchUsers>()
        }

        val users = data.users

        if (isAsyncSave) {
            userInfoDao.saveUsersTodayAsync(users)
        } else {
            userInfoDao.saveUsersToday(users)
        }

        return users
    }

    override fun getFriendList(user: BindUser): List<LazerFriend> {
        if (user.isTokenAvailable == null) {
            if (user.hasToken) {
                throw UnsupportedOperationException.ExpiredOauthBind()
            } else {
                throw UnsupportedOperationException.NoOauthBind()
            }
        }

        val friends = request { client ->
            client.get().uri("friends")
                .headers { headers ->
                    base.insertHeader(headers, user)
                }
                .exchangeToBodies<LazerFriend>()
        }

        userInfoDao.saveUsersTodayAsync(
            friends.map { it.target }
        )

        return friends
    }

    override fun getUserRecentActivity(id: Long, offset: Int, limit: Int): List<ActivityEvent> {
        return request { client ->
            client.get().uri {
                    it.path("users/{userId}/recent_activity").queryParam("offset", offset).queryParam("limit", limit)
                        .build(id)
            }.headers(base::insertHeader).exchangeToBodies<ActivityEvent>()
        }
    }

    override fun getUserKudosu(user: BindUser): KudosuHistory {
        return request { client ->
            client.get().uri("users/{uid}/kudosu").headers { headers ->
                base.insertHeader(headers, user)
            }.exchangeToBody<KudosuHistory>()
        }
    }

    override fun sendPrivateMessage(sender: BindUser, target: Long, message: String): JsonNode {
        val body: Map<String, Any> = mapOf("target_id" to target, "message" to message, "is_action" to false)
        return request { client ->
            client.post().uri("chat/new").headers { headers ->
                base.insertHeader(headers, sender)
            }.body(body).exchangeToBody<JsonNode>()
        }
    }

    override fun acknowledgmentPrivateMessageAlive(user: BindUser, since: Long?): JsonNode {
        return request { client ->
            client.post().uri {
                    it.path("chat/ack").queryParamIfPresent("since", Optional.ofNullable(since)).build()
                }.headers { headers ->
                base.insertHeader(headers, user)
            }.exchangeToBody<JsonNode>()
        }
    }

    override fun getPrivateMessage(sender: BindUser, channel: Long, since: Long): JsonNode {
        return request { client ->
            client.get().uri("chat/channels/{channel}/messages?since={since}", channel, since)
                .headers { headers ->
                    base.insertHeader(headers, sender)
                }.exchangeToBody<JsonNode>()
        }
    }

    override fun applyUserForBeatmapset(beatmapsets: List<Beatmapset>) {
        val userSet = (beatmapsets.flatMap { it.beatmaps.orEmpty() }
            .flatMap { it.mapperIDs } + beatmapsets.map { it.creatorID }).toSet()

        val users = getMicroUsers(userSet).associateBy { it.userID }

        beatmapsets.forEach { set ->
            users[set.creatorID]?.let { set.creatorData = OsuUser(it) }

            set.beatmaps?.forEach { b ->
                users[set.creatorID]?.let { b.user = OsuUser(it) }
            }
        }
    }

    override fun getTeam(teamID: Number, mode: OsuMode?): Team {
        val ruleset = mode?.shortName ?: ""

        val uri = if (ruleset.isEmpty()) {
            "teams/$teamID"
        } else {
            "teams/$teamID/$ruleset"
        }

        return runCatching {
            base.osuApiRestClient
                .get()
                .uri(uri)
                .headers { headers ->
                    base.insertHeader(headers)
                }
                .exchangeToBody<Team>()
        }.onFailure { e ->
            if (e is HttpClientErrorException) {
                throw NoSuchElementException.TeamID(teamID)
            }
        }.getOrThrow()
    }

    override fun getEliteronixDuelRating(userID: Long): ETXDuelRating {
        // eliteronix 是第三方站点，不携带 osu 的 Authorization 头
        val response = request(etxApiRestClient) { client ->
            client.get()
                .uri("https://www.eliteronix.de/elitebotix/api/player-duelrating?u={userID}", userID)
                .exchangeToBody<String>()
        }

        if (response.isBlank() || !response.trimStart().startsWith("{")) {
            throw IllegalStateException("API 返回了错误信息: $response (${userID})")
        }

        return try {
            val node = JacksonUtil.toNode(response).path("duelRating")

            if (node.isMissingNode || node.isNull) {
                throw NoSuchElementException("ETX 结果中未找到 duelRating 字段")
            }

            JacksonUtil.parseObject<ETXDuelRating>(node)!!
        } catch (e: Exception) {
            throw RuntimeException("解析 ETX 失败: ${e.message}", e)
        }
    }

    /**
     * 错误包装
     */
    private fun <T: Any> request(
        client: RestClient = base.osuApiRestClient,
        isBackground: Boolean = false,
        request: (RestClient) -> T
    ): T {
        return try {
            if (isBackground) {
                base.request(isBackground = true, request)
            } else {
                request(client)
            }
        } catch (e: Throwable) {
            val ex = e.findCauseOfType<HttpStatusCodeException>()

            when (ex?.statusCode?.value()) {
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

                else -> if (e !is CancellationException && e !is NetworkException.UserException) {
                    log.error("玩家请求：未定义的错误", e)
                    throw NetworkException.UserException.Undefined(e)
                } else {
                    throw e
                }
            }
        }
    }

    override fun getTopPlays(page: Int, mode: OsuMode): TopPlays? {
        val html = base.osuApiRestClient
            .get().uri("https://osu.ppy.sh/rankings/top-plays/${mode.shortName}?page=${page}#scores").exchangeToBody<String>()

        return parseTopPlays(html)
    }

    override fun getQuickplay(userID: Long, times: Int): Quickplay {
        val rooms = mutableListOf<RoomInfo>()
        var cursor: String? = null
        var count = 0
        var typeGroup = ""

        do {
            val resp = getQuickplay(userID, cursor)

            if (typeGroup.isEmpty()) {
                typeGroup = resp.typeGroup
            }

            rooms.addAll(resp.rooms)

            cursor = resp.cursorString
            count++

        } while (cursor != null && count < times)

        return Quickplay(rooms, typeGroup, null)
    }

    fun getQuickplay(userID: Long, cursorString: String? = null): Quickplay {
        val resp = base.osuApiRestClient
            .get()
            .uri { uriBuilder ->
                uriBuilder.scheme("https")
                    .host("osu.ppy.sh")
                    .replacePath("/users/$userID/ranked-play")
                    .apply {
                        if (!cursorString.isNullOrEmpty()) {
                            queryParam("cursor_string", cursorString)
                        }
                    }
                    .build()
            }
            .headers { headers -> base.insertHeader(headers) }
            .exchangeToBody<Quickplay>()

        return resp
    }

    override fun getQuickplayLeaderboard(page: Int, mode: OsuMode, season: Int): Pair<Int, List<QuickplayLeaderboardItem>> {
        val html = base.osuApiRestClient
            .get().uri("https://osu.ppy.sh/rankings/ranked-play/${mode.shortName}/${season}?page=${page}#scores")
            .exchangeToBody<String>()

        return parseQuickplayLeaderboard(html, page)
    }

    @OptIn(ExperimentalStdlibApi::class) override fun asyncDownloadAvatar(users: List<MicroUser>) {
        val path = Path.of(IMG_BUFFER_PATH)
        if (!Files.isDirectory(path) || !Files.isWritable(path)) return

        val actions = users.map { user ->
            return@map AsyncMethodExecutor.Runnable {
                val url = user.avatarUrl

                if (url.isNullOrBlank()) {
                    log.info("异步下载头像：头像不完整")
                    return@Runnable
                }

                val md = MessageDigest.getInstance("MD5")

                try {
                    md.update(url.toByteArray(Charsets.UTF_8))
                } catch (_: Exception) {
                    log.info("异步下载谱面图片：计算 MD5 失败")
                    return@Runnable
                }

                val hex = md.digest().toHexString()

                if (Files.isRegularFile(path.resolve(hex))) {
                    return@Runnable
                } else {
                    val replacePath = url.replace("https://a.ppy.sh/", "")

                    val image = try {
                        base.osuApiRestClient.get().uri {
                                it.scheme("https").host("a.ppy.sh").replacePath(replacePath).build()
                        }.headers(base::insertHeader).exchangeToBody<ByteArray>()
                    } catch (e: Exception) {
                        log.error("异步下载头像：任务失败\n", e)
                        return@Runnable
                    }

                    try {
                        Files.write(path.resolve(hex), image)
                    } catch (e: IOException) {
                        log.error("异步下载头像：保存失败\n{}", e.message)
                        return@Runnable
                    }
                }
            }
        }

        AsyncMethodExecutor.asyncRunnableExecute(actions)
    }

    @OptIn(ExperimentalStdlibApi::class) override fun asyncDownloadBackground(users: List<MicroUser>) {
        val path = Path.of(IMG_BUFFER_PATH)
        if (Files.isDirectory(path).not() || Files.isWritable(path).not()) return

        val actions = users.map { user ->
            return@map AsyncMethodExecutor.Runnable {
                val url = user.cover?.url ?: user.coverUrl

                if (url.isNullOrBlank()) {
                    log.info("异步下载背景：背景不完整")
                    return@Runnable
                }

                val md = MessageDigest.getInstance("MD5")

                try {
                    md.update(url.toByteArray(Charsets.UTF_8))
                } catch (_: Exception) {
                    log.info("异步下载背景图片：计算 MD5 失败")
                    return@Runnable
                }

                val hex = md.digest().toHexString()

                if (Files.isRegularFile(path.resolve(hex))) {
                    return@Runnable
                } else {
                    val replacePath = url.replace("https://assets.ppy.sh/", "")

                    val image = try {
                        base.osuApiRestClient.get().uri {
                                it.scheme("https").host("assets.ppy.sh").replacePath(replacePath).build()
                        }.headers(base::insertHeader).exchangeToBody<ByteArray>()
                    } catch (e: Exception) {
                        log.error("异步下载背景：任务失败\n", e)
                        return@Runnable
                    }

                    try {
                        Files.write(path.resolve(hex), image)
                    } catch (e: IOException) {
                        log.error("异步下载背景：保存失败\n{}", e.message)
                        return@Runnable
                    }
                }
            }
        }

        AsyncMethodExecutor.asyncRunnableExecute(actions)
    }

    companion object {
        private val log = LoggerFactory.getLogger(UserApiImpl::class.java)

        private val IMG_BUFFER_PATH: String = if (System.getenv("BUFFER_PATH").isNullOrBlank().not()) {
            System.getenv("BUFFER_PATH")
        } else {
            System.getProperty("java.io.tmpdir") + "/n-bot/buffer"
        }
    }
}
