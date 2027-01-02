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
import com.now.nowbot.service.ImageService
import com.now.nowbot.service.MessageService
import com.now.nowbot.service.MessageService.DataValue
import com.now.nowbot.throwable.TipsException
import com.now.nowbot.throwable.botRuntimeException.NoSuchElementException
import com.now.nowbot.throwable.botRuntimeException.UnsupportedOperationException
import com.now.nowbot.util.Instruction
import com.now.nowbot.util.DataUtil
import com.now.nowbot.util.command.ExtractType
import com.now.nowbot.util.command.FLAG_ANY
import com.now.nowbot.util.command.FLAG_MODE
import com.now.nowbot.util.command.REGEX_HYPHEN
import com.now.nowbot.util.command.SymbolHead
import com.now.nowbot.util.command.StripContext
import com.now.nowbot.util.command.extractByClassifier
import com.now.nowbot.util.command.extractBySymbols
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.regex.Matcher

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
    private val imageService: ImageService,
) : MessageService<GroupFilterService.GroupFilterParam> {

    data class GroupFilterParam(
        val mode: OsuMode,
        val groupID: Long,
        val groupName: String,
        val users: List<RecordUser>,
        val userCount: Int,
        val bindCount: Int,
        val unbindCount: Int,
        val filterCount: Int,
        val page: Int,
        val maxPage: Int,
    )

    override fun isHandle(event: MessageEvent, messageText: String): Boolean {
        return Instruction.GROUP_FILTER.matcher(messageText).find()
    }

    override fun beforeHandle(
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
        val groupName = group.name.orEmpty()
        val qqs = getGroupMemberQQs(event, groupID).distinct()
        val binds = bindDao.getAllQQBindUser(qqs)
            .filter { it.uid > 0L }
            .distinctBy { it.qid }
            .ifEmpty {
                throw NoSuchElementException.BindUser(groupID)
            }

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
        ctx.extractBySymbols(SymbolHead.RANGE)

        val users = entries.mapNotNull { (_, key) ->
            cached[key] ?: loaded[key]
        }

        val filtered = users.classify(ctx)
            .sortedByDescending { it.statistics?.pp ?: 0.0 }

        if (filtered.isEmpty()) {
            throw NoSuchElementException.GroupPlayerFiltered(groupID, mode)
        }

        val userCount = qqs.size
        val bindCount = binds.size
        val page = parsePage(ctx)
        val (pagedUsers, currentPage, maxPage) = DataUtil.splitPage(filtered, page, PAGE_SIZE)

        return GroupFilterParam(
            mode = mode,
            groupID = groupID,
            groupName = groupName,
            users = pagedUsers,
            userCount = userCount,
            bindCount = bindCount,
            unbindCount = (userCount - bindCount).coerceAtLeast(0),
            filterCount = filtered.size,
            page = currentPage,
            maxPage = maxPage,
        )
    }

    private fun parsePage(ctx: StripContext): Int {
        val range = ctx[ExtractType.RANGE].lastOrNull() ?: return 1
        val start = range
            .removePrefix("#")
            .removePrefix("＃")
            .trim()
            .split(REGEX_HYPHEN)
            .firstOrNull()
            ?.trim()
            ?.toIntOrNull()
            ?: return 1

        return start.coerceAtLeast(1)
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
        val image = imageService.getPanel(
            mapOf(
                "users" to param.users,
                "group" to mapOf(
                    "group_id" to param.groupID,
                    "group_name" to param.groupName,
                    "user_count" to param.userCount,
                    "bind_count" to param.bindCount,
                    "unbind_count" to param.unbindCount,
                    "filter_count" to param.filterCount,
                ),
                "page" to param.page,
                "max_page" to param.maxPage,
            ),
            "A17",
        )
        event.replyAsync(image)

        return ServiceCallStatistic.builds(
            event,
            userIDs = param.users.map { it.userID },
            modes = listOf(param.mode),
        )
    }

    companion object {
        private val log = LoggerFactory.getLogger(GroupFilterService::class.java)
        private const val PAGE_SIZE = 48
    }
}
