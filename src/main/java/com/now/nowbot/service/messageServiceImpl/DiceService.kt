package com.now.nowbot.service.messageServiceImpl

import com.now.nowbot.entity.ServiceCallStatistic
import com.now.nowbot.qq.event.MessageEvent
import com.now.nowbot.qq.message.MessageChain
import com.now.nowbot.qq.tencent.TencentMessageService
import com.now.nowbot.service.MessageService
import com.now.nowbot.service.MessageService.DataValue
import com.now.nowbot.service.messageServiceImpl.DiceService.DiceParam
import com.now.nowbot.service.messageServiceImpl.DiceService.Split.*
import com.now.nowbot.throwable.botRuntimeException.DiceException
import com.now.nowbot.util.Instruction
import com.now.nowbot.util.OfficialInstruction
import com.now.nowbot.util.RestrictWordUtil
import com.now.nowbot.util.command.PATTERN_COLON
import com.now.nowbot.util.command.PATTERN_NUMBER_DECIMAL
import com.now.nowbot.util.command.REGEX_NUMBER_DECIMAL
import com.now.nowbot.util.dice.nl.Dice
import jakarta.annotation.PreDestroy
import org.slf4j.Logger
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import java.util.regex.Matcher
import java.util.regex.Pattern
import java.util.regex.PatternSyntaxException
import kotlin.math.*
import kotlin.random.Random
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

@Service("DICE") class DiceService : MessageService<DiceParam>, TencentMessageService<DiceParam> {
    private val dice = Dice()

    // dice：骰子次数，默认为 1
    data class DiceParam(val dice: Long?, val number: Long?, val text: String?)

    override fun isHandle(event: MessageEvent, messageText: String): Boolean {
        return Instruction.EASTER_WHAT.matcher(messageText).find() || Instruction.EASTER_AYACHI_NENE.matcher(messageText).find() || Instruction.DICE.matcher(messageText).find()
    }

    override fun beforeHandle(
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
                val message = compareLegacy(param.text)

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
        checkNegative(text)
        val reply = dice.reply(text) ?: throw DiceException.NotMatched()
        return RestrictWordUtil.harmonize(reply)
    }

    @PreDestroy
    fun close() = dice.close()

    internal enum class Split(val pattern: Pattern, val onlyC3: Boolean) {
        TIME(
            Pattern.compile(
                "(?<m1>[\\S\\s]*)?(?<c3>多久|((几多?|多[少长]|什么|啥|哪个|何)(时[候间]|个?(年|月|周|日子?|天|分钟?|小?时|钟[头点]|柱香|时辰|[毫微纳]秒))|几点)(几?何|之?[后内])?|when(?!\\w))(?<m2>[\\S\\s]*)?"
            ), onlyC3 = true
        ), // 皮秒 飞秒

        RANK(
            Pattern.compile(
                "(?<m1>[\\S\\s]*)?(?<c3>(第几)[次个位件名只]?)(?<m2>[\\S\\s]*)?"
            ), onlyC3 = true
        ), // 第xx

        TIMES(
            Pattern.compile(
                "(?<m1>[\\S\\s]*)?(?<c3>(((?<![一两二三四五六七八九十百千万亿这那上下哪点排报成出提命匿爆真假实大小])(几多?|多少|什么|啥|哪个|何)?(频率|无数)[次个位件名只发层人枚字章节分指大小级科]数?)|第几[次个位件名只发层人枚字章节分指大小级科]?)(之?[后内])?)(?<m2>[\\S\\s]*)?"
            ), onlyC3 = true
        ), // 次数

        POSSIBILITY(
            Pattern.compile(
                "(?<m1>[\\S\\s]*)?(?<c3>((有多[少大])?的?([概几]率是?|可能[是性]?))|\\s(chance|possib(l[ey]|ility)(\\sis)?)\\s)(?<m2>[\\S\\s]*)?"
            ), onlyC3 = true
        ),

        ACCURACY(
            Pattern.compile(
                "(?<m1>[\\S\\s]*)?(?<c3>((有多[少大])?的?((准确|概|几)率是?|[准精]度)|\\s?(acc(uracy)?)(\\sis)?)\\s?)(?<m2>[\\S\\s]*)?"
            ), onlyC3 = true
        ),

        AGE(
            Pattern.compile(
                "(?<m1>[\\S\\s]*)?(?<c3>(岁数?)|(年龄)|(?<!\\w)age(?!\\w))(?<m2>[\\S\\s]*)?"
            ), onlyC3 = true
        ),

        AMOUNT(
            Pattern.compile(
                "(?<m1>[\\S\\s]*)?(?<c3>(([是有]?多少[次个位件名只发层岁人枚字章节]?)|(数量(?!级))|((?<![一两二三四五六七八九十百千万亿这那上下哪点排报成出提命匿爆真假实])([次个位件名只发层人枚字章节分指大小级科]数))|(?<![茶未无刀知万方])几))(?<m2>[\\S\\s]*)?"
            ), onlyC3 = true
        ),

        // A和B比谁更C？
        // 正常选择
        // 当然选 X 啦！
        BETTER(
            Pattern.compile(
                "\\s*(?<m1>[\\S\\s]*)\\s*(?<c2>(跟|和(?![解气平好局同谐睦])|与(?![法律其国同行作])|并(?![且非发一排列])|\\s(?<![A-Za-z])(and|or|with)(?![A-Za-z])\\s))\\s*(?<m2>[\\S\\s]*?)\\s*(?<![叠面傻装牛菜想提分排开小对阿科此豆死伦攀反字])比?(比[，,\\s]*?哪个|比[，,\\s]*?谁|哪个|谁)更?(?<c3>[\\S\\s]*)"
            ), onlyC3 = false
        ),

