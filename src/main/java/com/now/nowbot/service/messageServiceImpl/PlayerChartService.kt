package com.now.nowbot.service.messageServiceImpl

import com.now.nowbot.dao.BindDao
import com.now.nowbot.entity.ServiceCallStatistic
import com.now.nowbot.model.enums.OsuMode
import com.now.nowbot.model.enums.OsuMode.Companion.toOsuMode
import com.now.nowbot.qq.event.MessageEvent
import com.now.nowbot.service.ImageService
import com.now.nowbot.service.MessageService
import com.now.nowbot.service.MessageService.DataValue
import com.now.nowbot.service.UserStatisticsService
import com.now.nowbot.service.UserStatisticsService.ChartType
import com.now.nowbot.service.messageServiceImpl.PlayerChartService.ChartParam
import com.now.nowbot.throwable.TipsException
import com.now.nowbot.util.Instruction
import com.now.nowbot.util.command.FLAG_DATA
import org.springframework.stereotype.Service

@Service("PLAYER_CHART")
class PlayerChartService(
    private val bindDao: BindDao,
    private val statisticsService: UserStatisticsService,
    private val imageService: ImageService,
) : MessageService<ChartParam> {
    data class ChartParam(val type: ChartType?, val mode: OsuMode)

    override fun isHandle(event: MessageEvent, messageText: String, data: DataValue<ChartParam>): Boolean {
        val matcher = Instruction.PLAYER_CHART.matcher(messageText)
        if (!matcher.find()) return false

        val arguments = ARGUMENTS.matchEntire(matcher.group(FLAG_DATA).orEmpty().trim())
            ?: throw TipsException("参数格式错误, 不支持查询其他玩家.\n$USAGE")
        val name = arguments.groupValues[1].lowercase()
        val type = when (name) {
            "" -> null
            "pptth" -> ChartType.PP_TTH
            "ppday" -> ChartType.PP_DAY
            "tthday" -> ChartType.TTH_DAY
            "pcday" -> ChartType.PC_DAY
            "tthpc" -> ChartType.TTH_PC
            "pppc" -> ChartType.PP_PC
            "pppt" -> ChartType.PP_PT
            "ptday" -> ChartType.PT_DAY
            "accday" -> ChartType.ACC_DAY
            "rsday" -> ChartType.RS_DAY
            "tsday" -> ChartType.TS_DAY
            "comboday" -> ChartType.COMBO_DAY
            "ssday" -> ChartType.SS_DAY
            "sday" -> ChartType.S_DAY
            "aday" -> ChartType.A_DAY
            "tthpt" -> ChartType.TTH_PT
            "pcpt" -> ChartType.PC_PT
            else -> throw TipsException("未知图形: $name\n$USAGE")
        }
        if (type == null) {
            data.value = ChartParam(null, OsuMode.DEFAULT)
            return true
        }

        val modeName = arguments.groups[2]?.value
        val mode = modeName.toOsuMode()
        if (modeName != null && mode.modeValue.toInt() !in 0..3) {
            throw TipsException("无效模式, 请使用 :o / :t / :c / :m 或 :0 / :1 / :2 / :3.")
        }
        data.value = ChartParam(type, mode)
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
        val charts = statisticsService.getCharts(user.userID, mode, listOf(type))
        if (charts.all { it.points.isEmpty() }) {
            throw TipsException("你在 ${mode.fullName} 模式下没有可用的历史统计数据.")
        }

        val body = mapOf("charts" to charts.map { chart ->
            mapOf(
                user.username to mapOf(
                    "user" to mapOf("id" to user.userID, "username" to user.username),
                    "mode" to mode.modeValue,
                    "xAxis" to chart.xAxis,
                    "yAxis" to chart.yAxis,
                    "points" to chart.points,
                    "originalPointCount" to chart.originalPointCount
                )
            )
        })
        event.replyAsync(imageService.getPanel(body, "Chart"))
        return ServiceCallStatistic.build(event, userID = user.userID, mode = mode)
    }

    companion object {
        private val ARGUMENTS = Regex("(?:([a-zA-Z]+)\\s*)?(?::\\s*([a-zA-Z0-9!]+))?")
        private val USAGE = """
            用法: !chart <图形> [:模式]
            仅查询本人, 默认使用个人主模式, 未设置时使用 osu.
            图形参数按 Y-X 表示:
            pptth: PP 随总击打数的变化
            ppday: PP 随日期的变化
            tthday: 总击打数随日期的变化
            pcday: 游玩次数随日期的变化
            tthpc: 总击打数随游玩次数的变化
            pppc: PP 随游玩次数的变化
            pppt: PP 随游玩时长的变化
            ptday: 游玩时长随日期的变化
            accday: 准确率随日期的变化
            rsday: Ranked Score 随日期的变化
            tsday: Total Score 随日期的变化
            comboday: 最大连击随日期的变化
            ssday: SS + SSH 数量随日期的变化
            sday: S + SH 数量随日期的变化
            aday: A 数量随日期的变化
            tthpt: 总击打数随游玩时长的变化
            pcpt: 游玩次数随游玩时长的变化
            模式: :o / :t / :c / :m, 或 :0 / :1 / :2 / :3.
            示例: !chart ppday 或 !chart pptth :m
        """.trimIndent()
    }
}
