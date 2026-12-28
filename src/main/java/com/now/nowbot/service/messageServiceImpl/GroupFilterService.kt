package com.now.nowbot.service.messageServiceImpl

import com.mikuac.shiro.core.BotContainer
import com.now.nowbot.cache.RecordUserCacheProvider
import com.now.nowbot.cache.RecordUserCacheProvider.Key
import com.now.nowbot.dao.BindDao
import com.now.nowbot.dao.GroupDao
import com.now.nowbot.dao.OsuUserInfoDao
import com.now.nowbot.entity.ServiceCallStatistic
import com.now.nowbot.model.enums.OsuMode
import com.now.nowbot.model.enums.OsuMode.Companion.orElse
import com.now.nowbot.model.enums.OsuMode.Companion.toOsuMode
import com.now.nowbot.model.filter.MicroUserClassifier
import com.now.nowbot.model.filter.MicroUserClassifier.Companion.classify
import com.now.nowbot.model.osu.RecordUser
import com.now.nowbot.qq.contact.Group
import com.now.nowbot.qq.event.MessageEvent
import com.now.nowbot.service.MessageService
import com.now.nowbot.service.MessageService.DataValue
import com.now.nowbot.throwable.TipsException
import com.now.nowbot.throwable.botRuntimeException.UnsupportedOperationException
import com.now.nowbot.util.Instruction
import com.now.nowbot.util.command.FLAG_ANY
import com.now.nowbot.util.command.FLAG_MODE
import com.now.nowbot.util.command.StripContext
import com.now.nowbot.util.command.extractByClassifier
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.regex.Matcher
import kotlin.math.roundToLong

/**
 * 群内绑定玩家筛选。
 *
 * 目前只负责获取、筛选、排序并缓存玩家数据，绘图面板部分暂未接入。
 */
@Service("GROUP_FILTER")
class GroupFilterService(
    private val botContainer: BotContainer,
    private val bindDao: BindDao,
    private val groupDao: GroupDao,
    private val infoDao: OsuUserInfoDao,
    private val recordUserCacheProvider: RecordUserCacheProvider,
) : MessageService<GroupFilterService.GroupFilterParam> {

    data class GroupFilterParam(
        val mode: OsuMode,
        val groupID: Long,
        val users: List<RecordUser>,
    )

    override fun isHandle(
        event: MessageEvent,
        messageText: String,
        data: DataValue<GroupFilterParam>,
    ): Boolean {
        val matcher = Instruction.GROUP_FILTER.matcher(messageText)
        if (!matcher.find()) return false

        data.value = getParam(event, matcher)
        return true
    }

    private fun getParam(event: MessageEvent, matcher: Matcher): GroupFilterParam {
        val group = event.subject as? Group
            ?: throw UnsupportedOperationException.NotGroup()

        val mode = matcher.group(FLAG_MODE).toOsuMode()
            .orElse(groupDao.getGroupMode(event))
            .orElse(OsuMode.OSU)

        val groupID = group.contactID
        val qqs = getGroupMemberQQs(event, groupID)
        val binds = bindDao.getAllQQBindUser(qqs)
            .filter { it.uid > 0L }
            .distinctBy { it.qid }

        val today = LocalDate.now(ZoneOffset.UTC)
        val entries = binds.map { bind ->
            bind to Key(bind.qid, bind.uid, mode, today)
        }
        val cached = recordUserCacheProvider.getAllPresent(entries.map { it.second })

        val missingUserIDs = entries
            .filter { (_, key) -> key !in cached }
            .map { it.first.uid }
            .distinct()

        val loaded: Map<Key, RecordUser> = if (missingUserIDs.isEmpty()) {
            emptyMap()
        } else {
            val records = infoDao.getTargetRecordUsers(missingUserIDs, mode, today)
                .associateBy { it.userID }

            entries
                .filter { (_, key) -> key !in cached }
                .associate { (bind, key) ->
                    val record = records[bind.uid] ?: RecordUser(userID = bind.uid)
                    key to record.copy(qq = bind.qid, username = bind.name.orEmpty())
                }
                .also { recordUserCacheProvider.putAll(it) }
        }

        val ctx = StripContext(matcher.group(FLAG_ANY) ?: "")
        ctx.extractByClassifier<MicroUserClassifier>()

        val users = entries.mapNotNull { (_, key) ->
            cached[key] ?: loaded[key]
        }

        val filtered = users.classify(ctx)
            .sortedByDescending { it.statistics?.pp ?: 0.0 }

        return GroupFilterParam(mode, groupID, filtered)
    }

    private fun getGroupMemberQQs(event: MessageEvent, groupID: Long): List<Long> {
        val botID = event.bot?.botID
            ?: run {
                log.warn("群内筛选：机器人为空。")
                throw TipsException("群内筛选：机器人为空，无法获取群成员。")
            }

        val bot = botContainer.robots[botID]
            ?: run {
                log.warn("群内筛选：机器人 {} 不存在。", botID)
                throw TipsException("群内筛选：机器人不在线，无法获取群成员。")
            }

        val members = try {
            bot.getGroupMemberList(groupID, false)?.data
        } catch (e: Exception) {
            log.warn("群内筛选：机器人 {} 获取群聊 {} 成员失败。", bot.selfId, groupID, e)
            null
        } ?: throw TipsException("群内筛选：获取群成员失败。")

        val qqs = members.mapNotNull { it.userId }
        if (qqs.isEmpty()) {
            log.warn("群内筛选：机器人 {} 获取群聊 {} 成员为空。", bot.selfId, groupID)
            throw TipsException("群内筛选：群成员列表为空。")
        }

        return qqs
    }

    override fun handleMessage(
        event: MessageEvent,
        param: GroupFilterParam,
    ): ServiceCallStatistic? {
        // TODO 后续接入绘图面板，这里先以文字形式返回筛选结果。
        if (param.users.isEmpty()) {
            event.replyAsync("群内筛选：没有符合条件的玩家。")
        } else {
            val text = buildString {
                append("群内筛选：共 ${param.users.size} 名玩家（模式：${param.mode.fullName}）")
                param.users.take(20).forEachIndexed { index, user ->
                    val pp = user.statistics?.pp?.roundToLong() ?: 0L
                    append("\n${index + 1}. ${user.username} (uid=${user.userID}, qq=${user.qq}) - ${pp}pp")
                }
                if (param.users.size > 20) append("\n……")
            }
            event.replyAsync(text)
        }

        return ServiceCallStatistic.builds(
            event,
            userIDs = param.users.map { it.userID },
            modes = listOf(param.mode),
        )
    }

    companion object {
        private val log = LoggerFactory.getLogger(GroupFilterService::class.java)
    }
}