        // 比分 2比4
        SCORE(
            Pattern.compile(
                "\\s*(?<m1>$PATTERN_NUMBER_DECIMAL)\\s*(?<c2>((?<![叠面傻装牛菜想提分排开小对阿科此豆死伦攀反字])比)|$PATTERN_COLON)(?<m2>$PATTERN_NUMBER_DECIMAL)"
            ), onlyC3 = false
        ),

        // A比B厉害？
        // 正常选择
        // 当然选 A 啦！，当然是 B 啦！（B厉害，这里分不开）
        COMPARE(
            Pattern.compile(
                "\\s*(?<m1>[\\S\\s]*)[，,\\s]*?(?<![叠面傻装牛菜想提分排开小对阿科此豆死伦攀反字])(?<c2>(比(?![赛如比拟重邻值及照目价例试上下肩方对分热画划类舍武翼意义喻作基利天推量年萨勒葫芦集速时势特体]|$)较?|(\\scompare(\\sto)?\\s)))[，,\\s]*?(?<m2>[\\S\\s]*)"
            ), onlyC3 = false
        ),

        // 选A，还是选B？
        // 正常选择
        // 当然选 X 啦！
        OR(
            Pattern.compile(
                "\\s*(?<c1>(不?是|要么|是要?)(选?[择中好]?了?)?)?\\s*(?<m1>[\\S\\s]*)[，,\\s]*?(?<c2>([：:]|[还就而]是|and|(?<![A-Za-z])or(?![A-Za-z])|或|或者|要么|与|跟)(选?[择中好]?了?)?)\\s*(?<m2>[\\S\\s]*)"
            ), onlyC3 = false
        ),

        // A和B 谁更...?
        CHOICE(
            Pattern.compile(
                "\\s*(?<c1>.*?)?\\s*" +
                        "(?<m1>\\S+?)\\s*" +
                        "(?<c2>(和|与|跟|\\s+))\\s*" +
                        "(?<m2>\\S+?)" +
                        "(?<c3>(?=[你谁更？?,，.\\s-_])(你们?)?(觉得|认为|看|想|猜|说)?(谁|哪个|更|呢|\\?|？).*|$)"
            ), onlyC3 = false
        ),

        // 是不是   排除 爱A不A
        // A是。A不是。
        WHETHER(
            Pattern.compile(
                "\\s*(?<m1>[^不]*(?<!爱))?\\s*(?<c2>[\\S\\s])(?<m3>[不没])(?<c3>[\\S\\s])[人个件位条匹颗根辆]?\\s*(?<m2>[\\S\\s]*)?"
            ), onlyC3 = true
        ),

        // 你谁？
        // 我是 YumuBot
        AM(
            Pattern.compile(
                "(?<m1>[\\S\\s]*)?(?<c3>你是谁?|\\bwho\\b\\s*\\b('re|are)\\b)(?<m2>[\\S\\s]*)?"
            ), onlyC3 = true
        ),

        // 是什么？ // TODO 同时也加了 DO 的部分。以后这里可以抽象成一个单独的模块，用来推荐歌曲、抽卡、抽每日、抽老婆。
        // 我怎么知道。是哈基米。
        WHAT(
            Pattern.compile(
                "\\s*(?<m1>[\\S\\s]*)?\\s*(?<c3>(?<!你们?|[要还哪那就])[是吃做干看玩买唱喝打听抽](([你我他她它祂]们?|别人)?谁|哪[个里处位天日]|什么歌?|啥|\\bwhat\\b))\\s*(?<m2>[\\S\\s]*)?"
            ), onlyC3 = true
        ),

        // 为什么？
        // 我怎么知道。因为爱情。
        WHY(
            Pattern.compile(
                "\\s*(?<m1>[\\S\\s]*)?\\s*(?<c3>为(什么|何|啥)|\\bwhy\\b)\\s*(?<m2>[\\S\\s]*)?"
            ), onlyC3 = true
        ),

        // 是谁？
        // 我怎么知道。是雪豹。
        WHO(
            Pattern.compile(
                "\\s*(?<m1>[\\S\\s]*)?\\s*(?<c3>谁是|是(谁|哪位|哪个)|\\bwho\\b\\s*\\b('s|is)\\b)\\s*(?<m2>[\\S\\s]*)?"
            ), onlyC3 = true
        ),

        // 是，会，要吗？
        // 是。不是。
        IS(
            Pattern.compile(
                "\\s*(?<m1>[\\S\\s]*?)?\\s*?(?<c3>(?<![要还哪那就])((?<![一等开集机领误神社公工财理附利员法动应半倒标大相生体约庙云际照而融茶酒览话赴])(会不)?会|(?<![求只总如煞假利而熟皆老要凡既为倒先可])(是不)?是|(可不)?可以)吗?|\\bis\\b)\\s*?(?<m2>[\\S\\s]*)?"
            ), onlyC3 = true
        ),

