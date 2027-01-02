package com.now.nowbot.service.messageServiceImpl

import com.now.nowbot.config.NewbieConfig
import com.now.nowbot.dao.BindDao
import com.now.nowbot.dao.PPMinusDao
import com.now.nowbot.entity.PPMinusLite
import com.now.nowbot.entity.ServiceCallStatistic
import com.now.nowbot.model.enums.OsuMode
import com.now.nowbot.model.enums.OsuMode.*
import com.now.nowbot.model.enums.OsuMode.Companion.toOsuMode
import com.now.nowbot.model.osu.LazerScore
import com.now.nowbot.model.osu.OsuUser
import com.now.nowbot.model.ppminus.PPMinus
import com.now.nowbot.model.ppminus.PPMinus4
import com.now.nowbot.qq.event.MessageEvent
import com.now.nowbot.qq.message.MessageChain
import com.now.nowbot.qq.tencent.TencentMessageService
import com.now.nowbot.service.ImageService
import com.now.nowbot.service.MessageService
import com.now.nowbot.service.MessageService.DataValue
import com.now.nowbot.service.messageServiceImpl.PPMinusService.PPMinusParam
import com.now.nowbot.service.osuApiService.OsuScoreApiService
import com.now.nowbot.service.osuApiService.OsuUserApiService
import com.now.nowbot.throwable.botRuntimeException.BindException
import com.now.nowbot.throwable.botRuntimeException.IllegalStateException
import com.now.nowbot.throwable.botRuntimeException.NoSuchElementException
import com.now.nowbot.util.*
import com.now.nowbot.util.command.*
import org.slf4j.Logger
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import java.util.regex.Matcher
import kotlin.time.Duration.Companion.seconds
import kotlin.time.DurationUnit

