package com.now.nowbot.service.osuApiService

import tools.jackson.databind.JsonNode
import com.google.errorprone.annotations.CanIgnoreReturnValue
import com.now.nowbot.entity.Team
import com.now.nowbot.model.BindUser
import com.now.nowbot.model.calculate.ETXDuelRating
import com.now.nowbot.model.enums.OsuMode
import com.now.nowbot.model.osu.*
import com.now.nowbot.service.web.Quickplay
import com.now.nowbot.service.web.QuickplayLeaderboardItem
import com.now.nowbot.service.web.TopPlays
import com.now.nowbot.throwable.botRuntimeException.BindException
import com.now.nowbot.throwable.botRuntimeException.NoSuchElementException
import org.springframework.web.client.HttpClientErrorException

interface OsuUserApiService {
    fun getAvatarByte(user: OsuUser): ByteArray

    fun isPlayerExist(name: String): Boolean

    @Throws(HttpClientErrorException::class)
    fun getOauthUrl(state: String): String {
        return getOauthUrl(state, false)
    }

    @Throws(HttpClientErrorException::class)
    fun getOauthUrl(state: String, full: Boolean): String

    @Throws(BindException::class)
    fun refreshUserTokenInstant(user: BindUser?, isMyself: Boolean = false): BindUser

    @CanIgnoreReturnValue
    fun getUserTokenOrBotToken(user: BindUser): String?

    /**
     * 实时检查当前机器是否有可用的机器人全局令牌。
     */
    fun isBotTokenAvailable(): Boolean

    fun syncUserToken(user: BindUser, isFirstTime: Boolean): String?

    fun applyBindUserDetails(user: BindUser)

    @Throws(HttpClientErrorException::class)
    fun getOsuUser(bindUser: BindUser, mode: OsuMode): OsuUser

    @Throws(HttpClientErrorException::class)
    fun getOsuUser(name: String, mode: OsuMode): OsuUser

    @Throws(HttpClientErrorException::class)
    fun getOsuUser(id: Long, mode: OsuMode): OsuUser

    /**
     * 使用 [tokenOwner] 的 OAuth 令牌查询目标玩家。
     *
     * 响应里的 `current_user_attributes` 会以 [tokenOwner] 的视角返回，例如
     * `has_blocked` 表示目标玩家是否屏蔽了 [tokenOwner]。
     */
    @Throws(HttpClientErrorException::class)
    fun getOsuUserWithToken(tokenOwner: BindUser, id: Long, mode: OsuMode): OsuUser

    /**
     * 使用 [tokenOwner] 的 OAuth 令牌按玩家名查询目标玩家。
     */
    @Throws(HttpClientErrorException::class)
    fun getOsuUserWithToken(tokenOwner: BindUser, name: String, mode: OsuMode): OsuUser

    @Throws(HttpClientErrorException::class)
    fun getOsuUser(user: BindUser): OsuUser {
        return getOsuUser(user, user.mode)
    }

    @Throws(HttpClientErrorException::class)
    fun getOsuUser(name: String): OsuUser {
        return getOsuUser(name, OsuMode.DEFAULT)
    }

    @Throws(HttpClientErrorException::class)
    fun getOsuUser(id: Long): OsuUser {
        return getOsuUser(id, OsuMode.DEFAULT)
    }

    fun getOsuUsers(ids: List<Long>, mode: OsuMode, batchSize: Int = 90, latencyMillis: Long = 60000): List<OsuUser>

    fun getOsuID(name: String): Long

    /**
     * 批量获取用户信息
     *
     * @param users 单次请求量无限制
     * @param isVariant 是否需要额外的四模式信息
     */
    fun <T : Number> getMicroUsers(
        users: Collection<T>,
        isVariant: Boolean = false,
        isBackground: Boolean = false,
        isAsyncSave: Boolean = true
    ): List<MicroUser>

    fun getMicroOsuUser(userID: Long, mode: OsuMode): OsuUser {
        return getMicroOsuUserOrNull(userID, mode) ?: throw NoSuchElementException.Player(userID.toString())
    }

    fun getMicroOsuUserOrNull(userID: Long, mode: OsuMode): OsuUser? {
        return getMicroUsers(listOf(userID), isVariant = true, isBackground = false, isAsyncSave = true).firstOrNull()?.toOsuUser(mode)
    }

    fun getFriendList(user: BindUser): List<LazerFriend>

    fun getUserRecentActivity(id: Long, offset: Int = 0, limit: Int = 100): List<ActivityEvent>

    fun getUserKudosu(user: BindUser): KudosuHistory

    fun sendPrivateMessage(sender: BindUser, target: Long, message: String): JsonNode

    fun acknowledgmentPrivateMessageAlive(user: BindUser, since: Long?): JsonNode

    fun acknowledgmentPrivateMessageAlive(user: BindUser): JsonNode {
        return acknowledgmentPrivateMessageAlive(user, null)
    }

    fun getPrivateMessage(sender: BindUser, channel: Long, since: Long): JsonNode

    fun applyUserForBeatmapset(beatmapsets: List<Beatmapset>)

    fun asyncDownloadAvatar(users: List<MicroUser>)

    fun asyncDownloadAvatarFromBeatmapsets(beatmapsets: List<Beatmapset>) {
        val set = beatmapsets.flatMap { it.beatmaps.orEmpty() }.mapNotNull { it.user }.toSet()

        asyncDownloadAvatar(set.map { o -> MicroUser().apply { this.avatarUrl = o.avatarUrl } })
    }

    fun asyncDownloadBackground(users: List<MicroUser>)

    fun getTeam(teamID: Number, mode: OsuMode? = OsuMode.DEFAULT): Team

    /**
     * @param page 最大 10 页，最小 1 页
     */
    fun getTopPlays(page: Int = 1, mode: OsuMode = OsuMode.OSU): TopPlays?

    fun getQuickplay(userID: Long, times: Int = 10): Quickplay

    fun getQuickplayLeaderboard(page: Int = 1, mode: OsuMode = OsuMode.OSU, season: Int = 38): Pair<Int, List<QuickplayLeaderboardItem>>

    fun getEliteronixDuelRating(userID: Long): ETXDuelRating
}