        // 有。没有。
        HAS(
            Pattern.compile(
                "\\s*(?<m1>[\\S\\s]*?)?\\s*?(?<c3>(?<![要还哪那就])((?<![求只总如煞假利而熟皆老要凡既为倒先可])(是不)?是|(?<![占己拥存国私仅乌还所尽其必具富稀不之保享岂凡总现])(有没)?有)吗?|\\bhas\\b)\\s*?(?<m2>[\\S\\s]*)?"
            ), onlyC3 = true
        ),

        // 真的吗？
        // 我怎么知道。是真的。是假的。
        REAL(
            Pattern.compile(
                "\\s*(?<m1>[\\S\\s]*?)?\\s*?(?<c3>真的吗?|\\sreal(ly)?\\s)\\s*?(?<m2>[\\S\\s]*)?"
            ), onlyC3 = true
        ),

        // 并列AB
        // 当然选 X 啦！
        JUXTAPOSITION(
            Pattern.compile(
                "\\s*(?<c1>(不仅|一边|一方面|有时|既)(选?[择中好]?了?)?)\\s*(?<m1>[\\S\\s]*)[，,\\s]*?(?<c2>(而且|一边|一方面|有时|又)(选?[择中好]?了?)?)\\s*(?<m2>[\\S\\s]*)"
            ), onlyC3 = false
        ),

        // 宁可A，也不B
        // 偏好A
        // 当然选 X 啦！
        PREFER(
            Pattern.compile(
                "\\s*(?<c1>(宁[可愿]|尽管)(选?[择中好]?了?)?)?\\s*(?<m1>[\\S\\s]*)[，,\\s]*?(?<c2>(也不[要想]?(选?[择中好]?了?)?))\\s*(?<m2>[\\S\\s]*)"
            ), onlyC3 = false
        ),

        // 与其A，不如B
        // 偏好B
        // 当然选 X 啦！
        HESITATE(
            Pattern.compile(
                "\\s*(?<c1>(与其|虽然|尽管)(选?[择中好]?了?)?)?\\s*(?<m1>[\\S\\s]*)[，,\\s]*?(?<c2>(还?不如|比不上|但是|可是|然而|却)(选?[择中好]?了?)?)\\s*(?<m2>[\\S\\s]*)"
            ), onlyC3 = false
        ),

        // 即使A，也B
        // 偏好当然
        // 当然B，不会B。
        EVEN(
            Pattern.compile(
                "\\s*(?<c1>(即使|\\seven\\sif\\s)((选?[择中好]?了?)?[择中好])?)?\\s*(?<m1>[\\S\\s]*)[，,\\s]*?([你我他她它祂]们?|别人)?(?<c2>([也还]会?)(选?[择中好]?了?)?)\\s*(?<m2>[\\S\\s]*)"
            ), onlyC3 = false
        ),

        // 我能
        COULD(
            Pattern.compile(
                "\\s*(?<m1>[\\S\\s]*?)\\s*?(?<c2>不)?\\s*?(?<c3>([想要]|想要|能[够否]?|可以|应该))\\s*(?<m2>[\\S\\s]*)"
            ), onlyC3 = true
        ),

        RANGE(
            Pattern.compile(
                "(?<m1>[大多高等小少低]于(等于)?|约等于?|超过|不足|[><]=?|[＞＜≥≤≡≈]|\\s(more|less)\\s(than)?\\s)(?<c3>[\\S\\s]*?)?\\s*(?<m2>\\d+)"
            ), onlyC3 = false
        ),

        // 假设A，才有B。
        // 我觉得 A 也没啥。// 没有如果。
        ASSUME(
            Pattern.compile(
                "\\s*(?<c1>(如果|假使|假设|要是|\\s(if|assume)\\s))\\s*(?<m1>[\\S\\s]*?)[，,\\s]*?(?<c2>(那?([你我他她它祂]们?|别人)?[会要想就便么才])|([想要]|想要|能够?|可以))\\s*(?<m2>([你我他她它祂]们?|别人)?[\\S\\s]*)"
            ), onlyC3 = false
        ),


        // A是B？
        // 确实。 //不对。
        CONDITION(
            Pattern.compile(
                "\\s*(?<c1>(只要|只有|无论|不管|忽略|忽视|不(去)?想|\\sif\\s))\\s*(?<m1>[\\S\\s]*)[，,\\s]*?(?<c2>(([你我他她它祂]们?|别人)?([就才都也还]能?|能)(够|是|可以)?|反正|依然))\\s*(?<m2>[\\S\\s]*)"
            ), onlyC3 = false
        ),

        LIKE(
            Pattern.compile(
                "\\s*(?<m1>[\\S\\s]*?)?\\s*?(?<c3>喜欢|((?<![可怜恋做被性])爱)|\\s((dis)?like|love)\\s)\\s*?(?<m2>[\\S\\s]*)?"
            ), onlyC3 = true
        ),

        // 觉得
        // 嗯。也没有吧。
        THINK(
            Pattern.compile(
                "\\s*(?<m1>[\\S\\s]*)?\\s*(?<c2>[\\S\\s])(?<c3>(觉得|认为))\\s*(?<m2>[\\S\\s]*)?"
            ), onlyC3 = true
        ),

        NEST(
            Pattern.compile(
                "(?<m1>[\\S\\s]*)?(?<c3>[!！1]d)(?<m2>[\\S\\s]*)?"
            ), onlyC3 = true
        ),

        // ....吗？
        // ....。 不。
        QUESTION(
            Pattern.compile(
                "\\s*(?<m1>[\\S\\s]*?)?\\s*?(?<c3>([吗否][?？]?)|([?？]))\\s*?(?<m2>[\\S\\s]*)?"
            ), onlyC3 = true
        ),

