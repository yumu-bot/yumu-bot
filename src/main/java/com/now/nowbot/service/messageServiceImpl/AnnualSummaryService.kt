package com.now.nowbot.service.messageServiceImpl

import com.now.nowbot.dao.BindDao
import com.now.nowbot.entity.ServiceCallStatistic
import com.now.nowbot.model.enums.OsuMode
import com.now.nowbot.model.enums.OsuMode.Companion.toOsuMode
import com.now.nowbot.qq.event.MessageEvent
import com.now.nowbot.restrict.RestrictUtils.isSuperAdmin
import com.now.nowbot.service.ImageService
import com.now.nowbot.service.MessageService
import com.now.nowbot.service.MessageService.DataValue
import com.now.nowbot.service.messageServiceImpl.AnnualSummaryService.AnnualSummaryParam
import com.now.nowbot.throwable.TipsException
import com.now.nowbot.util.Instruction
import com.now.nowbot.util.command.ExtractType
import com.now.nowbot.util.command.FLAG_DATA
import com.now.nowbot.util.command.OsuModeExtractor
import com.now.nowbot.util.command.StripPipeline
import org.springframework.stereotype.Service
import java.time.LocalDate
import java.time.ZoneId

@Service("ANNUAL_SUMMARY")
class AnnualSummaryService(
    private val bindDao: BindDao,
    private val yearSummaryService: YearSummaryService,
    private val imageService: ImageService,
) : MessageService<AnnualSummaryParam> {
    data class AnnualSummaryParam(val userID: Long, val username: String, val mode: OsuMode)

    override fun isHandle(event: MessageEvent, messageText: String, data: DataValue<AnnualSummaryParam>): Boolean {
        val matcher = Instruction.ANNUAL_SUMMARY.matcher(messageText)
        if (!matcher.matches()) return false
        val now = LocalDate.now(ZONE)
        if (!isOpen(event, now)) {
            throw TipsException("年度总结仅在每年 1 月 (UTC+8) 开放, 当前暂不可用.")
        }

        val user = bindDao.getBindFromQQOrNull(event.sender.contactID)
            ?: throw TipsException("未绑定账号, 年度总结不可用.")
        val context = StripPipeline(matcher.group(FLAG_DATA).orEmpty())
            .apply(OsuModeExtractor).trim().context
        val modes = context[ExtractType.MODE]
        if (event.hasAt() || context.separatedText.isNotEmpty() || modes.size > 1) {
            throw TipsException("仅支持本人查询, 用法: !年度总结 [:模式].")
        }
        val explicitMode = modes.singleOrNull().toOsuMode()
        if (modes.isNotEmpty() && explicitMode.modeValue.toInt() !in 0..3) {
            throw TipsException("无效模式, 请使用 :o / :t / :c / :m 或 :0 / :1 / :2 / :3.")
        }
        val mode = if (modes.isNotEmpty()) {
            explicitMode
        } else {
            user.mode.takeIf { it.modeValue.toInt() in 0..3 } ?: OsuMode.OSU
        }
        data.value = AnnualSummaryParam(user.userID, user.username, mode)
        return true
    }

    override fun handleMessage(event: MessageEvent, param: AnnualSummaryParam): ServiceCallStatistic? {
        // 每年 1 月正式开放, 统计刚结束的上一整年; 每年 12 月仅超级管理员可提前预览当年的数据.
        val now = LocalDate.now(ZONE)
        val year = if (now.monthValue == 1) now.year - 1 else now.year
        val summary = yearSummaryService.summarize(
            param.userID,
            year = year,
            mode = param.mode,
            contactID = event.sender.contactID,
        )
        if (summary.modes.isEmpty()) {
            val reason = summary.skippedModes.firstOrNull { it.mode == param.mode.modeValue }?.reason
                ?: "没有可用的年度统计数据"
            event.replyAsync("${summary.year} 年 ${param.mode.fullName} 年度总结不可用: $reason.")
            return null
        }
        val images = imageService.getPanelYear(summary)
        if (images.isEmpty()) {
            event.replyAsync("${summary.year} 年 ${param.mode.fullName} 没有可展示的年度总结图片.")
            return null
        }
        images.forEach { event.reply(it) }
        return ServiceCallStatistic.build(event, userID = param.userID, mode = param.mode)
    }

    companion object {
        private val ZONE = ZoneId.of("Asia/Shanghai")

        private fun isOpen(event: MessageEvent, now: LocalDate): Boolean =
            now.monthValue == 1 || isAdminPreview(event, now)

        private fun isAdminPreview(event: MessageEvent, now: LocalDate): Boolean =
            now.monthValue == 12 && event.isSuperAdmin()
    }
}
