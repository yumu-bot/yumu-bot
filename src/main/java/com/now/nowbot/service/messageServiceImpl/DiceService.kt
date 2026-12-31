package com.now.nowbot.service.messageServiceImpl

import com.now.nowbot.entity.ServiceCallStatistic
import com.now.nowbot.qq.event.MessageEvent
import com.now.nowbot.qq.message.MessageChain
import com.now.nowbot.qq.tencent.TencentMessageService
import com.now.nowbot.service.MessageService
import com.now.nowbot.service.MessageService.DataValue
import com.now.nowbot.service.messageServiceImpl.DiceService.DiceParam
import com.now.nowbot.throwable.botRuntimeException.DiceException
import com.now.nowbot.util.Instruction
import com.now.nowbot.util.OfficialInstruction
import com.now.nowbot.util.RestrictWordUtil
import com.now.nowbot.util.command.REGEX_NUMBER_DECIMAL
import com.now.nowbot.util.dice.nl.Dice
import jakarta.annotation.PreDestroy
import org.slf4j.Logger
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import java.util.regex.Matcher
import kotlin.random.Random
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

@Service("DICE") class DiceService : MessageService<DiceParam>, TencentMessageService<DiceParam> {
    private val dice = Dice()

    // dice：骰子次数，默认为 1
    data class DiceParam(val dice: Long?, val number: Long?, val text: String?)

    override fun isHandle(
        event: MessageEvent,
        messageText: String,
        data: DataValue<DiceParam>,
    ): Boolean {
        val m3 = Instruction.EASTER_WHAT.matcher(messageText)
        if (m3.find()) {
            throw DiceException.ForWhat()
        }

        val m2 = Instruction.EASTER_AYACHI_NENE.matcher(messageText)
        if (m2.find()) {
            throw DiceException.JerkOff()
        }

        val m = Instruction.DICE.matcher(messageText)
        if (!m.find()) return false

        data.value = getParam(m) ?: return false

        return true
    }

    @Throws(Throwable::class) override fun handleMessage(event: MessageEvent, param: DiceParam): ServiceCallStatistic? {
        val res = handle(event, param)

        if (res.recall > 5.seconds) {
            event.replyAndRecallAsync(res.text, res.recall)
        } else {
            event.replyAsync(res.text)
        }

        return res.statistic
    }

    override fun accept(
        event: MessageEvent,
        messageText: String
    ): DiceParam? {
        val m = OfficialInstruction.DICE.matcher(messageText)
        if (!m.find()) return null

        return getParam(m)
    }

    override fun reply(
        event: MessageEvent,
        param: DiceParam
    ): MessageChain? {
        val res = handle(event, param)

        return MessageChain(res.text)
    }

    fun splitMatcher(matcher: Matcher): Triple<String?, String?, String?> {
        val dice: String? = if (matcher.namedGroups().containsKey("dice")) {
            matcher.group("dice")
        } else {
            "1"
        }

        val number: String? = matcher.group("number")
        val text: String? = matcher.group("text")

        return Triple(number, text, dice)
    }

    private fun getParam(matcher: Matcher): DiceParam? {
        val (n, t, d) = splitMatcher(matcher)

        return getParam(n, t, d)
    }


    data class DiceResponse(
        val text: String,
        val statistic: ServiceCallStatistic,
        val recall: Duration = Duration.ZERO
    )