        // 用于匹配是否还有关联词
        MULTIPLE(
            Pattern.compile(
                "(?<m1>[\\S\\s]*)?(还是|或者?是?|与|\\s+)(?<m2>[\\S\\s]*)?"
            ), onlyC3 = false
        ),
    }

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

        private fun checkNegative(text: String) {
            if (text.startsWith('-') && text.drop(1).matches(REGEX_NUMBER_DECIMAL)) throw DiceException.Negative()
        }

        private fun compareLegacy(str: String): String {
            checkNegative(str)
            val s = transferApostrophe(str)

            val result = getRandom()
            val boundary: Double
            var left = ""
            var right = ""
            var num = 0.0
            var iis = ""
            var not = ""
            var leftFormat: String
            var rightFormat: String
            var split: Split? = null

            // 真正的 A 不 A 问句（比如“过不过”）要优先用 WHETHER 处理，
            // 否则会被 CHOICE 按空格拆成两个选项（“明天过不过reform 10dan”）。
            val splitOrder = if (isAbaQuestion(s)) {
                listOf(WHETHER) + Split.entries.filter { it != WHETHER }
            } else {
                Split.entries
            }

            for (sp in splitOrder) {
                val hasC3 = sp == BETTER || sp.onlyC3
                val matcher = sp.pattern.matcher(s)

                if (isPerfectMatch(matcher, hasC3, sp.onlyC3)) {
                    split = sp

                    left = matcher.group("m1")
                    right = matcher.group("m2")

                    when (split) {
                        RANGE -> {
                            val range =  right.toIntOrNull() ?: 100

                            num = if (range <= 0) {
                                throw DiceException.TooSmall()
                            } else if (range <= 100) {
                                getRandom(100)
                            } else if (range <= 10000) {
                                getRandom(10000)
                            } else if (range <= 1000000) {
                                getRandom(1000000)
                            } else {
                                throw DiceException.TooLarge()
                            }
                        }

                        AMOUNT -> num = getRandom(101)
                        AGE -> num = getSkewedRandom().toDouble()
                        TIME -> {
                            val c3 = matcher.group("c3").trim()

                            // 4% 触发彩蛋。
                            val cannot = arrayOf(
                                "不可能。",
                                "永远不会。",
                                "等鸡啄完了米，狗舔完了面，火烧断了锁...",
                                "等到世界末日了也没可能。",
                                "这辈子就别想了。",
                            )

                            if (getRandom(100) <= 4f) {
                                return cannot[getRandom(cannot.size).toInt() - 1]
                            }

                            if (c3.contains("年")) {
                                num = getRandom(100)
                                iis = "年"
                            } else if (c3.contains("月")) {
                                num = getRandom(12)
                                iis = "个月"
                            } else if (c3.contains("周")) {
                                num = getRandom(52)
                                iis = "周"
                            } else if (c3.contains("日") || c3.contains("天")) {
                                num = getRandom(30)
                                iis = "天"
                            } else if (c3.contains("时辰")) {
                                num = getRandom(12)
                                iis = "时辰"
                            } else if ((c3.contains("时") && !(c3.contains("时候") || c3.contains("时间"))) || c3.contains(
                                    "小时"
                                )) {
                                num = getRandom(24)
                                iis = "小时"
                            } else if (c3.contains("点")) {
                                num = getRandom(24)
                                iis = "点"
                            } else if (c3.contains("柱香")) {
                                num = getRandom(48)
                                iis = "柱香"
                            } else if (c3.contains("分")) {
                                num = getRandom(60)
                                iis = "分钟"
                            } else if (c3.contains("毫秒")) {
                                num = getRandom(1000)
                                iis = "毫秒"
                            } else if (c3.contains("微秒")) {
                                num = getRandom(1000000)
                                iis = "微秒"
                            } else if (c3.contains("纳秒")) {
                                num = getRandom(100000000)
                                iis = "纳秒"
                            } else if (c3.contains("秒")) {
                                num = getRandom(60)
                                iis = "秒"
                            } else {
                                // 未指定时间单位，比如多久

                                // 4% 触发彩蛋。
                                val soon = arrayOf(
                                    "马上。",
                                    "立刻。",
                                    "就现在。",
                                    "很久很久。",
                                    "一会儿。",
                                    "过不了多久。",
                                )

                                if (getRandom(100) <= 4f) {
                                    return soon[getRandom(soon.size).toInt() - 1]
                                }

                                val timeList = arrayOf("年", "个月", "周", "天", "小时", "分钟", "秒")
                                num = getRandom(100)
                                iis = timeList[getRandom(timeList.size).toInt() - 1]
                            }
                        }

                        SCORE -> {
                            num = - 1.0
                        }

                        RANK -> { // 缩放结果，让给出的排名更靠前（小
                            num = floor(16.0 * (getRandom().pow(2.0))) + 1.0

                            val i = getRandom()
                            if (i > 0.98) num = Long.MAX_VALUE.toDouble() else if (i > 0.95) num = 114514.0

                            iis = "第"
                        }

                        TIMES -> {
                            val c3 = matcher.group("c3").trim()

                            num = getRandom(100)

                            val i = getRandom()

                            if (i > 0.98) num = Int.MAX_VALUE.toDouble() else if (i > 0.95) num = 114514.0

                            iis = if (c3.matches("[次个位件名只发层岁人枚字章节]".toRegex())) {
                                c3
                            } else {
                                "次"
                            }
                        }

                        WHETHER -> {
                            left = left.replace(ADVERB_BEFORE_ABA_REGEX, "")

                            iis = matcher.group("c3")
                            not = matcher.group("m3")

                            try {
                                val is2 = matcher.group("c2") // 要不要，如果不是ABA那么不能匹配
                                if (is2 != iis) {
                                    split = null
                                    continue
                                } // 找不到也不行
                            } catch (_: RuntimeException) {
                                split = null
                                continue
                            }
                        }

                        EVEN -> {
                            not = when {
                                right.contains(MUST_NOT_REGEX) -> "没"
                                right.contains(MUST_NO_REGEX) -> "不"
                                right.contains(MUST_REVERSE_REGEX) -> "不能"
                                right.contains(MUST_NONE_REGEX) -> ""
                                right.endsWith("过") || right.endsWith("了") -> "没"
                                else -> "不"
                            }
                        }

                        COULD -> {
                            iis = matcher.group("c3")
                            not = "不"
                            if (left.isBlank()) left = "..."
                            if (right.isBlank()) right = ""
                        }

                        POSSIBILITY -> { // 做点手脚，让 0% 和 100% 更容易出现 -4 ~ 104
                            // 7.07% 触发彩蛋。
                            num = ((getRandom(1) * 10800.0).roundToInt() / 100.0) - 4.0

                            iis = ""

                            if (num >= 101.0) { // 2% 买卖理论值
                                num = 101.0
                                iis = "0000"
                            }
                            num = num.coerceIn(0.0, 100.0)
                        }

                        ACCURACY -> { // 做点手脚，让 90%-100% 和 100% 更容易出现 90 ~ 104
                            num = if (getRandom() < 0.9) {
                                round(getRandom(1) * 1400.0) / 100.0 + 90.0
                            } else {
                                sqrt(getRandom(1)) * 9000.0 / 100.0
                            }.coerceIn(0.0, 100.0)

                            iis = ""
                        }

                        LIKE -> iis = matcher.group("c3")
                        IS, HAS -> {
                            iis = matcher.group("c3") // 有时候，”是“结尾的句子并不是问是否，还可以问比如时间。
                            // 比如，“OWC 的开启时间是？”
                            if (right.isBlank()) return "我怎么知道。"
                        }

                        REAL, QUESTION -> { // 10% 触发彩蛋。
                            if (getRandom(100) <= 10f) return "我怎么知道。"
                        }

                        else -> {}
                    }

                    // 排除掉AB一样的选择要求
                    if (left.isNotBlank() && right.isNotBlank() && num == 0.0) {
                        val isSame: Boolean = try {
                            val l = left.lowercase().trim()
                            val r = right.lowercase().trim()

                            (l == r) || ((l.contains(r) || r.contains(l)) && l.length >= 3 && r.length >= 3)
                        } catch (_: PatternSyntaxException) {
                            false
                        }

                        if (isSame) {
                            if (getRandom(100) < 30) {
                                throw DiceException.NoDifferenceEveryday(left.trim(), right.trim())
                            } else {
                                throw DiceException.NoDifference()
                            }
                        }
                    }

                    break
                }
            }

            if (split != null && (split.onlyC3 || (left.isNotBlank() && right.isNotBlank()))) {
                leftFormat = when (split) {
                    MULTIPLE -> "要我选的话，我觉得，%s。"
                    NEST -> "你搁这搁这呢？"
                    AM -> "我是 Yumu 机器人。"
                    POSSIBILITY -> "概率是：%.2f%s%%"
                    ACCURACY -> "准确率是：%.2f%s%%"
                    RANGE, AMOUNT -> "您许愿的结果是：%.0f。"
                    AGE -> "您许愿的年龄是：%.0f。"
                    TIME, TIMES -> "您许愿的结果是：%.0f %s。"
                    RANK -> "您许愿的结果是：%s %.0f。"
                    WHAT, WHY, WHO -> "我怎么知道。我又不是 deepseek。"
                    REAL -> "我觉得，是真的。"
                    BETTER, COMPARE, OR, CHOICE, JUXTAPOSITION, PREFER, HESITATE, EVEN -> "当然%s啦！"
                    ASSUME, LIKE, IS, HAS, QUESTION -> "%s。"
                    COULD, WHETHER -> "%s%s%s。"
                    CONDITION -> "是的。"
                    THINK -> "嗯。"
                    SCORE -> "您许愿的比分是：%s:%s。"
                }

                rightFormat = when (split) {
                    MULTIPLE -> "要我选的话，我觉得，%s。"
                    NEST -> "你搁这搁这呢？"
                    AM -> "别问了，我也想知道自己是谁。"
                    POSSIBILITY -> "概率是：%.2f%s%%"
                    ACCURACY -> "准确率是：%.2f%s%%"
                    RANGE, AMOUNT -> "您许愿的结果是：%.0f。"
                    AGE -> "您许愿的年龄是：%.0f。"
                    TIME, TIMES -> "您许愿的结果是：%.0f %s。"
                    RANK -> "您许愿的结果是：%s %.0f。"
                    WHAT -> "是哈基米。\n整个宇宙都是哈基米组成的。"
                    WHY -> "你不如去问问神奇海螺？"
                    WHO -> "我知道，芝士雪豹。"
                    REAL -> "我觉得，是假的。"
                    BETTER, OR, CHOICE, JUXTAPOSITION, PREFER, HESITATE, COMPARE -> "当然%s啦！"
                    EVEN -> "当然%s%s啦！"
                    ASSUME -> "没有如果。"
                    COULD, WHETHER -> "%s%s%s%s。"
                    CONDITION -> "不是。"
                    LIKE, IS -> "不%s。"
                    HAS -> "没%s。"
                    THINK -> "也没有吧。"
                    QUESTION -> "不。"
                    SCORE -> "您许愿的比分是：%s:%s。"
                }

                // 改变几率
                boundary = when (split) {
                    PREFER -> 0.35
                    HESITATE -> 0.65
                    EVEN -> 0.7
                    WHAT, AM, WHY -> 0.8
                    else -> 0.5
                }
            } else {
                try {
                    return chooseMultiple(s)
                } catch (e: DiceException) {
                    throw e
                } catch (_: Exception) {
                    log.info("扔骰子：$s 匹配失败。")
                    throw DiceException.NotMatched()
                }
            }

            // 如果还是有空格，那么进入多匹配模式。
            // 必须在 changeCase 之前检测：changeCase 会把“还是”里的“还”当作语气词删掉，
            // 变成“是”，导致 A还是B还是C 无法被识别为多选，只能退化成 left/right 二选一。
            run {
                // CHOICE/OR 的 c1 会把前面的选项吞掉（如 “A B C” 只留下 B、C，
                // “A和B和C” 只留下 A、B和C），也可能把句尾疑问词当成选项，
                // 所以直接用原句按多选分隔符重新统计项数。
                if (split == CHOICE || split == OR) {
                    val options = splitMultiple(s)
                    val rightHasQuestion =
                        right.isNotBlank() && right.replace(TRAILING_QUESTION, "").trim() != right

                    if (options.size > 2 || rightHasQuestion) {
                        return chooseMultiple(s)
                    }
                }

                val lm = MULTIPLE.pattern.matcher(left)
                val rm = MULTIPLE.pattern.matcher(right)

                val leftHas = lm.find() && (lm.group("m1").isNullOrBlank().not() || lm.group("m2").isNullOrBlank().not())
                val rightHas = rm.find() && (rm.group("m1").isNullOrBlank().not() || rm.group("m2").isNullOrBlank().not())

                // 临时修改，还没有更好的解决方法
                // 也就是说，如果这里列出的枚举可以匹配，就不进入多选择模式
                // WHETHER（A不A）左侧/右侧可能包含空格（如英文或数字），不能当成空格分隔的多个选项
                if (split != TIME && split != COULD && split != QUESTION && split != WHETHER &&
                    (leftHas || rightHas)
                ) {
                    return chooseMultiple(s) // LR一样的
                }
            }

            // 更换主语、和谐
            run {
                left = changeCase(left)
                right = changeCase(right)
                iis = changeCase(iis)
            }

            if (result < boundary - 0.002f) { // 选第一个
                when (split) {
                    AM -> {
                        if (right.isNotBlank()) {
                            val botMatcher =
                                Pattern.compile("(?i)((\\s*Yumu\\s*)|雨沐)\\s*(机器人|Bot)?").matcher(right)
                            return if (botMatcher.find()) { // 你是 Yumu
                                if (getRandom(100) < 50) {
                                    "不不不。你才是${right}。"
                                } else {
                                    "我还以为你不知道呢。"
                                }
                            } else {
                                "${leftFormat}不是${right}。"
                            }
                        }
                        return leftFormat
                    }

                    WHAT, WHY, WHO, CONDITION, THINK, NEST, REAL -> {
                        return leftFormat
                    }

                    RANGE, AMOUNT, AGE -> {
                        return String.format(leftFormat, num)
                    }

                    TIME, TIMES, POSSIBILITY, ACCURACY -> {
                        return String.format(leftFormat, num, iis)
                    }

                    RANK -> {
                        return String.format(leftFormat, iis, num)
                    }

                    SCORE -> {
                        return String.format(leftFormat, ((left.toIntOrNull() ?: 0) + 1).toString(), right)
                    }

                    BETTER, COMPARE, JUXTAPOSITION, PREFER, HESITATE, QUESTION, MULTIPLE -> {
                        return String.format(leftFormat, left)
                    }

                    ASSUME, EVEN -> {
                        return String.format(leftFormat, right)
                    }

                    COULD, WHETHER -> {
                        return String.format(leftFormat, left, iis, right)
                    }

                    LIKE, IS, HAS -> {
                        return String.format(leftFormat, iis)
                    }

                    OR, CHOICE -> {
                        if (left.contains("是")) {
                            leftFormat = "我觉得，%s。"
                        }
                        return String.format(leftFormat, left)
                    }
                }
            } else if (result > boundary + 0.002f) { // 选第二个
                when (split) {
                    WHAT, WHY, WHO, AM, ASSUME, CONDITION, THINK, NEST, REAL, QUESTION -> {
                        return rightFormat
                    }

                    RANGE, AMOUNT, AGE -> {
                        return String.format(rightFormat, num)
                    }

                    TIME, TIMES, POSSIBILITY, ACCURACY -> {
                        return String.format(rightFormat, num, iis)
                    }

                    RANK -> {
                        return String.format(rightFormat, iis, num)
                    }

                    SCORE -> {
                        return String.format(rightFormat, left, ((right.toIntOrNull() ?: 0) + 1).toString())
                    }

                    BETTER, COMPARE, JUXTAPOSITION, PREFER, HESITATE, MULTIPLE -> {
                        return String.format(rightFormat, right)
                    }

                    EVEN -> {
                        return String.format(rightFormat, not, right)
                    }

                    OR, CHOICE -> {
                        if (right.contains("是")) {
                            rightFormat = "我觉得，%s。"
                        }
                        return String.format(rightFormat, right)
                    }

                    COULD, WHETHER -> {
                        return String.format(rightFormat, left, not, iis, right)
                    }

                    LIKE, IS, HAS -> {
                        return String.format(rightFormat, iis)
                    }
                }
            } else { // 打平机会千分之四。彩蛋？
                if (result > boundary + 0.001f) {
                    throw DiceException.All()
                } else {
                    throw DiceException.Tie()
                }
            }

            // log.error("扔骰子：不正常结束！")
            // throw DiceException(DiceException.Type.DICE_Compare_Wtf)
        }

