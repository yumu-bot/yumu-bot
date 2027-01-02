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
import com.now.nowbot.throwable.botRuntimeException.NoSuchElementException
import com.now.nowbot.util.CommandUtil
import com.now.nowbot.util.Instruction
import com.now.nowbot.util.command.ExtractType
import com.now.nowbot.util.command.FLAG_DATA
import com.now.nowbot.util.command.LazerModExtractor
import com.now.nowbot.util.command.OsuModeExtractor
import com.now.nowbot.util.command.QQExtractor
import com.now.nowbot.util.command.RangeExtractor
import com.now.nowbot.util.command.ScoreClassifierExtractor
import com.now.nowbot.util.command.ScoreQueryExtractor
import com.now.nowbot.util.command.StripPipeline
import com.now.nowbot.util.command.UserIDExtractor
import org.springframework.stereotype.Service
import java.time.LocalDate
import java.time.ZoneId

@Service("ANNUAL_SUMMARY")
class AnnualSummaryService(
    private val bindDao: BindDao,
    private val yearSummaryService: YearSummaryService,
    private val imageService: ImageService,
    private val commandUtil: CommandUtil,
) : MessageService<AnnualSummaryParam> {
    data class AnnualSummaryParam(
        val userID: Long,
        val username: String,
        val mode: OsuMode,
        val botContactID: Long?,
    )

    override fun isHandle(event: MessageEvent, messageText: String): Boolean {
        return Instruction.ANNUAL_SUMMARY.matcher(messageText).matches()
    }

    override fun beforeHandle(event: MessageEvent, messageText: String, data: DataValue<AnnualSummaryParam>): Boolean {
        val matcher = Instruction.ANNUAL_SUMMARY.matcher(messageText)
        if (!matcher.matches()) return false
        val now = LocalDate.now(ZONE)
        if (!isOpen(event, now)) {
            throw TipsException("年度总结仅在每年 1 月 (UTC+8) 开放，当前暂不可用。")
        }

        // 与 ScorePRService 使用同一套玩家参数解析: 模式、玩家名、uid、at 等都先剥离,
        // 再由 CommandUtil.getUserID 兜底解析目标玩家.
        val pipeline = StripPipeline(matcher.group(FLAG_DATA).orEmpty()).apply(ScoreQueryExtractor)
        pipeline
            .apply(OsuModeExtractor)
            .apply(LazerModExtractor)
            .apply(UserIDExtractor)
            .apply(QQExtractor)
            .apply(ScoreClassifierExtractor)
            .apply(RangeExtractor)
            .trim()
        val context = pipeline.context
        val modes = context[ExtractType.MODE]
        if (modes.size > 1) {
            throw TipsException("请只指定一个模式，用法: !年度总结 [玩家名] [:模式]。")
        }
        val explicitMode = modes.singleOrNull().toOsuMode()
        if (modes.isNotEmpty() && explicitMode.modeValue.toInt() !in 0..3) {
            throw TipsException("无效模式，请使用 :o / :t / :c / :m 或 :0 / :1 / :2 / :3。")
        }

        val self = bindDao.getBindFromQQOrNull(event.sender.contactID)
        val requestedName = context.separatedText

        // 只有超级管理员能通过 username (以及统一的玩家参数) 查询别人;
        // 其他情况一律查询发送者自己. 超级管理员不填 username 时 getUserID 也会解析回自己.
        val targetID = if (event.isSuperAdmin()) {
            commandUtil.getUserID(
                context,
                event,
                onNull = { isMyself ->
                    if (isMyself) throw TipsException("未绑定账号，年度总结不可用。")
                    else throw NoSuchElementException.Player()
                },
            ) ?: throw NoSuchElementException.Player()
        } else {
            self?.userID ?: throw TipsException("未绑定账号，年度总结不可用。")
        }

        val target = if (self?.userID == targetID) {
            self
        } else {
            bindDao.getBindUserOrNull(targetID)
        }
        val targetUsername = target?.username ?: requestedName.ifBlank { targetID.toString() }
        // Bot 使用统计按调用者的 QQ/频道联系人记录, 与 osu! 账号无关.
        // 查自己时用发送者 contactID; 查别人时优先用本次指令里直接指定的 QQ (at / qq=),
        // 只有按名字 / uid 查询时才需要从 osu! 账号反查 QQ.
        // 一个 osu! 账号可能绑定多个 QQ, 直接使用指令中的 QQ 可以避免反查产生歧义.
        val specifiedQQ = if (event.hasAt()) {
            event.target
        } else {
            context[ExtractType.QQ].firstOrNull()?.toLongOrNull()
        }
        val botContactID = when {
            self?.userID == targetID -> event.sender.contactID
            specifiedQQ != null -> specifiedQQ
            else -> bindDao.getQQOrNull(targetID)
        }
        // 默认模式同样走 CommandUtil.getMode：显式模式 > 群组默认模式 > 玩家绑定模式 > OSU。
        val mode = commandUtil.getMode(context, event, targetID).safeModeValue.toOsuMode()
        data.value = AnnualSummaryParam(targetID, targetUsername, mode, botContactID)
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
            contactID = param.botContactID,
        )
        if (summary.modes.isEmpty()) {
            val reason = summary.skippedModes.firstOrNull { it.mode == param.mode.modeValue }?.reason
                ?: "没有可用的年度统计数据"
            event.replyAsync("${summary.year} 年 ${param.mode.fullName} 年度总结不可用: $reason。")
            return null
        }
        val images = imageService.getPanelYear(summary)
        if (images.isEmpty()) {
            event.replyAsync("${summary.year} 年 ${param.mode.fullName} 没有可展示的年度总结图片。")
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