    private fun handle(event: MessageEvent, param: DiceParam): DiceResponse {
        try {
            if (param.number != null) {
                if (param.number >= Int.MAX_VALUE) {
                    throw DiceException.TooLarge()
                }

                if (param.number < 1L) {
                    throw DiceException.TooSmall()
                }

                // 单次匹配 !d, 1d100 和多次匹配 20d100
                if (param.dice == 1L || param.dice == null) {
                    val r = getRandom(param.number)
                    val format = if ((r < 1f)) "%.2f" else "%.0f"
                    val result = String.format(format, r)

                    // 容易被识别成 QQ
                    val recall = if (r in 1000000.0..<1000000000.0) {
                        60.seconds
                    } else {
                        Duration.ZERO
                    }

                    val stat = ServiceCallStatistic.building(event) {
                        setParam(
                            mapOf(
                                "src" to event.rawMessage.trim(),
                                "dices" to listOf(result)
                            )
                        )
                    }

                    return DiceResponse(
                        result, stat, recall
                    )
                } else {
                    val sb = StringBuilder()
                    val dices = ArrayList<String>(param.dice.toInt())

                    for (i in 1L..param.dice) {
                        val r = getRandom(param.number)
                        val format = if ((r < 1f)) "%.2f" else "%.0f"
                        val result = String.format(format, r)
                        dices += result

                        sb.append(result)

                        if (i != param.dice) {
                            sb.append(", ")
                        }
                    }

                    val stat = ServiceCallStatistic.building(event) {
                        setParam(
                            mapOf(
                                "src" to event.rawMessage.trim(),
                                "dices" to dices
                            )
                        )
                    }

                    return DiceResponse(sb.toString(), stat)
                }
            }

            if (!param.text.isNullOrBlank()) {
                val message = compare(param.text)

                // 被和谐就撤回
                val recall = if (RestrictWordUtil.isHarmonized(message)) {
                    60.seconds
                } else {
                    Duration.ZERO
                }

                val stat = ServiceCallStatistic.building(event) {
                    setParam(
                        mapOf(
                            "src" to event.rawMessage.trim(),
                            "select" to message
                        )
                    )
                }

                return DiceResponse(message, stat, recall)
            }
        } catch (e: DiceException) {
            throw e
        } catch (e: Exception) {
            log.error("扔骰子：处理失败", e)
            throw DiceException.Unexpected()
        }

        return DiceResponse("出错了...", ServiceCallStatistic.building(event), Duration.ZERO)
    }

    fun compare(text: String): String {
        if (text.startsWith('-') && text.drop(1).matches(REGEX_NUMBER_DECIMAL)) throw DiceException.Negative()
        val reply = dice.reply(text) ?: throw DiceException.NotMatched()
        return RestrictWordUtil.harmonize(reply)
    }

    @PreDestroy
    fun close() = dice.close()

    companion object {
        private val log: Logger = LoggerFactory.getLogger(DiceService::class.java)

        fun getParam(number: String?, text: String?, dice: String?): DiceParam? {

            if (!text.isNullOrBlank()) { // 如果 dice 有符合，但是并不是 1，选择主动忽视
                if (!dice.isNullOrBlank() && (dice.toLongOrNull() ?: return null) > 1L) {
                    return null
                } else if (!number.isNullOrBlank()) {
                    return DiceParam(null, null, (number + text).trim())
                } else if (text.trim().matches(REGEX_NUMBER_DECIMAL)) {
                    // !roll 4
                    return DiceParam(1L, text.toLongOrNull() ?: 100L, null)
                } else {
                    return DiceParam(null, null, text.trim())
                }
            } else if (!dice.isNullOrBlank()) {
                val d: Long = dice.toLongOrNull()
                    ?: dice.toDoubleOrNull()?.toLong() ?: throw DiceException.Exceed()

                // 如果 dice 有符合，但是是 0，选择主动忽视（0d2）
                if (d < 1) {
                    throw DiceException.TooSmall()
                } else if (d > 100L) {
                    throw DiceException.DiceTooMany(d)
                }

                val n = if (number.isNullOrBlank().not()) {
                    if (number.contains("-")) {
                        throw DiceException.Negative()
                    }

                    number.toLongOrNull()
                        ?: number.toDoubleOrNull()?.coerceAtLeast(1.0)?.toLong()
                        ?: throw DiceException.Exceed()
                } else {
                    100L
                }

                return DiceParam(d, n, null)
            } else if (number.isNullOrBlank().not()) {

                val n = number.toLongOrNull() ?: throw DiceException.Exceed()

                if (n < 0L) {
                    throw DiceException.Negative()
                }

                return DiceParam(1L, n, null)
            } else {
                return DiceParam(1L, 100L, null)
            }
        }

        /**
         * 获取随机数。
         *
         * @param range 范围
         * @return 如果范围大于 1，返回 1-范围内的数（Double 的整数），其他则返回 0-1 之间的小数。
         */
        fun getRandom(range: Number? = null): Double {
            val r = range?.toDouble() ?: 0.0

            return if (r > 1.0) {
                val intRange = r.toInt()
                if (intRange > 0) {
                    (1..intRange).random().toDouble()
                } else {
                    Random.nextDouble()
                }
            } else {
                Random.nextDouble()
            }
        }
    }
}