        /**
         * 多重选择
         *
         * @param str 字符串
         * @return 随机分配的结果
         * @throws DiceException 不知道该选什么
         */
        @Throws(DiceException::class) private fun chooseMultiple(str: String?): String { // A是B1还是B2还是B3？
            val strings = splitMultiple(str)

            if (strings.isEmpty() || strings.size == 1) {
                throw DiceException.NotMatched()
            }

            // 多选择模式的去重
            val stringSet: MutableSet<String> = HashSet()
            var same = 1

            for (l in strings) {
                if (!stringSet.add(l)) {
                    same++
                }
            }

            if (same == strings.size) { // 只有多个全部一样才抛错
                if (getRandom(100) < 30) {
                    throw DiceException.NoDifferenceEveryday(stringSet.first(), stringSet.first())
                } else {
                    throw DiceException.NoDifference()
                }
            }

            val r = round(getRandom(strings.size) - 1.0).toInt()
            return String.format("当然%s啦！", changeCase(strings[r])) // lr format一样的
        }

        /**
         * 按多选分隔符把原句拆成选项，供 [chooseMultiple] 和项数判断共用。
         *
         * @param str 字符串
         * @return 选项列表
         */
        private fun splitMultiple(str: String?): List<String> {
            // 这个时候 A 是主语，不能加入匹配
            var s = str ?: ""
            val m =
                Pattern.compile("(?<m1>[\\S\\s]*)(?<c3>((?<![要还哪那就])是|喜欢|属于))(?<m2>[\\S\\s]*)?").matcher(s)

            // 只有 m2 里确实还有分隔符（即「主语 + 选项列表」）时才剥掉主语，
            // 否则像「苹果 香蕉 梨 你更喜欢哪个」会被「喜欢」误切成只剩「哪个」。
            if (m.matches() && m.group("m2") != null && MULTIPLE_SPLITTER.containsMatchIn(m.group("m2"))) {
                s = m.group("m2")
            }

            val strings = s.split(MULTIPLE_SPLITTER)
                .dropLastWhile { it.isEmpty() }.filter { it.isNotBlank() }.toMutableList()

            // 去掉句尾的疑问词/疑问短语，例如「苹果 香蕉 梨 哪个好」里的「哪个好」。
            // 只处理末尾，且「梨哪个好」只剥掉「哪个好」保留「梨」。
            while (strings.isNotEmpty()) {
                val last = strings.last()

                if (PURE_QUESTION_TOKEN.matches(last)) {
                    strings.removeAt(strings.lastIndex)
                    continue
                }

                val stripped = last.replace(TRAILING_QUESTION, "").trim()
                if (stripped != last) {
                    if (stripped.isBlank()) {
                        strings.removeAt(strings.lastIndex)
                        continue
                    }
                    strings[strings.lastIndex] = stripped
                }
                break
            }

            return strings
        }

