package com.now.nowbot.service.messageServiceImpl

import com.now.nowbot.entity.Bounty
import com.now.nowbot.entity.BountyCompletion
import com.now.nowbot.entity.ServiceCallStatistic
import com.now.nowbot.mapper.BountyCompletionRepository
import com.now.nowbot.mapper.BountyRepository
import com.now.nowbot.qq.event.MessageEvent
import com.now.nowbot.qq.message.MessageChain
import com.now.nowbot.qq.onebot.event.GroupMessageEvent
import com.now.nowbot.restrict.RestrictUtils.isSuperAdmin
import com.now.nowbot.service.BountyChallengeService
import com.now.nowbot.service.MessageService
import com.now.nowbot.service.ScoreTranslationService
import com.now.nowbot.throwable.botRuntimeException.PermissionException
import com.now.nowbot.util.Instruction
import com.now.nowbot.util.JacksonUtil
import com.now.nowbot.util.command.FLAG_ANY
import com.now.nowbot.util.command.REGEX_SPACE_MORE
import org.springframework.data.domain.PageRequest
import org.springframework.data.domain.Slice
import org.springframework.stereotype.Service
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import com.now.nowbot.throwable.botRuntimeException.IllegalArgumentException as InputError

@Service("BOUNTY")
class BountyService(
    private val challenge: BountyChallengeService,
    private val translation: ScoreTranslationService,
    private val bounties: BountyRepository,
    private val completions: BountyCompletionRepository,
) : MessageService<String> {
    override fun isHandle(event: MessageEvent, messageText: String): Boolean {
        return event is GroupMessageEvent && Instruction.BOUNTY.matcher(messageText).find()
    }

    override fun beforeHandle(event: MessageEvent, messageText: String, data: MessageService.DataValue<String>): Boolean {
        if (event !is GroupMessageEvent) return false
        val matcher = Instruction.BOUNTY.matcher(messageText)
        if (!matcher.find()) return false
        data.value = matcher.group(FLAG_ANY).orEmpty().trim()
        return true
    }

    override fun handleMessage(event: MessageEvent, param: String): ServiceCallStatistic? {
        if (event !is GroupMessageEvent) return null
        event.replyAsync(execute(event, param))
        return ServiceCallStatistic.build(event)
    }

    private fun execute(event: GroupMessageEvent, param: String): String {
        val lines = param.lines()
        val tokens = lines.first().trim().split(REGEX_SPACE_MORE)
        val action = tokens.first().lowercase()
        if (action == "trans") return translation.translate(param.drop(action.length).trimStart())
        if (action != "add" && lines.size > 1) return HELP
        val args = tokens.drop(1).map { it.toLongOrNull()?.takeIf { n -> n > 0 } ?: return HELP }
        val count = when (action) {
            "list", "history", "template", "check", "me" -> 0..1
            "add", "proof", "cancel" -> 1..1
            "result" -> 1..2
            "submit", "kick", "unban" -> 2..2
            else -> 0..0
        }
        if (args.size !in count) return HELP

        val groupID = event.group.contactID
        val qq = event.sender.contactID
        return when (action) {
            "", "list", "history" -> board(groupID, action == "history", page(args.firstOrNull()))
            "template" -> template(args.firstOrNull())
            "add" -> "发布成功.\n" + challenge.publish(event, args[0], lines.drop(1)).detail()
            "check" -> challenge.check(event, args.firstOrNull())
            "submit" -> challenge.check(event, args[0], args[1])
            "me" -> completions.mine(groupID, qq, page(args.firstOrNull())).render("我的完成记录", "me") { _, c ->
                "#${c.bounty.id} ${c.bounty.title} | ${c.scoreTime.display()}\n${c.receipt} | !by proof ${c.bounty.id}"
            }

            "proof" -> proof(groupID, args[0], qq)
            "result", "cancel", "kick", "unban" -> manage(event, action, args)
            else -> action.toLongOrNull()?.takeIf { it > 0 }?.let { find(groupID, it).detail() } ?: HELP
        }
    }

    private fun find(groupID: Long, id: Long) = bounties.findByGroupIDAndId(groupID, id)
        ?: throw InputError("本群没有悬赏 #$id.")

    private fun manage(event: GroupMessageEvent, action: String, args: List<Long>): String {
        val groupID = event.group.contactID
        val id = args[0]
        val bounty = find(groupID, id)
        if (bounty.creatorQQ != event.sender.contactID && !event.isSuperAdmin()) {
            throw PermissionException("只有悬赏发布者或 Bot 管理员可以执行此操作.")
        }

        return when (action) {
            "result" -> results(event, bounty, page(args.getOrNull(1)))
            "cancel" -> if (bounties.cancel(groupID, id) == 1) "已取消悬赏 #$id." else "该悬赏已结束."
            "kick" -> {
                if (completions.kick(groupID, id, args[1]) == 0) return "该悬赏没有这条有效成绩."
                val updated = find(groupID, id)
                "已移除成绩 ${args[1]} 并限制其 QQ 参与悬赏 #$id.\n${updated.progress()}\n解除 QQ 限制: !by unban $id <QQ>"
            }

            "unban" -> if (completions.unban(groupID, id, args[1]) > 0) {
                "已解除该 QQ 在悬赏 #$id 的限制. 被移除的成绩仍不可使用."
            } else "该 QQ 未被此悬赏限制."

            else -> HELP
        }
    }

    private fun results(event: GroupMessageEvent, bounty: Bounty, page: PageRequest): String {
        val records = completions.results(bounty.groupID, bounty.id, page)
        if (!records.hasContent()) return "本页暂无完成记录."
        val text =
            records.render("#${bounty.id} ${bounty.title} | ${bounty.progress()}", "result ${bounty.id}") { rank, c ->
                val state = when {
                    c.kickedAt == null -> "$rank."
                    c.qqBanned -> "[已移除, QQ 已限制]"
                    else -> "[已移除]"
                }
                "$state ${c.username} (UID ${c.userID}) | QQ ${c.qq}\n${c.summary}\n${c.scoreTime.display()} | Score ID ${c.scoreID} | ${c.receipt}"
            }
        val sent = event.sender.sendMessage(MessageChain(text))
        return if (sent.getTarget() != null) "已私发悬赏 #${bounty.id} 的登记名单." else "私发失败, 请先添加 Bot 好友后重试."
    }

    private fun board(groupID: Long, history: Boolean, page: PageRequest): String {
        val items = if (history) bounties.history(groupID, page) else bounties.active(groupID, page)
        val title = if (history) "本群历史悬赏" else "本群有效悬赏"
        return items.render(title, if (history) "history" else "list") { _, b ->
            "#${b.id} ${b.title.take(80)} | BID ${b.beatmapID}\n${b.progress()} | 截止 ${b.expiresAt.display()}"
        } + "\n详情: !by <编号> | 检查: !by check | 帮助: !by help"
    }

    private fun Bounty.progress(): String {
        val state = when {
            cancelledAt != null -> "已取消"
            !expiresAt.isAfter(OffsetDateTime.now()) -> "已截止"
            maxWinners?.let { winnerCount >= it } == true -> "已满员"
            else -> "进行中"
        }
        val quota = maxWinners?.let { "$winnerCount/$it 人" } ?: "已完成 $winnerCount 人, 不限名额"
        return "$state | $quota"
    }

    private fun Bounty.detail(): String = buildString {
        appendLine("悬赏 #$id $title")
        appendLine("https://osu.ppy.sh/b/$beatmapID")
        appendLine("条件: $expression")
        reward?.let { appendLine("奖励: $it") }
        appendLine(progress())
        append("截止: ${expiresAt.display()} (UTC+8)")
    }

    private val BountyCompletion.receipt: String get() = "BT-${bounty.id}-$id"
    private val BountyCompletion.summary: String get() = JacksonUtil.parseString(scoreSnapshot, "summary").orEmpty()

    private fun proof(groupID: Long, id: Long, qq: Long): String {
        val c = completions.proof(groupID, id, qq) ?: return "你在本群没有该悬赏的有效凭证."
        val rank = completions.position(groupID, id, c.scoreTime, c.id)
        return buildString {
            appendLine("悬赏凭证 ${c.receipt}")
            appendLine("#$id ${c.bounty.title} | BID ${c.bounty.beatmapID}")
            appendLine("${c.username} (UID ${c.userID}) | 当前第 $rank 名")
            appendLine(c.summary)
            appendLine("成绩: ${c.scoreTime.display()} (UTC+8)")
            appendLine("登记: ${c.submittedAt.display()} (UTC+8)")
            append("https://osu.ppy.sh/scores/${c.scoreID}")
        }
    }

    private fun page(number: Long?): PageRequest {
        val n = number ?: 1
        if (n > Int.MAX_VALUE / 10) throw InputError("页码过大.")
        return PageRequest.of(n.toInt() - 1, 10)
    }

    private fun <T : Any> Slice<T>.render(title: String, command: String, line: (Int, T) -> String): String =
        buildString {
            append("$title | 第 ${number + 1} 页")
            if (!hasContent()) append("\n暂无记录.")
            content.forEachIndexed { i, entry -> append("\n" + line(number * size + i + 1, entry)) }
            if (hasNext()) append("\n下一页: !by $command ${number + 2}")
        }

    private fun OffsetDateTime.display(): String = TIME.format(this)

    private fun template(beatmapID: Long?) = """
        !by add ${beatmapID ?: "<BID>"}
        标题:
        奖励:
        名额:
        截止: 7d
        条件: s.passed && s.acc >= 0.98
    """.trimIndent()

    private companion object {
        val TIME: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss").withZone(ZoneOffset.ofHours(8))
        val HELP = """
            !by | !by <编号> | !by history
            !by template [BID] 生成发布模板, 名额留空不限, 截止最长 30 天
            !by trans <成绩条件> 将自然语言转换为 CEL 表达式
            !by check [编号] 检查最近 100 条成绩
            !by submit <编号> <Score ID> 补交成绩
            !by me | !by proof <编号> 查看记录和凭证
            !by result <编号> 私发名单 | !by cancel <编号> 取消
            !by kick <编号> <Score ID> 移除成绩并限制 QQ
            !by unban <编号> <QQ> 解除 QQ 限制
        """.trimIndent()
    }
}
