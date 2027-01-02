package com.now.nowbot.service.messageServiceImpl

import com.now.nowbot.aop.CheckPermission
import com.now.nowbot.dao.ServiceCallStatisticsDao
import com.now.nowbot.entity.ServiceCallStatProjection
import com.now.nowbot.entity.ServiceCallStatistic
import com.now.nowbot.qq.event.MessageEvent
import com.now.nowbot.restrict.RestrictUtils.isNotSuperAdmin
import com.now.nowbot.service.ImageService
import com.now.nowbot.service.MessageService
import com.now.nowbot.service.MessageService.DataValue
import com.now.nowbot.util.TimeParser
import com.now.nowbot.util.Instruction
import com.now.nowbot.throwable.TipsRuntimeException
import com.now.nowbot.util.command.FLAG_TIME
import com.now.nowbot.util.command.REGEX_HYPHEN
import org.springframework.stereotype.Service
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import kotlin.math.absoluteValue
import kotlin.math.round
import kotlin.math.roundToInt

@Service("SERVICE_COUNT")
class ServiceCountService(
    private val serviceCallStatisticsDao: ServiceCallStatisticsDao,
    private val imageService: ImageService
) : MessageService<ServiceCountService.ServiceCountParam> {

    data class ServiceCountParam(
        val from: LocalDateTime,
        val to: LocalDateTime,
        val status: ServiceCountStatus,
    )

    enum class ServiceCountStatus {
         DAILY, DURATION, ALL
    }

    override fun isHandle(event: MessageEvent, messageText: String): Boolean {
        return Instruction.SERVICE_COUNT.matcher(messageText).find()
    }

    override fun beforeHandle(
        event: MessageEvent, messageText: String, data: DataValue<ServiceCountParam>
    ): Boolean {
        val matcher = Instruction.SERVICE_COUNT.matcher(messageText)
        if (!matcher.find()) return false

        if (event.isNotSuperAdmin()) {
            return false
        }

        val range = getTimeRange(matcher.group(FLAG_TIME))

        val between = java.time.Duration.between(range.first, range.second)

        val status = if (between.toMinutes().absoluteValue <= 1) {
            // 0 分之内，视作获取全部
            ServiceCountStatus.ALL
        } else if (between.toMinutes().absoluteValue in (24 * 60 - 5) .. (24 * 60 + 5)) {
            // 1 天 5 分之内
            ServiceCountStatus.DAILY
        } else {
            // 常规
            ServiceCountStatus.DURATION
        }

        data.value = ServiceCountParam(
            from = range.first,
            to = range.second,
            status = status,
        )

        return true
    }

    @CheckPermission(isSuperAdmin = true)
    override fun handleMessage(
        event: MessageEvent, param: ServiceCountParam
    ): ServiceCallStatistic? {
        val md = if (param.status == ServiceCountStatus.DAILY) {
            val pair = getServiceCountListDaily(param)
            getServiceCountMarkdownDaily(param, pair.first, pair.second)
        } else {
            val services = getServiceCountList(param)
            getServiceCountMarkdown(param, services)
        }

        val image = imageService.getPanelA6(md, "service")

        event.replyAsync(image)

        return ServiceCallStatistic.building(event)
    }

    /**
     * 新老两版的数据在数据库里合并聚合。
     *
     * 以前这里是 SELECT * 把整段时间的实体（连同巨大的 param JSONB 字段）全部加载进 Java 堆，
     * 再 groupBy + map 出多份 duration 列表排序；一年的数据足以把堆撑爆。
     * 现在只按服务名返回一行聚合结果，Java 侧内存占用与数据量无关，只和服务数量有关。
     */
    private fun getServiceCountList(
        param: ServiceCountParam
    ): List<ServiceCallStatProjection> {
        val from = if (param.status == ServiceCountStatus.ALL) minimum else param.from

        return serviceCallStatisticsDao.getAggregatedBetween(from, param.to)
    }

    /**
     * 获取今天和前一天的数据
     */
    private fun getServiceCountListDaily(param: ServiceCountParam): Pair<List<ServiceCallStatProjection>, List<ServiceCallStatProjection>> {
        val monthAgo = param.to.minus(
            java.time.Duration.ofDays(
                param.to.toLocalDate().lengthOfMonth().toLong()
            ))

        val today = ServiceCountParam(param.to.minusDays(1), param.to, param.status)
        val monthly = ServiceCountParam(monthAgo, param.to, param.status)

        return getServiceCountList(today) to getServiceCountList(monthly)
    }

    private fun getServiceCountMarkdown(param: ServiceCountParam, list: List<ServiceCallStatProjection>): String {
        val sb = StringBuilder("## 时间段：${param.from.format(dateTimeFormatter)} - ${param.to.format(dateTimeFormatter)}\n")

        sb.append("""
            | # | 服务名 | 调用次数 | 平均 | 中位 | 最长 | 最短 | 中位用时占比 |
            | :-: | :-- | :-: | :-: | :-: | :-: | :-: | :-- |
            """.trimIndent()
        ).append('\n')

        list.sortedByDescending { it.total }
            .forEachIndexed { i, stat ->
                sb.append(getMarkdownLine(i + 1, stat))
                sb.append('\n')
            }

        sb.append("| 0 | 总计和平均 | ${list.sumOf { it.total }} | ${list.averageOf { it.average }.roundToSec()}s | ${list.averageOf { it.p50 }.roundToSec()}s | ${list.averageOf { it.p90 }.roundToSec()}s | ${list.averageOf { it.p10 }.roundToSec()}s |")

        return sb.toString()
    }

    private fun getMarkdownLine(index: Int, stat: ServiceCallStatProjection): String {
        val percent = (stat.p50 * 1.0 / 10000L)

        val block = when(percent) {
            in 0.0..1.0 / 3 -> "\uD83D\uDFE9" // 绿色方块
            in 1.0 / 3..2.0 / 3 -> "\uD83D\uDFE8" // 黄色方块
            in 2.0 / 3..1.0 -> "\uD83D\uDFE7" // 橙色方块
            else -> "\uD83D\uDFE5" // 红色方块
        }

        val blocks = block.repeat((percent.coerceIn(0.0, 1.5) * 10).roundToInt())

        return "| $index | ${stat.name} | ${stat.total} | ${stat.average.roundToSec()}s | ${stat.p50.roundToSec()}s | ${stat.p90.roundToSec()}s | ${stat.p10.roundToSec()}s | $blocks |"
    }

    private fun getServiceCountMarkdownDaily(
        param: ServiceCountParam,
        list: List<ServiceCallStatProjection>,
        monthlyList: List<ServiceCallStatProjection>
    ): String {
        val sb = StringBuilder("## 时间段：${param.from.format(dateTimeFormatter)} - ${param.to.format(dateTimeFormatter)} (日结模式)\n")

        sb.append("""
            | # | 服务名 | 调用次数 | 平均 | 中位 | 最长 | 最短 | 中位用时占比 | DAU | DAU/MAU
            | :-: | :-- | :-: | :-: | :-: | :-: | :-: | :-- | :-: | :-: |
            """.trimIndent()
        ).append('\n')

        val mau = monthlyList.associate { it.name to it.users }
        val dau = list.associate { it.name to it.users }

        list.sortedByDescending { it.total }
            .forEachIndexed { i, stat ->
                sb.append(getMarkdownLineWithDAU(i + 1, stat, dau[stat.name], mau[stat.name]))

                sb.append('\n')
            }

        val monthAgo = param.to.minusDays(param.to.toLocalDate().lengthOfMonth().toLong())
        val dauTotal = serviceCallStatisticsDao.countDistinctUsersBetween(param.to.minusDays(1), param.to)
        val mauTotal = serviceCallStatisticsDao.countDistinctUsersBetween(monthAgo, param.to)

        val stickiness = String.format("%.1f", dauTotal * 100.0 / mauTotal.coerceAtLeast(1)) + "%"

        sb.append("| 0 | 总计和平均 | ${list.sumOf { it.total }} | ${list.averageOf { it.average }.roundToSec()}s | ${list.averageOf { it.p50 }.roundToSec()}s | ${list.averageOf { it.p90 }.roundToSec()}s | ${list.averageOf { it.p10 }.roundToSec()}s |  | ${dauTotal} | $stickiness |")

        return sb.toString()
    }

    private fun getMarkdownLineWithDAU(
        index: Int,
        stat: ServiceCallStatProjection,
        dau: Long? = 0,
        mau: Long? = 0
    ): String {
        val percent = (stat.p50 * 1.0 / 10000L)

        val block = when(percent) {
            in 0.0..1.0 / 3 -> "\uD83D\uDFE9" // 绿色方块
            in 1.0 / 3..2.0 / 3 -> "\uD83D\uDFE8" // 黄色方块
            in 2.0 / 3..1.0 -> "\uD83D\uDFE7" // 橙色方块
            else -> "\uD83D\uDFE5" // 红色方块
        }

        val blocks = block.repeat((percent.coerceIn(0.0, 1.5) * 10).roundToInt())

        val stickiness = String.format("%.1f", (dau ?: 0) * 100.0 / (mau ?: 1)) + "%"

        return "| $index | ${stat.name} | ${stat.total} | ${stat.average.roundToSec()}s | ${stat.p50.roundToSec()}s | ${stat.p90.roundToSec()}s | ${stat.p10.roundToSec()}s | $blocks | ${dau ?: 0} | $stickiness |"
    }

    companion object {
        private val minimum = LocalDateTime.of(2021, 4, 26, 0, 0, 0)

        private val dateTimeFormatter: DateTimeFormatter = DateTimeFormatter.ofPattern("yy/MM/dd HH:mm")

        private fun <T : Number> T.roundToSec(): String {
            val str = String.format("%.1f", round(this.toFloat() / 100f) / 10f)

            return str.removeSuffix(".0")
        }

        private fun List<ServiceCallStatProjection>.averageOf(selector: (ServiceCallStatProjection) -> Number): Double {
            if (isEmpty()) return Double.NaN
            return sumOf { selector(it).toDouble() } / size
        }

        private fun getTimeRange(input: String?): Pair<LocalDateTime, LocalDateTime> {
            val now = LocalDateTime.now()

            if (input.isNullOrEmpty()) {
                return now.minusDays(1) to now
            }

            val text = input.trim()

            // 绝对日期本身也带 -（如 2024-01-01），先尝试把整个输入当成一个时间点
            val wholeError = try {
                val time = parsePoint(text)
                return if (time.isBefore(now)) time to now else now to time
            } catch (e: Exception) {
                e
            }

            val split = text.split(REGEX_HYPHEN).filter { it.isNotBlank() }

            when (split.size) {
                1 -> throw wholeError
                2 -> {
                    val first = parsePoint(split[0])
                    val second = parsePoint(split[1])

                    return if (first.isBefore(second)) first to second else second to first
                }
                else -> throw TipsRuntimeException("无法解析时间范围：$input（示例：1y、7d、2025-01-01、1y-7d）")
            }
        }

        private fun parsePoint(text: String): LocalDateTime {
            val trimmed = text.trim()
            // 沿用 !sc 的默认单位：纯数字按天，比如 !sc 7 表示最近 7 天
            val normalized = if (trimmed.matches(Regex("\\d+"))) "${trimmed}d" else trimmed

            return TimeParser.process(normalized).toLocalDateTime()
        }
    }
}