@Service("PP_MINUS")
class PPMinusService(
    private val scoreApiService: OsuScoreApiService,
    private val userApiService: OsuUserApiService,
    private val ppMinusDao: PPMinusDao,
    private val imageService: ImageService,
    private val commandUtil: CommandUtil,
    private val bindDao: BindDao,
    newbieConfig: NewbieConfig
) : MessageService<PPMinusParam>, TencentMessageService<PPMinusParam> {

    private val killerGroup: Long = newbieConfig.killerGroup

    data class PPMinusParam(
        val isVs: Boolean,
        val me: OsuUser,
        val myBests: List<LazerScore>,
        val other: OsuUser?,
        val otherBests: List<LazerScore>?,
        val mode: OsuMode,
        val version: Int = 4,
        val mySurrounding: List<PPMinusLite> = emptyList(),
        val otherSurrounding: List<PPMinusLite> = emptyList(),
        val myDelta: Int = 0,
        val otherDelta: Int = 0,
        val isSubset: Boolean = false,
    ) {
        fun toMap(): Map<String, Any> {
            when (version) {
                2 -> {
                    val my: PPMinus
                    val others: PPMinus?

                    if (isVs) {
                        val async = AsyncMethodExecutor.awaitPair(
                            { getPPMinus2(me, myBests) },
                            { getPPMinus2(other!!, otherBests!!) }
                        )
                        my = async.first
                        others = async.second
                    } else {
                        my = getPPMinus2(me, myBests)
                        others = null
                    }

                    val cardA1s = ArrayList<OsuUser>(2)
                    cardA1s.add(me)

                    if (isVs) cardA1s.add(other!!)

                    val cardB1 = mapOf(
                        "ACC" to my.value1,
                        "PTT" to my.value2,
                        "STA" to my.value3,
                        (if (mode == MANIA) "PRE" else "STB") to my.value4,
                        "EFT" to my.value5,
                        "STH" to my.value6,
                        "OVA" to my.value7,
                        "SAN" to my.value8
                    )
                    val cardB2 = if (isVs) {
                        val values = getPPMinus2Values(other, others!!)
                        mapOf(
                            "ACC" to values[0],
                            "PTT" to values[1],
                            "STA" to values[2],
                            (if (mode == MANIA) "PRE" else "STB") to values[3],
                            "EFT" to values[4],
                            "STH" to values[5],
                            "OVA" to values[6],
                            "SAN" to values[7]
                        )
                    } else null

                    val statistics: Map<String, Any> = mapOf("is_vs" to isVs, "mode_int" to mode.modeValue)

                    val body = HashMap<String, Any>(4)

                    body["users"] = cardA1s
                    body["my"] = cardB1

                    if (cardB2 != null) body["others"] = cardB2

                    body["stat"] = statistics
                    body["panel"] = "PM2"

                    return body
                }

                4 -> {

                    val my: PPMinus4
                    val others: PPMinus4?

                    if (isVs) {
                        val async = AsyncMethodExecutor.awaitPair(
                            { getPPMinus4(me, myBests, mySurrounding, myDelta) },
                            { getPPMinus4(other!!, otherBests!!, otherSurrounding, otherDelta) }
                        )
                        my = async.first
                        others = async.second
                    } else {
                        my = getPPMinus4(me, myBests, mySurrounding, myDelta)
                        others = null
                    }

                    val cardA1s = ArrayList<OsuUser>(2)
                    cardA1s.add(me)

                    if (other != null) cardA1s.add(other)

                    val titles =
                        listOf(
                            "ACC",
                            "PTT",
                            "STA",
                            if (mode == MANIA) "PRE" else "STB",
                            "EFT",
                            "STH",
                            "OVA",
                            "SAN"
                        )
                    val cardB1 = my.values.mapIndexed { i, it -> titles[i] to it }.toMap()

                    val cardB2 = others?.let { getPPMinus4Values(other, it) }
                        ?.mapIndexed { i, it -> titles[i] to it }
                        ?.toMap()

                    val statistics: Map<String, Any> = mapOf("is_vs" to (other != null), "mode_int" to mode.modeValue)

                    val body = mutableMapOf(
                        "users" to cardA1s,
                        "my" to cardB1,
                        "my_oii" to getOsuImprovementIndicator(me),
                        "stat" to statistics,
                        "count" to my.count,
                        "delta" to my.delta,
                        "panel" to "PM4",
                    )

                    if (cardB2 != null) {
                        body["others"] = cardB2
                    }

                    return body
                }

                else -> {
                    val my = getPPMinus2(me, myBests, -1)

                    val users = listOf(me)

                    val ppm2 = mapOf(
                        "ACC" to my.value1,
                        "PTT" to my.value2,
                        "STA" to my.value3,
                        (if (mode == MANIA) "PRE" else "STB") to my.value4,
                        "EFT" to my.value5,
                        "STH" to my.value6,
                        "OVA" to my.value7,
                        "SAN" to my.value8
                    )

                    val statistics: Map<String, Any> = mapOf("is_vs" to false, "mode_int" to mode.modeValue)

                    return mapOf(
                        "users" to users, "my" to ppm2, "stat" to statistics, "panel" to "sanity"
                    )
                }
            }
        }
    }

    override fun isHandle(event: MessageEvent, messageText: String): Boolean {
        return Instruction.PP_MINUS.matcher(messageText).find() || Instruction.PP_MINUS_VS.matcher(messageText).find() || Instruction.PP_MINUS_LEGACY.matcher(messageText).find()
    }

    override fun beforeHandle(
        event: MessageEvent,
        messageText: String,
        data: DataValue<PPMinusParam>,
    ): Boolean {
        val m1 = Instruction.PP_MINUS.matcher(messageText)
        val m2 = Instruction.PP_MINUS_VS.matcher(messageText)
        val m3 = Instruction.PP_MINUS_LEGACY.matcher(messageText)

        val isVs: Boolean
        val version: Int

        val matcher = if (m1.find()) {
            isVs = false
            version = 4
            m1
        } else if (m2.find()) {
            isVs = true
            version = 4
            m2
        } else if (m3.find()) {
            isVs = false
            version = 2
            m3
        } else return false

        val ver = if (event.subject.contactID == killerGroup && !isVs) {
            -1
        } else {
            version
        }

        data.value = getParam(event, matcher, isVs, ver)

        return true
    }

    @Throws(Throwable::class)
    override fun handleMessage(event: MessageEvent, param: PPMinusParam): ServiceCallStatistic? {
        val image = param.getPPMImage()

        try {
            event.replyAsync(image)
        } catch (e: Exception) {
            log.error("PP-：发送失败：", e)
            throw IllegalStateException.Send("PPM")
        }

        return if (param.isVs) {
            ServiceCallStatistic.builds(
                event,
                userIDs = listOf(param.me.userID, param.other!!.userID),
                modes = listOf(param.mode)
            )
        } else {
            ServiceCallStatistic.build(
                event,
                userID = param.me.userID,
                mode = param.mode
            )
        }
    }

    override fun accept(event: MessageEvent, messageText: String): PPMinusParam? {
        val m1 = OfficialInstruction.PP_MINUS.matcher(messageText)
        val m2 = OfficialInstruction.PP_MINUS_VS.matcher(messageText)
        val m3 = OfficialInstruction.PP_MINUS_LEGACY.matcher(messageText)

        val isVs: Boolean
        val version: Int

        val matcher = if (m1.find()) {
            isVs = false
            version = 4
            m1
        } else if (m2.find()) {
            isVs = true
            version = 4
            m2
        } else if (m3.find()) {
            isVs = false
            version = 2
            m3
        } else return null

        return getParam(event, matcher, isVs, version)
    }

    override fun reply(event: MessageEvent, param: PPMinusParam): MessageChain? {
        return MessageChain(param.getPPMImage())
    }


    fun PPMinusParam.getPPMImage(): ByteArray {
        val prepared = prepare(this, ppMinusDao)

        return when (version) {
            2, 4 -> imageService.getPanel(prepared.toMap(), "B1")
            else -> imageService.getPanel(prepared.toMap(), "Gamma")
        }
    }

    private fun getParam(event: MessageEvent, matcher: Matcher, isVs: Boolean = false, version: Int = 4): PPMinusParam {
        val any: String = matcher.group(FLAG_ANY) ?: ""

        // 新版解析只负责剥离玩家、模式、范围等入参；成绩条件不由 PP- 处理
        val pipeline = StripPipeline(any)
            .apply(OsuModeExtractor)
            .apply(UserIDExtractor)
            .apply(QQExtractor)
            .apply(RangeExtractor)
            .trim()

        val context = pipeline.context

        restoreColonSeparatedNames(context)

        val (meID, otherID) = resolveUserIDs(event, context, isVs)

        val mode = if (version == -1) OSU else commandUtil.getMode(context, event, meID)

        val hasRange = context.exists(ExtractType.RANGE)

        val (offset, limit) = commandUtil.getRange(
            context,
            defaultOffset = 0,
            defaultLimit = 100,
            multiple = true,
            max = 100,
        )

        val meAsync: Pair<OsuUser, List<LazerScore>>
        val otherAsync: Pair<OsuUser?, List<LazerScore>?>

        if (otherID != null) {
            val async = AsyncMethodExecutor.awaitQuad(
                { userApiService.getOsuUser(meID, mode) },
                { scoreApiService.getBestScores(meID, mode, 0, 100) },
                { userApiService.getOsuUser(otherID, mode) },
                { scoreApiService.getBestScores(otherID, mode, 0, 100) },
            )

            meAsync = async.first
            otherAsync = async.second
        } else {
            meAsync = AsyncMethodExecutor.awaitPair(
                { userApiService.getOsuUser(meID, mode) },
                { scoreApiService.getBestScores(meID, mode, 0, 100) },
            )
            otherAsync = null to null
        }

        val me = meAsync.first
        val myBests = sliceBests(me, meAsync.second, offset, limit)

        val other = otherAsync.first
        val otherBests = other?.let {
            sliceBests(it, otherAsync.second.orEmpty(), offset, limit)
        }

        return PPMinusParam(
            other != null, me, myBests, other, otherBests, mode, version,
            isSubset = hasRange,
        )
    }

    /**
     * 新版入参的玩家解析。
     *
     * 只要给出两个玩家，无论是 PM 还是 PV、无论通过分隔符 / `vs` / 双 at，都按 VS 处理：
     * - 同时 at 两位玩家时，直接取这两位玩家；
     * - `玩家A, 玩家B` / `玩家A vs 玩家B` / `玩家A:玩家B` 等分隔符写法取两位玩家。
     *
     * 只有一个玩家时，PM 和 PV 语义不同：
     * - PM：只查询这个玩家（`@` / `qq=` / `uid=` / 玩家名）；
     * - PV：发送者自己和这个玩家比较；
     * 没有指定玩家时查询发送者自己。
     */
    private fun resolveUserIDs(event: MessageEvent, context: StripContext, isVs: Boolean): Pair<Long, Long?> {
        if (event.targets.size > 1) {
            return resolveQQ(event.targets[0], event) to resolveQQ(event.targets[1], event)
        }

        if (context.exists(ExtractType.USER_ID) || context.exists(ExtractType.QQ) || event.hasAt()) {
            val target = commandUtil.getUserID(context, event, onNull = { isMyself -> throwIfNotBound(isMyself) })
                ?: throw NoSuchElementException.Player()

            if (!isVs) return target to null

            val self = getSelfUserID(event)
            return if (self != null) self to target else target to null
        }

        val text = context.separatedText.trim()

        if (text.isEmpty()) {
            val self = getSelfUserID(event) ?: throwIfNotBound(true)
            return self to null
        }

        val names = splitNames(text)

        if (names.size >= 2) {
            val first = resolveName(event, names[0])
            val second = resolveName(event, names[1])

            // 两个名字已经消费掉，剩下的残留内容不再参与解析
            context.reset("")
            return first to second
        }

        val target = commandUtil.getUserID(context, event, onNull = { isMyself -> throwIfNotBound(isMyself) })
            ?: throw NoSuchElementException.Player()

        if (isVs) {
            val self = getSelfUserID(event)
            if (self != null) return self to target
        }

        return target to null
    }

    /**
     * `REGEX_SEPARATOR_NO_SPACE` 里的 `:` / `：` 也是双人分隔符，但 OsuModeExtractor 会先把
     * `Alice:Bob` 里的 `:Bob` 当成模式。这里把「紧贴玩家名、且值不是合法模式」的冒号参数还原
     * 成名字分隔符，这样 `!pv Alice:Bob +DT` 仍然可以按两位玩家处理。
     */
    private fun restoreColonSeparatedNames(context: StripContext) {
        val modes = context[ExtractType.MODE]
        if (modes.size != 1) return

        val value = modes.single()
        if (value.toOsuMode() != DEFAULT) return

        val pattern = Regex("(\\S)[:：]\\s*${Regex.escape(value)}(?=\\s|$)")
        if (!pattern.containsMatchIn(context.rawText)) return

        context.extracted.remove(ExtractType.MODE.name)
        context.reset(context.text.trimEnd() + ": " + value)
    }

    private fun splitNames(text: String): List<String> {
        val vs = text.split(Regex("\\s+vs\\.?\\s+", RegexOption.IGNORE_CASE), limit = 2)
            .map { it.trim() }
            .filter { it.isNotEmpty() }

        if (vs.size == 2) return vs

        return text.split(REGEX_SEPARATOR_NO_SPACE)
            .map { it.trim() }
            .filter { it.isNotEmpty() }
    }

    private fun resolveName(event: MessageEvent, name: String): Long {
        val ctx = StripContext(name)
        return commandUtil.getUserID(ctx, event, onNull = { isMyself -> throwIfNotBound(isMyself) })
            ?: throw NoSuchElementException.Player()
    }

    private fun getSelfUserID(event: MessageEvent): Long? {
        return bindDao.getBindFromQQOrNull(event.sender.contactID)?.userID
    }

    private fun resolveQQ(qq: Long, event: MessageEvent): Long {
        if (qq < 0) return -qq
        return bindDao.getBindFromQQOrNull(qq)?.userID ?: throwIfNotBound(qq == event.sender.contactID)
    }

    private fun throwIfNotBound(isMyself: Boolean): Nothing {
        if (isMyself) throw BindException.NotBindException.YouNotBind()
        throw BindException.NotBindException.UserNotBind()
    }

    /**
     * PP- 只按范围对前 100 条 best 做切片，不使用 ScoreClassifier 筛选成绩。
     * 没有范围时保持原始 bests 不变。
     */
    private fun sliceBests(
        user: OsuUser,
        bests: List<LazerScore>,
        offset: Int,
        limit: Int,
    ): List<LazerScore> {
        if (offset == 0 && limit >= bests.size) return bests

        val selected = bests.drop(offset).take(limit)
        if (selected.isEmpty()) throw NoSuchElementException.BestScoreFiltered(user.username)
        return selected
    }

    companion object {
        private val log: Logger = LoggerFactory.getLogger(PPMinusService::class.java)

        /**
         * 抽取出来的存档逻辑，避免 getPPMinus2/4 内部再去碰 dao；
         * 存档本身异步进行，失败不影响面板返回。
         */
        @JvmStatic
        fun savePPMinus(param: PPMinusParam, ppMinusDao: PPMinusDao) {
            // 按范围切出来的只是临时子集，不能覆盖玩家完整最好成绩算出来的快照
            if (param.version == -1 || param.isSubset) return

            fun save(user: OsuUser, bests: List<LazerScore>) {
                if (user.statistics!!.playTime!! < 60 || user.statistics!!.playCount!! < 30) return

                AsyncMethodExecutor.asyncRunnableExecute {
                    try {
                        ppMinusDao.savePPMinus(user, bests)
                    } catch (e: Exception) {
                        log.error("PPM：数据保存失败", e)
                    }
                }
            }

            save(param.me, param.myBests)
            if (param.other != null && param.otherBests != null) {
                save(param.other, param.otherBests)
            }
        }

        /**
         * 把 dao 相关的准备全部放在 toMap 之外完成：保存数据、查询 PPM4 的周边玩家。
         * toMap 只负责拼装面板数据。
         */
        @JvmStatic
        fun prepare(param: PPMinusParam, ppMinusDao: PPMinusDao): PPMinusParam {
            savePPMinus(param, ppMinusDao)

            if (param.version != 4) return param

            val my = getSurrounding(param.me, param.myBests, ppMinusDao)
            val other = param.other?.let { getSurrounding(it, param.otherBests.orEmpty(), ppMinusDao) }

            return param.copy(
                mySurrounding = my.first,
                myDelta = my.second,
                otherSurrounding = other?.first.orEmpty(),
                otherDelta = other?.second ?: 0,
            )
        }

        private fun getSurrounding(
            user: OsuUser,
            bests: List<LazerScore>,
            ppMinusDao: PPMinusDao,
        ): Pair<List<PPMinusLite>, Int> {
            var delta = 0
            var surrounding: List<PPMinusLite>

            do {
                delta += 200
                surrounding = ppMinusDao.getSurroundingPPMinus(user, bests, delta)
            } while (delta < 3000 && surrounding.size < 50)

            return surrounding to delta
        }

        @JvmStatic
        fun getPPMinus2(user: OsuUser, bests: List<LazerScore>, version: Int = 2): PPMinus {
            if (version != -1) {
                if (user.statistics!!.playTime!! < 60 || user.statistics!!.playCount!! < 30) {
                    throw NoSuchElementException.PlayerPlayWithMode(user.username, user.mode)
                }
            }

            try {
                return PPMinus.getInstance(user.mode, user, bests)
            } catch (e: Exception) {
                log.error("PPM2：数据计算失败", e)
                throw IllegalStateException.Calculate("PPM")
            }
        }

        @JvmStatic
        fun getPPMinus4(
            user: OsuUser,
            bests: List<LazerScore>,
            surrounding: List<PPMinusLite>,
            delta: Int = 0,
        ): PPMinus4 {
            if (user.statistics!!.playTime!! < 60 || user.statistics!!.playCount!! < 30) {
                throw NoSuchElementException.PlayerPlayWithMode(user.username, user.mode)
            }

            try {
                return PPMinus4.getInstance(user, bests, surrounding, delta, user.mode)!!
            } catch (e: Exception) {
                log.error("PPM4：数据计算失败", e)
                throw IllegalStateException.Calculate("PPM4")
            }
        }

        private fun getPPMinus4Values(other: OsuUser?, minus: PPMinus4): List<Double> {
            return when (other?.userID) {
                17064371L -> List(minus.values.size) { 999.99 }
                else -> minus.values
            }
        }

        private fun getPPMinus2Values(other: OsuUser?, minus: PPMinus): List<Double> {
            return when (other?.userID) {
                17064371L -> List(8) { 999.99 }
                19673275L -> List(8) { 0.0 }
                else -> listOf(
                    minus.value1,
                    minus.value2,
                    minus.value3,
                    minus.value4,
                    minus.value5,
                    minus.value6,
                    minus.value7,
                    minus.value8,
                )
            }
        }

        /**
         * https://github.com/ferryhmm/oii/blob/main/analysis/data/01-12-2025/analysis.md
         */
        private fun getOsuImprovementIndicator(user: OsuUser): Double {
            val pp = user.pp

            val expectedPT = when (user.mode) {
                OSU, OSU_AUTOPILOT, OSU_RELAX -> {
                    -12.0 + 0.0781 * pp + 6.01E-6 * pp * pp
                }

                TAIKO, TAIKO_RELAX -> {
                    -1.08 + 0.0179 * pp + 1.65E-06 * pp * pp
                }

                CATCH, CATCH_RELAX -> {
                    -4.14 + 0.0458 * pp + 2.38E-06 * pp * pp
                }

                MANIA, MANIA_7K -> {
                    -0.601 + 0.0321 * pp + 7.69E-07 * pp * pp
                }

                DEFAULT -> -12.0 + 0.0781 * pp + 6.01E-6 * pp * pp
            }

            val playHours = user.playTime.seconds.toDouble(DurationUnit.HOURS)

            return if (playHours > 0.0) {
                expectedPT / playHours
            } else {
                0.0
            }
        }
    }
}