        // 多选选项之间的分隔符
        private val MULTIPLE_SPLITTER =
            "还是|\\s*(?<![A-Za-z])or(?![A-Za-z])\\s*|或者?是?|[是或与和跟,，.。/?!、？！:：]|\\s+".toRegex()

        // 疑问词的前缀（「你觉得」「选」「更喜欢」等）
        private const val QUESTION_PREFIX =
            "(?:[你我他她它]们?)?(?:觉得|认为|看|想|猜|说|选|要|会|(?:更|最)?喜欢)?"

        // 疑问核心（「哪个」「谁」「吃什么」等，排除「为什么」这类本身是词的）
        private const val QUESTION_CORE =
            "(?:哪一个|哪个|哪位|哪种|哪样|哪里|哪儿|谁|(?<![为干做是有])什么|啥|呢|吗|啊|吧|呀)"

        // 疑问词后面的程度/动作和语气词（「更好」「会赢」「呢」等）
        private const val QUESTION_TAIL =
            "(?:更|最|比较)?(?:好|坏|高|低|大|小|强|弱|厉害|重要|合适|对|行|可以|会赢|会输|会成功|会失败|赢|输|获胜|胜出)?(?:呢|吗|啊|吧|呀)?"

        // 整个 token 都是疑问词/疑问短语（如「哪个好」「你觉得呢」「选哪个」）
        private val PURE_QUESTION_TOKEN = Regex("^$QUESTION_PREFIX$QUESTION_CORE$QUESTION_TAIL$")

