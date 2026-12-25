package com.now.nowbot.service

import com.mikuac.shiro.core.Bot
import com.mikuac.shiro.core.BotContainer
import com.now.nowbot.config.NewbieConfig
import com.now.nowbot.dao.BindDao
import com.now.nowbot.dao.NewbieDao
import com.now.nowbot.dao.OsuUserInfoDao
import com.now.nowbot.model.enums.OsuMode
import com.now.nowbot.model.osu.LazerMod.Companion.isNotAffectStarRating
import com.now.nowbot.model.osu.LazerScore
import com.now.nowbot.qq.event.MessageEvent
import com.now.nowbot.qq.message.MessageChain
import com.now.nowbot.qq.message.TextMessage
import com.now.nowbot.qq.onebot.contact.Group
import com.now.nowbot.restrict.RestrictUtils.isGroupAdmin
import com.now.nowbot.service.osuApiService.OsuBeatmapApiService
import com.now.nowbot.util.ContextUtil
import org.slf4j.Logger
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import java.text.DecimalFormat
import kotlin.math.min
import kotlin.math.roundToLong
import kotlin.time.Duration
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

@Service("NEWBIE_RESTRICT")
class NewbieRestrictService(
    private val beatmapApiService: OsuBeatmapApiService,
    private val bindDao: BindDao,
    private val newbieDao: NewbieDao,
    private val osuUserInfoDao: OsuUserInfoDao,
    private val botContainer: BotContainer,
    config: NewbieConfig,
) {
    // 新人群、杀手群、执行机器人
    private val newbieGroupID = config.newbieGroup
    private val killerGroupID = config.killerGroup
    private val executorBotID = config.hydrantBot

    // 赦免图：No title，竹取飞翔，C type
    private val remitBIDs = config.remitBIDs.toSet()

    var lastTime = TimeSource.Monotonic.markNow()

    data class NewbieFilterResult(
        val scores: Map<Int, LazerScore>,
        val filteredCount: Int,
    )

    fun checkAsync(event: MessageEvent, score: LazerScore) {
        if (preCheck(event)) return
        try {
            check(event, score)
        } catch (e: Exception) {
            log.error("新人群超星禁言：发生错误：${e.message}", e)
        }
    }

    fun checkAsync(event: MessageEvent, scores: List<LazerScore>) {
        if (preCheck(event)) return
        try {
            findMaxScore(scores)?.let { check(event, it) }
        } catch (e: Throwable) {
            log.error("新人群超星禁言：发生错误：${e.message}", e)
        }
    }

    fun checkAsync(event: MessageEvent, scoreMap: Map<*, LazerScore>) {
        if (preCheck(event)) return
        try {
            findMaxScore(scoreMap.values)?.let { check(event, it) }
        } catch (e: Throwable) {
            log.error("新人群超星禁言：发生错误：${e.message}", e)
        }
    }

    /**
     * 新人群内的多成绩查询只展示未超星的成绩。
     * 不在新人群时原样返回。
     */
    fun filterForNewbieGroup(event: MessageEvent, scores: Map<Int, LazerScore>): NewbieFilterResult {
        if (!isNewbieGroup(event)) return NewbieFilterResult(scores, 0)
        val filtered = scores.filterValues { score ->
            score.beatmap.starRating < STAR_BOUNDARY ||
                (remitBIDs.contains(score.beatmapID) && score.mods.isNotAffectStarRating())
        }
        return NewbieFilterResult(filtered, scores.size - filtered.size)
    }

    fun appendNewbieFilteredTip(message: MessageChain, filteredCount: Int): MessageChain {
        if (filteredCount > 0) {
            message.addMessage(TextMessage("\n由于新人群超星限制，已过滤 $filteredCount 条成绩。"))
        }
        return message
    }

    fun isNewbieGroup(event: MessageEvent): Boolean = !preCheck(event)

    private fun preCheck(event: MessageEvent): Boolean {
        return event.subject.contactID != newbieGroupID || event.subject !is Group
    }

    private fun findMaxScore(scores: Iterable<LazerScore>): LazerScore? {
        var maxScore: LazerScore? = null
        var maxRating = Double.NEGATIVE_INFINITY

        for (score in scores) {
            // 过滤：先做 hash 查找，再做扩展函数调用（短路顺序可调整）
            if (score.beatmapID in remitBIDs && score.mods.isNotAffectStarRating()) {
                continue
            }

            val rating = score.beatmap.starRating
            if (rating > maxRating) {
                maxRating = rating
                maxScore = score
            }
        }
        return maxScore
    }

    /**
     * 粗略认为 3000 pp 以内都是主群成员, 不然还的挑 bot 查询
     */
    private fun isNewbiePlayer(score: LazerScore): Boolean {
        val uid = score.user.userID
        return osuUserInfoDao.getPlayerLastPP(uid, OsuMode.OSU)?.let { it <= 3000f } ?: false
    }

    private fun check(event: MessageEvent, score: LazerScore) {
        val isInNewbiePlayer = isNewbiePlayer(score)

        val beatmap = beatmapApiService.getBeatmap(score.beatmapID)
        beatmapApiService.applyBeatmapExtend(score, beatmap)

        val sr = score.beatmap.starRating
        val silence = getSilence(sr)
        if (silence <= Duration.ZERO) return

        val criminal = event.sender


        val t = newbieDao.getRestricted(criminal.contactID)
        val count = t.size
        val duration = getTime(t.sumOf { it.duration ?: 0L }.milliseconds)

        if (t.isEmpty() && !isInNewbiePlayer) run {
            // 对第一次且查的是群外的人, 进行一次扣球豁免

            val before = lastTime
            lastTime = TimeSource.Monotonic.markNow()
            if (lastTime - before < 30.seconds) {
                // 小于 30 秒直接扣球, 看到警告了还犯属于不可饶恕, 不进行豁免
                return@run
            }

            try {
                newbieDao.saveRestricted(
                    criminal.contactID, sr, System.currentTimeMillis(),
                    min(silence.inWholeMilliseconds, 7.days.inWholeMilliseconds)
                )
            } catch (_: Exception) {
                // ignore
            }
            val killerTip = """
                检测到 ${criminal.name}  超星。
                鉴于是第一次, 警告并进行豁免处理!
                """.trimIndent()
            val executorBot = runCatching {
                botContainer.robots[executorBotID]
            }.getOrNull()

            val isReportable = runCatching {
                executorBot?.groupList?.data?.any { it.groupId == killerGroupID }
            }.getOrNull() == true
            val playerTip = MessageChain.builder()
                .addAt(event.sender.contactID)
                .addText("本次查询已经超星, 本群内严禁超星, 具体规则请查看群公告!\n本次暂不进行禁言, 下次查询超星成绩将不再进行提示, 直接禁言!!!")
                .build()
            event.reply(playerTip)
            report(isReportable, executorBot, killerTip)
            ContextUtil.setContext(ContextUtil.BREAK_SEND_MESSAGE, true)
            return
        }

        val criminalUsername = bindDao.getBindFromQQOrNull(criminal.contactID)?.username ?: "未绑定"

        val username = score.user.username

        val count7 = newbieDao.getRestrictedCountWithin(criminal.contactID, 7.days)
        val duration7 = getTime(newbieDao.getRestrictedDurationWithin(criminal.contactID, 7.days).milliseconds)

        val formatter = DecimalFormat("#.##")

        val last5 = t.asSequence()
            .filter { it.time != null && it.star != null }
            .sortedByDescending { it.time!! }
            .mapNotNull { it.star }
            .take(5)
            .toList()

        val final5 = if (last5.isNotEmpty()) {
            last5.joinToString(", ") { formatter.format(it) }
        } else {
            "0"
        }

        val punishment = String.format("%.2f", sr) + "星 -> " + getTime(silence)

        val sb = StringBuilder()

        sb.append("检测到 ${criminal.name} (${criminalUsername}) 超星。").append('\n')
            .append("玩家：${username}").append('\n')
            .append("星数：${punishment}").append('\n')
            .append("超星谱面：${score.previewName}").append('\n')
            .append("七天内：${count7}次，${duration7}。").append('\n')
            .append("总计：${count}次，${duration}。").append('\n')
            .append("最近五次星数：[${final5}]。").append('\n').append('\n')

        try {
            newbieDao.saveRestricted(criminal.contactID, sr, System.currentTimeMillis(),
                min(silence.inWholeMilliseconds, 7.days.inWholeMilliseconds)
            )
        } catch (e: Throwable) {
            log.error(sb.append("但是保存记录失败了。").toString(), e)
        }

        val executorBot = runCatching {
            botContainer.robots[executorBotID]
        }.getOrNull()

        if (executorBot == null) {
            log.info(sb.append("但是执行机器人并未上线。无法执行禁言任务。").toString())
            return
        }

        val isReportable = runCatching {
            executorBot.groupList.data?.any { it.groupId == killerGroupID }
        }.getOrNull() == true

        if (event.isGroupAdmin()) {
            report(isReportable, executorBot, sb.append("但是对方是管理员或群主，无法执行禁言任务。").toString())
            return
        }

        // 最后保险，确保不乱禁人
        if (event.subject.contactID != newbieGroupID) return

        // 情节严重
        val maximum = 30.days - 1.seconds

        if (silence >= maximum) {
            report(isReportable, executorBot, sb.append("情节严重，已按最大时间禁言。").toString())

            val action = runCatching {
                executorBot.setGroupBan(newbieGroupID, event.sender.contactID, maximum.inWholeSeconds.toInt())
            }.getOrNull()

            if (action == null) {
                report(isReportable, executorBot, sb.append("但是机器人执行禁言任务失败了。").toString())
            }

        } else {
            report(isReportable, executorBot, sb.append("正在执行禁言任务。").toString())

            val action = runCatching {
                executorBot.setGroupBan(newbieGroupID, event.sender.contactID, silence.inWholeSeconds.toInt())
            }.getOrNull()

            if (action == null) {
                report(isReportable, executorBot, sb.append("但是机器人执行禁言任务失败了。").toString())
            }
        }
        val playerTip = MessageChain.builder()
            .addAt(event.sender.contactID)
            .addText("本次查询已经超星, 本群内严禁超星, 具体规则请查看群公告!")
            .build()
        event.reply(playerTip)
        ContextUtil.setContext(ContextUtil.BREAK_SEND_MESSAGE, true)
        return
    }

    private fun report(isReportable: Boolean = false, executorBot: Bot? = null, messageText: String) {
        if (isReportable && executorBot != null) {
            runCatching {
                executorBot.sendGroupMsg(killerGroupID, messageText, true)
            }.onFailure {
                log.warn("新人群禁言：正在报告禁言任务，但是发送失败了。\n原消息如下：\n${messageText}")
            }
        } else {
            log.warn("新人群禁言：正在报告禁言任务，但是不可发送或执行机器人未上线。\n原消息如下：\n${messageText}")
        }
    }

    companion object {
        private val log: Logger = LoggerFactory.getLogger(NewbieRestrictService::class.java)

        const val STAR_BOUNDARY = 6f

        /**
         * 获取禁言时长
         */
        fun getSilence(star: Double): Duration {
            return if (star <= STAR_BOUNDARY + 0.01) {
                // 未超星
                Duration.ZERO
            } else {
                ((star - STAR_BOUNDARY) * 2000).roundToLong().minutes
            }
        }

        fun getTime(duration: Duration): String {
            val minutes = duration.inWholeMinutes

            return if (minutes >= 1440) {
                val day = minutes / 1440
                val hour = (minutes - (day * 1440)) / 60
                val minute = minutes - (day * 1440) - (hour * 60)

                "${day}天${hour}时${minute}分"
            } else if (minutes >= 60) {
                val hour = minutes / 60
                val minute = minutes - (hour * 60)

                "${hour}时${minute}分"
            } else {
                "${minutes}分"
            }
        }
    }
}
