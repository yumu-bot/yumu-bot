package com.now.nowbot.service

import com.now.nowbot.dao.BindDao
import com.now.nowbot.dao.GroupDao
import com.now.nowbot.entity.Bounty
import com.now.nowbot.mapper.BountyCompletionRepository
import com.now.nowbot.mapper.BountyRepository
import com.now.nowbot.model.enums.OsuMode.Companion.orElse
import com.now.nowbot.model.osu.LazerScore
import com.now.nowbot.qq.enums.Role
import com.now.nowbot.qq.onebot.event.GroupMessageEvent
import com.now.nowbot.restrict.RestrictUtils.isSuperAdmin
import com.now.nowbot.service.osuApiService.OsuBeatmapApiService
import com.now.nowbot.service.osuApiService.OsuScoreApiService
import com.now.nowbot.throwable.botRuntimeException.PermissionException
import com.now.nowbot.util.JacksonUtil
import com.now.nowbot.util.score.ScoreExpressionEngine
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException
import java.time.format.ResolverStyle
import java.util.*
import com.now.nowbot.throwable.botRuntimeException.IllegalArgumentException as InputError

@Service
class BountyChallengeService(
    private val bounties: BountyRepository,
    private val completions: BountyCompletionRepository,
    private val bindDao: BindDao,
    private val groupDao: GroupDao,
    private val beatmapApiService: OsuBeatmapApiService,
    private val scoreApiService: OsuScoreApiService,
) {
    fun publish(event: GroupMessageEvent, beatmapID: Long, lines: List<String>): Bounty {
        val role = event.sender.role
        if (!event.isSuperAdmin() && role != Role.OWNER && role != Role.ADMIN) {
            throw PermissionException.DeniedException.BelowGroupAdministrator()
        }

        val fields = parseFields(lines)
        val limit = fields["名额"]?.takeIf { it.isNotBlank() }?.let {
            it.toIntOrNull()?.takeIf { n -> n > 0 } ?: throw InputError("名额必须是正整数, 留空表示不限人数.")
        }
        val condition = fields["条件"]?.takeIf { it.isNotBlank() } ?: throw InputError("请填写悬赏条件.")
        val expiry = fields["截止"]?.takeIf { it.isNotBlank() } ?: throw InputError("请填写截止时间, 最长 30 天.")
        val compiled = try {
            ScoreExpressionEngine.compileToBytes(condition)
        } catch (e: Exception) {
            throw InputError("悬赏条件编译失败: ${e.message.orEmpty().take(500)}")
        }
        val beatmap = beatmapApiService.getBeatmap(beatmapID)
        if (beatmap.beatmapID != beatmapID) throw InputError("未找到谱面 $beatmapID.")
        val now = OffsetDateTime.now(OFFSET)
        return bounties.save(
            Bounty(
                groupID = event.group.contactID,
                creatorQQ = event.sender.contactID,
                beatmapID = beatmapID,
                title = fields["标题"].orEmpty().ifBlank { beatmap.previewName.ifBlank { "BID $beatmapID" } },
                reward = fields["奖励"]?.takeIf { it.isNotBlank() },
                expression = condition,
                compiledExpression = compiled,
                maxWinners = limit,
                createdAt = now,
                expiresAt = deadline(expiry, now),
            )
        )
    }

    private fun parseFields(lines: List<String>): Map<String, String> {
        val fields = linkedMapOf<String, String>()
        for (line in lines.map { it.trim() }.filter { it.isNotEmpty() }) {
            val colon = line.indexOfAny(charArrayOf(':', '\uFF1A'))
            val key = if (colon > 0) line.take(colon).trim() else ""
            if (key in FIELDS) {
                if (fields.put(key, line.substring(colon + 1).trim()) != null) throw InputError("重复填写了 $key.")
            } else if (fields.keys.lastOrNull() == "条件") {
                fields["条件"] = fields.getValue("条件") + "\n" + line
            } else {
                throw InputError("无法识别: ${line.take(60)}. 请发送 !by template 获取模板.")
            }
        }
        return fields
    }

    private fun deadline(value: String, now: OffsetDateTime): OffsetDateTime {
        val amount = value.dropLast(1).toIntOrNull()?.toLong()
        val end = when {
            amount != null && value.endsWith('h', true) -> now.plusHours(amount)
            amount != null && value.endsWith('d', true) -> now.plusDays(amount)
            else -> try {
                LocalDateTime.parse(value, DEADLINE).atOffset(OFFSET)
            } catch (_: DateTimeParseException) {
                throw InputError("截止时间请填写 12h, 7d 或 yyyy-MM-dd HH:mm (UTC+8).")
            }
        }
        if (!end.isAfter(now) || end.isAfter(now.plusDays(30))) throw InputError("截止时间必须晚于当前时间且不超过 30 天.")
        return end
    }

    fun check(event: GroupMessageEvent, id: Long?, scoreID: Long? = null): String {
        val groupID = event.group.contactID
        val qq = event.sender.contactID
        val user = bindDao.getBindFromQQ(qq, isMyself = true)
        val available = bounties.eligible(groupID, id, qq, user.userID)
        if (available.isEmpty()) return "没有可参与的悬赏. 已结束, 已完成或被限制参与的悬赏不会检查."

        val kicked = completions.kicked(groupID, available.map { it.id }, user.userID)
            .mapTo(hashSetOf()) { it.bountyID to it.scoreID }
        val mode = groupDao.getGroupMode(event).orElse(user.mode)
        val scores = if (scoreID == null) {
            scoreApiService.getRecentScore(user.userID, mode, 0, 100)
        } else {
            if (id != null && (id to scoreID) in kicked) return "这条成绩已被移出该悬赏, 无法再次提交."
            val score = scoreApiService.getScore(scoreID)
            if (score.scoreID != scoreID || score.userID != user.userID) return "只能提交自己绑定账号的成绩."
            if (mode.isNotDefault && score.mode.safeModeValue != mode.safeModeValue) return "当前检查模式为 ${mode.fullName}."
            listOf(score)
        }

        if (bindDao.getBindFromQQOrNull(qq)?.userID != user.userID) return "绑定已变化, 请重新检查."
        val now = OffsetDateTime.now()
        val byMap = scores.filter {
            it.userID == user.userID && it.scoreID > 0 && !it.endedTime.isAfter(now) &&
                    (mode.isDefault || it.mode.safeModeValue == mode.safeModeValue)
        }.onEach {
            if (it.user.userID == 0L) it.user.userID = user.userID
            if (it.user.username.isBlank()) it.user.username = user.username
        }
            .sortedWith(compareBy({ it.endedTime.toInstant() }, { it.scoreID }))
            .groupBy { it.beatmapID }
        val results = mutableListOf<String>()
        for (bounty in available) {
            if (!bounty.expiresAt.isAfter(now)) continue
            val candidates = byMap[bounty.beatmapID]?.filter {
                !it.endedTime.isBefore(bounty.createdAt) && it.endedTime.isBefore(bounty.expiresAt) &&
                        (bounty.id to it.scoreID) !in kicked
            }.orEmpty()
            if (candidates.isEmpty()) continue

            val matched = try {
                firstMatch(bounty, candidates)
            } catch (e: Exception) {
                log.warn("悬赏 #{} 判定失败", bounty.id, e)
                results.add("#${bounty.id} 条件执行失败, 请联系发布者.")
                continue
            } ?: continue

            val receipt = completions.register(
                groupID, bounty.id, matched.beatmapID, qq, user.userID, matched.user.username,
                matched.scoreID, matched.endedTime, snapshot(matched),
            )
            results.add(
                if (receipt == null) {
                    "#${bounty.id} 未登记, 请重新查看悬赏状态."
                } else {
                    "完成 #${bounty.id} ${bounty.title}\n凭证 BT-${bounty.id}-$receipt | !by proof ${bounty.id}"
                }
            )
        }
        return results.joinToString("\n").ifEmpty {
            if (scoreID != null) "该成绩的 BID, 结束时间或表现不符合悬赏要求."
            else "已检查 ${scores.size} 条最近成绩, 未找到符合 ${available.size} 个悬赏的成绩."
        }
    }

    private fun firstMatch(bounty: Bounty, candidates: List<LazerScore>): LazerScore? {
        val program = ScoreExpressionEngine.restore(bounty.compiledExpression)
        var failure: Exception? = null
        for (score in candidates) {
            try {
                if (program.evaluate(score)) return score
            } catch (e: Exception) {
                failure = e
            }
        }
        failure?.let { throw it }
        return null
    }

    private fun snapshot(score: LazerScore): String {
        val mods = score.mods.joinToString("") { it.acronym }.ifEmpty { "NM" }
        val summary = "%s %s %s | %.2f%% | %dx | %.2f PP".format(
            Locale.ROOT, score.mode.fullName, mods, score.rank, score.accuracy * 100, score.maxCombo, score.pp
        )
        return JacksonUtil.mapper.writeValueAsString(mapOf("summary" to summary, "score" to score))
    }

    private companion object {
        val log = LoggerFactory.getLogger(BountyChallengeService::class.java)
        val FIELDS = setOf("标题", "奖励", "名额", "截止", "条件")
        val OFFSET: ZoneOffset = ZoneOffset.ofHours(8)
        val DEADLINE: DateTimeFormatter =
            DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm[:ss]").withResolverStyle(ResolverStyle.STRICT)
    }
}
