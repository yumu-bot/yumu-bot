package com.now.nowbot.service.messageServiceImpl

import com.now.nowbot.dao.BindDao
import com.now.nowbot.entity.ServiceCallStatistic
import com.now.nowbot.model.BindUser
import com.now.nowbot.model.enums.OsuMode
import com.now.nowbot.model.enums.OsuMode.Companion.toOsuMode
import com.now.nowbot.qq.event.MessageEvent
import com.now.nowbot.service.ImageService
import com.now.nowbot.service.MessageService
import com.now.nowbot.service.MessageService.DataValue
import com.now.nowbot.service.UserStatisticsService
import com.now.nowbot.service.UserStatisticsService.ChartType
import com.now.nowbot.service.UserStatisticsService.Metric
import com.now.nowbot.service.messageServiceImpl.PlayerChartService.ChartParam
import com.now.nowbot.throwable.TipsException
import com.now.nowbot.util.Instruction
import com.now.nowbot.util.command.ExtractType
import com.now.nowbot.util.command.FLAG_DATA
import com.now.nowbot.util.command.OsuModeExtractor
import com.now.nowbot.util.command.StripPipeline
import org.springframework.stereotype.Service

@Service("PLAYER_CHART")
class PlayerChartService(
    private val bindDao: BindDao,
    private val statisticsService: UserStatisticsService,
    private val imageService: ImageService,
) : MessageService<ChartParam> {
    data class ChartParam(
        val type: ChartType?,
        val mode: OsuMode,
        val compare: Boolean,
        val username: String = "",
        val targetQQ: Long? = null,
    )

    override fun isHandle(event: MessageEvent, messageText: String): Boolean {
        return Instruction.PLAYER_CHART_VS.matcher(messageText).find() || Instruction.PLAYER_CHART.matcher(messageText).find()
    }

    override fun beforeHandle(event: MessageEvent, messageText: String, data: DataValue<ChartParam>): Boolean {
        val vsMatcher = Instruction.PLAYER_CHART_VS.matcher(messageText)
        val compare = vsMatcher.find()
        val matcher = if (compare) vsMatcher else Instruction.PLAYER_CHART.matcher(messageText)
        if (!compare && !matcher.find()) return false

        val source = matcher.group(FLAG_DATA).orEmpty().trim()
        if (source.isEmpty()) {
            data.value = ChartParam(null, OsuMode.DEFAULT, compare)
            return true
        }

        val context = StripPipeline(source).apply(OsuModeExtractor).trim().context
        val arguments = context.separatedText.split(Regex("\\s+"), limit = 3)
        if (arguments.size < 2) throw TipsException("请按 Y-X 提供两个指标.\n$USAGE")
        val y = parseMetric(arguments[0])
        val x = parseMetric(arguments[1])
        val modes = context[ExtractType.MODE]
        val mode = modes.singleOrNull().toOsuMode()
        if (modes.size > 1 || (modes.isNotEmpty() && mode.modeValue.toInt() !in 0..3)) {
            throw TipsException("请只指定一个有效模式: :o / :t / :c / :m 或 :0 / :1 / :2 / :3.")
        }
        val username = arguments.getOrElse(2) { "" }
        val targets = event.targets.distinct()
        if (!compare && (username.isNotEmpty() || targets.isNotEmpty())) {
            throw TipsException("!chart 仅查询本人, 对比玩家请使用 !chartvs.\n$USAGE")
        }
        if (compare && (targets.any { it <= 0 } || targets.size > 1 ||
                    (targets.isNotEmpty() && username.isNotEmpty()))) {
            throw TipsException("请只提供一个用户名或 @ 一位玩家.")
        }
        if (compare && targets.isEmpty() && username.isEmpty()) {
            throw TipsException("请提供对比玩家的用户名或 @ 一位玩家.\n$USAGE")
        }
        data.value = ChartParam(ChartType(y, x), mode, compare, username, targets.singleOrNull())
        return true
    }

    override fun handleMessage(event: MessageEvent, param: ChartParam): ServiceCallStatistic? {
        val type = param.type
        if (type == null) {
            event.replyAsync(USAGE)
            return null
        }

        val user = bindDao.getBindFromQQ(event.sender.contactID, true)
        val mode = if (!param.mode.isDefault) {
            param.mode
        } else {
            user.mode.takeIf { it.modeValue.toInt() in 0..3 } ?: OsuMode.OSU
        }
        val users = if (param.compare) {
            val other = getComparisonUser(param)
            if (other.userID == user.userID) throw TipsException("不能与自己对比, 请指定另一位玩家.")
            listOf(user, other)
        } else {
            listOf(user)
        }
        val charts = users.map { player ->
            val chart = statisticsService.getCharts(player.userID, mode, listOf(type)).single()
            if (chart.points.isEmpty()) {
                throw TipsException("${player.username} 在 ${mode.fullName} 模式下没有可用的历史统计数据.")
            }
            mapOf(
                "user" to mapOf("id" to player.userID, "username" to player.username),
                "mode" to mode.modeValue,
                "xAxis" to chart.xAxis,
                "yAxis" to chart.yAxis,
                "points" to chart.points,
                "originalPointCount" to chart.originalPointCount
            )
        }
        event.replyAsync(imageService.getPanel(mapOf("charts" to charts), "Chart"))
        return ServiceCallStatistic.build(event, userID = user.userID, mode = mode)
    }

    private fun getComparisonUser(param: ChartParam): BindUser {
        param.targetQQ?.let { qq ->
            return bindDao.getBindFromQQOrNull(qq)
                ?: throw TipsException("被 @ 的玩家尚未绑定账号.")
        }
        val userID = bindDao.getOsuID(param.username)
            ?: throw TipsException("本地数据库找不到玩家 ${param.username}.")
        return bindDao.getBindUserFromOsuIDOrNull(userID)
            ?: BindUser(userID, bindDao.getUsername(userID))
    }

    private fun parseMetric(name: String): Metric {
        return METRICS[name.lowercase()] ?: throw TipsException("未知指标: $name\n$USAGE")
    }

    companion object {
        private val METRICS = mapOf(
            "pp" to Metric.PP,
            "tth" to Metric.TOTAL_HITS,
            "pc" to Metric.PLAY_COUNT,
            "day" to Metric.DAY,
            "pt" to Metric.PLAY_TIME,
            "acc" to Metric.ACCURACY,
            "rs" to Metric.RANKED_SCORE,
            "ts" to Metric.TOTAL_SCORE,
            "combo" to Metric.MAX_COMBO,
            "ss" to Metric.COUNT_SS,
            "s" to Metric.COUNT_S,
            "a" to Metric.COUNT_A,
        )
        private val USAGE = """
            用法: !chart <Y指标> <X指标> [:模式]
            对比: !chartvs <Y指标> <X指标> <用户名或@玩家> [:模式]
            指标可自由组合, 旧版 pptth 等连写参数不再支持.
            pp: PP, tth: 总击打数, pc: 游玩次数, day: 日期
            pt: 游玩时长, acc: 准确率, rs: Ranked Score, ts: Total Score
            combo: 最大连击, ss: SS + SSH 数量, s: S + SH 数量, a: A 数量
            默认使用本人主模式, 未设置时使用 osu. 对比双方使用同一模式.
            仅查询本地数据库, 对比双方都需要有历史统计数据.
            模式: :o / :t / :c / :m, 或 :0 / :1 / :2 / :3.
            示例: !chart pp tth 或 !chart acc pp :m
            对比示例: !chartvs pp tth player name :m 或 !chartvs pp day @玩家 :m
        """.trimIndent()
    }
}