        // 选项末尾附带的疑问后缀（如「梨哪个好」尾部的「哪个好」）
        private val TRAILING_QUESTION = Regex("$QUESTION_PREFIX$QUESTION_CORE$QUESTION_TAIL$")

        /**
         * 是否为真正的 A 不 A（或 A 没 A）问句，即 WHETHER 匹配到的前后字相同。
         *
         * @param s 输入
         * @return 是真正的 A 不 A 问句
         */
        private fun isAbaQuestion(s: String): Boolean {
            val m = WHETHER.pattern.matcher(s)

            if (!isPerfectMatch(m, true, true)) {
                return false
            }

            return try {
                m.group("c2") == m.group("c3")
            } catch (_: RuntimeException) {
                false
            }
        }

        /**
         * 是否完美匹配
         *
         * @param m 匹配
         * @param hasC3 含有C3
         * @param onlyC3 只有C3
         * @return 结果
         */
        private fun isPerfectMatch(m: Matcher, hasC3: Boolean, onlyC3: Boolean): Boolean {
            if (!m.find()) {
                return false
            }

            val m1 = m.group("m1").isNullOrBlank().not()
            val m2 = m.group("m2").isNullOrBlank().not()
            val c3 = hasC3 && m.group("c3").isNullOrBlank().not()

            if (onlyC3) return c3
            if (hasC3) return m1 && m2 && c3
            return m1 && m2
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

        fun getSkewedRandom(peak: Int = 20, min: Int = 0, max: Int = 120): Int {
            val sigmaLeft = (peak - min) / 3.0
            val sigmaRight = (max - peak) / 3.0

            val gaussian = java.util.Random().nextGaussian()

            val result = if (gaussian < 0) {
                peak + (gaussian * sigmaLeft)
            } else {
                peak + (gaussian * sigmaRight)
            }

            return result.roundToInt().coerceIn(min, max)
        }

        private val YOURS_CN = "你们?".toRegex()

        private val YOURS_EN = "(?i)\\byours?\\b".toRegex()

        private val YOU_EN = "(?i)\\byou\\b".toRegex()

        private val ME_EN = "(?i)\\b([Ii]|me)\\b".toRegex()

        private val MY_EN = "(?i)\\bmy\\b".toRegex()

        private val MINE_EN = "(?i)\\bmine\\b".toRegex()

        private val STILL_CN = "(还|仍然|依旧)不?(?=([是要能]|可以))".toRegex()

        private val WE_CN = "我(?!(的(世界|祖国)))们?".toRegex()

        // 啰呐呵阿耶来唻了价也罗给的般则连不呸哪哇 不匹配，删去其他语气助词
        private val AUXILIARY_WORD = "[啊呃欸呀哟欤呕噢呦嘢哦吧呗啵啦嘞哩咧咯喽吗嘛嚜呢兮噻哉矣焉么]|[罢否乎][?？!！。.\\s]?$".toRegex()

        private val PUNCTUATION_MARK = "[?？!！。.\\s]$".toRegex()

        // 违禁词相关的正则和和谐逻辑统一放在 RestrictWordUtil，这里只负责调用
        /**
         * 改变主宾格，删除语气助词，和谐违禁词
         *
         * @param str 未和谐
         * @return 和谐
         */
        private fun changeCase(str: String?): String {
            val s = recoveryApostrophe(str ?: "")

            return s.trim() // 换人称
                .replace(YOURS_CN, "雨沐")
                .replace(WE_CN, "你")
                .replace(STILL_CN, "")
                .replace(YOURS_EN, "yumu's")
                .replace(YOU_EN, "yumu")
                .replace(ME_EN, "you")
                .replace(MY_EN, "your")
                .replace(MINE_EN, "yours")
                .replace(AUXILIARY_WORD, "")
                .replace(PUNCTUATION_MARK, "")
                .let(RestrictWordUtil::harmonize)
        }

        private val APOSTROPHE = "'".toRegex()

        private val APOSTROPHE_SKIP = ("\\" + "'").toRegex()

        private val QUOTATION = "\"".toRegex()

        private val QUOTATION_SKIP = ("\\" + "\"").toRegex()

        // 1. 强制“没”的规则 (基于状态、完成、存在)
        private val MUST_NOT_REGEX = "^([有在来去看吃用喝打玩拿见听写通拉到住掉下神][过完了]+|(看完|做完|听到|找到|学会|看明白|结束|开始|发生|出现|有))".toRegex()

        // 2. 强制“不”的规则 (基于意愿、能力、习惯)
        private val MUST_NO_REGEX = "^([想愿敢能会是好快慢])".toRegex()

        private val MUST_REVERSE_REGEX = "^([不没])".toRegex()

        private val MUST_NONE_REGEX = "^(不能)".toRegex()

        private val ADVERB_BEFORE_ABA_REGEX = "[还再都就真要]$".toRegex()

        // 避免撇号影响结果，比如 It's time to go bed
        private fun transferApostrophe(s: String?): String {
            return (s ?: "").trim().replace(APOSTROPHE, "\\" + "'")
                .replace(QUOTATION, "\\" + "\"")
        }

        // 把撇号影响的结果转换回去，比如 It's time to go bed
        private fun recoveryApostrophe(s: String?): String {
            return (s ?: "").trim().replace(APOSTROPHE_SKIP, "'")
                .replace(QUOTATION_SKIP, "\"")
        }
    }
}
