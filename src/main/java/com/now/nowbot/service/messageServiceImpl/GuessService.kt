package com.now.nowbot.service.messageServiceImpl

import com.mikuac.shiro.core.BotContainer
import com.now.nowbot.dao.GroupDao
import com.now.nowbot.dao.GuessDao
import com.now.nowbot.dao.ServiceCallStatisticsDao
import com.now.nowbot.entity.Recoverable
import com.now.nowbot.entity.ServiceCallStatistic
import com.now.nowbot.model.enums.OsuGenre
import com.now.nowbot.model.enums.OsuLanguage
import com.now.nowbot.model.enums.OsuMode
import com.now.nowbot.model.enums.OsuMode.Companion.orElse
import com.now.nowbot.model.enums.OsuMode.Companion.toOsuMode
import com.now.nowbot.model.osu.Beatmapset
import com.now.nowbot.model.osu.Covers
import com.now.nowbot.model.osu.LazerScore
import com.now.nowbot.model.osu.OsuUser
import com.now.nowbot.qq.event.MessageEvent
import com.now.nowbot.qq.message.MessageChain
import com.now.nowbot.qq.message.MessageChain.MessageChainBuilder
import com.now.nowbot.qq.tencent.TencentMessageService
import com.now.nowbot.service.ImageService
import com.now.nowbot.service.MessageService
import com.now.nowbot.service.RecoverableManager
import com.now.nowbot.service.RecoverableResumeResult
import com.now.nowbot.service.RecoverableService
import com.now.nowbot.service.messageServiceImpl.GuessService.GuessGame.Hint.*
import com.now.nowbot.service.osuApiService.OsuBeatmapApiService
import com.now.nowbot.service.osuApiService.OsuCalculateApiService
import com.now.nowbot.service.osuApiService.OsuScoreApiService
import com.now.nowbot.service.osuApiService.OsuUserApiService
import com.now.nowbot.throwable.TipsException
import com.now.nowbot.throwable.botRuntimeException.NetworkException
import com.now.nowbot.util.*
import com.now.nowbot.util.StringUtil.compareSimilarity
import com.now.nowbot.util.StringUtil.standardised
import com.now.nowbot.util.command.FLAG_ID
import com.now.nowbot.util.command.FLAG_NAME
import com.now.nowbot.util.command.REGEX_SPACE_MORE
import kotlinx.coroutines.*
import org.slf4j.Logger
import org.slf4j.LoggerFactory
import org.springframework.context.event.ContextClosedEvent
import org.springframework.context.event.EventListener
import org.springframework.core.Ordered
import org.springframework.core.annotation.Order
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Service
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicIntegerArray
import java.util.concurrent.atomic.AtomicReferenceArray
import java.util.regex.Matcher
import kotlin.math.E
import kotlin.math.ln
import kotlin.math.pow
import kotlin.random.Random
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes

/**
 * 猜歌展示时使用的别名：取第一个已审核且非空的别名。
 */
private fun Beatmapset.primaryAlias(): String? =
    aliases?.firstOrNull { it.isNotBlank() }

/**
 * 猜歌面板把别名放在原本 titleUnicode 的位置展示。
 *
 * yumu-image 的猜歌面板只读取 title_unicode，因此这里不额外增加字段；
 * 未解锁时由 [GuessService.GuessGame.encrypt] 用 * 掩盖，避免直接暴露答案。
 */
private fun Beatmapset.displayUnicodeTitle(): String =
    primaryAlias() ?: titleUnicode

/**
 * 纯文字展示时使用：别名里的违禁词先和谐掉。
 */
private fun Beatmapset.displayUnicodeTitleForText(): String =
    primaryAlias()?.let { RestrictWordUtil.harmonize(it) } ?: titleUnicode

/**
 * 猜歌可接受的全部标题：罗马字标题、Unicode 标题以及别名。
 */
private fun Beatmapset.guessableTitles(): List<String> =
    buildList {
        add(title)
        add(titleUnicode)
        addAll(aliases.orEmpty())
    }.filter { it.isNotBlank() }.distinct()

/**
 * 复制一份用于渲染的成绩，只替换展示用的谱面集。
 *
 * [LazerScore.copy] 只复制主构造参数，beatmapset、beatmap 等不在主构造参数里的字段
 * 需要手动带过去，否则渲染时拿不到谱面和玩家信息。
 */
private fun LazerScore.copyForRender(beatmapset: Beatmapset): LazerScore =
    copy().apply {
        this.beatmapset = beatmapset
        this.beatmap = this@copyForRender.beatmap.copy(beatmapset = beatmapset)
        this.user = this@copyForRender.user
        this.ranking = this@copyForRender.ranking
        this.playerStat = this@copyForRender.playerStat
        this.weight = this@copyForRender.weight
        this.mods = this@copyForRender.mods
        this.rank = this@copyForRender.rank
        this.mode = this@copyForRender.mode
        this.pp = this@copyForRender.pp
    }

@Service("GUESS")
class GuessService(
    private val userApiService: OsuUserApiService,
    private val beatmapApiService: OsuBeatmapApiService,
    private val scoreApiService: OsuScoreApiService,
    private val imageService: ImageService,
    private val serviceCallStatisticsDao: ServiceCallStatisticsDao,
    private val calculateApiService: OsuCalculateApiService,
    private val groupDao: GroupDao,
    private val guessDao: GuessDao,
    private val botContainer: BotContainer,
    private val recoverableManager: RecoverableManager,
): MessageService<GuessService.GuessParam>, TencentMessageService<GuessService.GuessParam>, RecoverableService {
    private val rebootNotification = CompletableFuture<Void>()
    private val rebootNotificationStarted = AtomicBoolean(false)
    private val recoverableLock = Any()

    companion object {
        private val KALEI_DX_SCOPE = CoroutineScope(Dispatchers.IO + SupervisorJob())
        private val CURRENT_GAMES = ConcurrentHashMap<Long, GuessGame>()
        /** 已经完整恢复过的猜歌；恢复过程中的任务结束由 resume 末尾统一校准快照。 */
        private val managedRecoverableIDs = ConcurrentHashMap.newKeySet<Long>()

        // 1. 括号匹配正则（支持圆括号、方括号、尖括号等）
        private val BRACKET_REGEX = Regex("[(\\[<【{《].*?[》})\\]>】]")

        // 2. 你的特殊标记正则 (在原基础上稍作精简，去掉括号部分)
        private val SPECIAL_WORDS_REGEX = Regex(
            "(?i)\\b(" +
                    "vs\\.?|versus|feat\\.?|ft\\.?|" +
                    "c\\.?v\\.?|v\\.?o\\.?" + "|" +
                    "(?:tv|game|movie|short|long|extended|cut|spee?d\\s+up|nightcore|original)\\s+(?:size|edit|cut|ver(?:sion|\\.?)|mix)" + "|" +
                    "(?:nightcore|spee?d\\s+up)\\s+(&|and)\\s+cut\\s+ver(?:sion|\\.?)" + "|" +
                    "short|long|extended" + "|" +
                    "\\S+\\s+ver(?:sion|\\.?)" +
                    ")\\b"
        )

        private fun String.dropSuffix(): String {
            return this
                .replace(BRACKET_REGEX, "")
                .replace(SPECIAL_WORDS_REGEX, "")
                .replace(Regex("[^\\p{L}\\p{N}]"), "")
        }

        private val log: Logger = LoggerFactory.getLogger(GuessService::class.java)

        const val SIMILARITY_THRESHOLD = 0.7

        suspend fun stopAllGamesFromReboot() {
            coroutineScope {
                CURRENT_GAMES.values
                    .sortedByDescending { it.lastPlayedTime }
                    .take(10)
                    .forEach { g ->
                        launch {
                            try {
                                delay(200L.milliseconds)

                                g.event.reply(GuessReply.Restart)

                                log.info("在群组 ${g.event.subject.contactID} 的猜词游戏重启通知发送成功")
                            } catch (e: Exception) {
                                if (e is CancellationException) {
                                    ensureActive()
                                } else {
                                    log.warn("发送重启通知失败: ${e.message}")
                                }
                            }
                        }
                    }
            }
        }
    }

    // 超级稳定™ 的抗腾讯检测回复类
    open class GuessReply(private val mixin: List<List<String>>) {
        override fun toString(): String {
            return mixin.joinToString("") { mix ->
                if (mix.isNotEmpty()) {
                    mix.random()
                } else {
                    ""
                }
            }.ifEmpty { "总之这是一条回复。" }
        }

        object CannotStart: GuessReply(
            listOf(
                SORRY,
                listOf("您想要开字母吗？"),
                listOf("但是当前没有正在进行的猜歌。", "但是您想猜的对局可能已经结束了。"),
                listOf("您可以输入 !g（不附带任何其他参数）来开始一场新的猜歌。", "想要重新开始猜歌，可以输入 !g。")
            )
        )

        class UserNotFound(username: Any): GuessReply(
            listOf(
                SORRY,
                listOf("没有找到名为 $username 的玩家。"),
                listOf("或许是输错了？", "或许这是您想猜的歌名，但是没有正在进行的猜歌。")
            )
        )

        object Conflict: GuessReply(
            listOf(
                SORRY,
                listOf("您的猜歌生成晚了一步。", "需要猜的题目已经生成好了。", "您的手速还是不够快。"),
            )
        )

        object Restart: GuessReply(
            listOf(
                listOf("猜歌游戏", "本局猜歌", "正在进行的猜歌"),
                listOf("遇到服务器重启", "因为系统维护", "由于不可明说的原因"),
                listOf("被迫暂停。", "被掐掉了。", "暂时停止。"),
                listOf("将会在不久后", "一会儿后", "最快一分钟后"),
                listOf("恢复。", "完成重新加载。"),
            )
        )

        object NearingTimeout: GuessReply(
            listOf(
                listOf(
                    "猜歌即将自动结束。",
                    "很长时间没有人继续猜歌了。"
                ),
                listOf(
                    "如果还想参加，可以输入 !g 字母或歌名。",
                    "人家还想一起玩呢。"
                ),
                listOf("\n"),
                listOf(
                    "如果不知道怎么猜，可以输入 !g #序号 来获取提示。但要注意这样可能会损失得分。",
                    "如果不想猜，可以输入 !gg 来关闭。也可以等待它自行关闭。"
                ),
            )
        )

        object Timeout: GuessReply(
            listOf(
                listOf(
                    "由于长时间无人操作，",
                    "由于不想被冷群，"
                ),
                listOf(
                    "猜歌已经自动结束。",
                    "猜歌已经被终止。"
                ),
                listOf("\n"),
                listOf(
                    "期待您的下次游玩！",
                    "感谢您的支持。"
                ),
            )
        )

        object Guessed: GuessReply(
            listOf(
                listOf(
                    "这张谱面已经被猜出来了，", "你想获取别人已经拿走的得分吗？", "不要重复猜了，"
                ),
                IDIOT
            )
        )

        object ManyTips: GuessReply(
            listOf(
                listOf(
                    "已经给了你足够多的提示了，", "你需要我把答案直接喂给你吗？", "已经是我奶奶都能猜出来的难度了，"
                ),
                IDIOT
            )
        )

        class Almost(indexes: List<Int>): GuessReply(
            listOf(
                listOf("这个结果和第 ${indexes.joinToString("、") { i -> (i + 1).toString() }} 首歌曲的正确答案很像呢。"),
                listOf("\n"),
                listOf(
                   "差一点点就能猜中了。", "正确答案就在眼前。再多想想？", "再多打几个字符，或许就猜出来了呢。"
                )
            )
        )

        object Contains: GuessReply(
            listOf(
                SORRY,
                listOf("虽然和正确答案差了很多，", "虽然没有猜中歌曲，"),
                listOf("但是某个答案里包含了这段字符。", "但是这应该是某个答案的一部分。")
            )
        )

        object Incorrect: GuessReply(
            listOf(
                SORRY,
                listOf(
                    "没有猜中歌曲呢。", "根本毫不相关嘛。", "好像不是这个答案呢。", "与正确答案相去甚远。", "我很难看出这和哪个答案比较相似。"
                )
            )
        )

        object IncorrectMuch: GuessReply(
            listOf(
                listOf(
                    "开了这么多都猜不中，真是", "还是乖乖认输吧，", "要不要来点提示？"
                ),
                IDIOT
            )
        )

        object Correct: GuessReply(
            listOf(
                listOf(
                    "真不愧是行家啊。",
                    "您已经猜中以下谱面：",
                    "其中一个答案已经展现。",
                    "您已经参悟了其中的真谛。",
                    "某个结果已为您揭晓：",
                    "您与这首曲子达成了全完同步。",
                    "您的曲库储备比我想象中要深厚得多。",
                    "看来这点难度还不够您塞牙缝的：",
                    "我决定拜您为师！",
                )
            )
        )

        object Initializing: GuessReply(
            listOf(
                listOf("正在", "即将", "马上"),
                listOf("生成题目", "抓捕小猪", "构思野史", "思考人生", "刷 PP", "氛围编程", "联系 peppy", "调试 OpenClaw", "给你擦皮鞋", "接入神经网络"),
                listOf("...")
            )
        )

        class Start(val username: String, val mode: OsuMode, val size: Int): GuessReply(
            listOf(
                listOf("猜歌开始！", "生成完成！", "游戏开始！"),
                listOf("\n"),
                listOf("当前将选用 $username 的 ${mode.fullName} 模式下，最好成绩中的 $size 张谱面。")
            )
        )

        object MustGuess: GuessReply(
            listOf(
                listOf("你倒是猜啊？", "就算你求我，我也不会直接告诉你答案的。"),
                listOf("\n"),
                listOf("如果想放弃的话，", "听好了，${IDIOT.random()}"),
                listOf("\n"),
                listOf("输入 !gg，再输入 OK 就可以放弃猜歌了。"),
                listOf("\n"),
                listOf("你也可以等待一会儿，猜歌会因为超时而结束。")
            )
        )

        object StopCheck: GuessReply(
            listOf(
                listOf(
                    "您确定要结束当前的猜歌吗？",
                    "您真的要马上结束吗？"
                ),
                listOf(
                    "再考虑一下？",
                    "人家还想一起玩呢。"
                ),
                listOf("\n"),
                listOf(
                    "发送 OK 就能忍痛离开。",
                    "发送 OK 就可以主动放弃。"
                ),
            )
        )

        object Bingo: GuessReply(
            listOf(
                listOf(
                    "一击即中！", "一\uD83D\uDC14\uD83D\uDC14中！",
                    "这么厉害！？", "这么强？！", "？！文厶虽！？", "？！强强！？", "holy sh*t?!", "！？弓虽弓？！"
                )
            )
        )

        object Cheat: GuessReply(
            listOf(
                listOf("不要投机取巧，", "不要蒙混过关，", "收起你的小巧思，", "收起你的小伎俩，", "别想逃课哦，"),
                IDIOT
            )
        )

        companion object {
            // 后面这三个是猪
            val IDIOT: List<String> = listOf(
                "小笨蛋！", "杂鱼！", "小猪！", "\uD83D\uDC37！", "\uD83D\uDC16！", "\uD83D\uDC3D！"
            )

            val SORRY: List<String> = listOf(
                "很可惜，", "很抱歉，", "遗憾的是，", "非常抱歉，", "讲真，"
            )

            // val PREFIX = listOf("", "诶，", "那个... ", "报告！", "呜呜，", "提醒一下：")
        }
    }

    sealed class GuessParam {
        data class GuessStartParam(
            val user: OsuUser,
            val scores: List<LazerScore>,
            val size: Int = 10,
            val mode: OsuMode = user.mode,
        ): GuessParam()

        data object GuessEndParam: GuessParam()

        data class GuessOpenParam(val char: Char): GuessParam()

        data class GuessingParam(val result: String, val select: Int? = null): GuessParam()

        data class GuessTipParam(val select: Int? = null): GuessParam()
    }

    @Scheduled(fixedRate = 60000)
    fun cleanUpOvertimeGames() {
        if (CURRENT_GAMES.isEmpty()) return

        val iterator = CURRENT_GAMES.entries.iterator()
        while (iterator.hasNext()) {
            val entry = iterator.next()
            val game = entry.value

            if (game.nearingTimeout && !game.reminded.get()) {
                game.event.replyAsync(GuessReply.NearingTimeout)
                game.reminded.set(true)
            }

            if (game.timeout) {
                iterator.remove()
                onGameFinished(game)

                // 结算需要渲染并上传结果图，比较耗时，不能卡住共用的调度线程
                KALEI_DX_SCOPE.launch {
                    runCatching {
                        game.event.saveAndReplyDone(game, GuessReply.Timeout)
                    }.onFailure { e ->
                        log.warn("猜歌超时结算失败：${e.message}", e)
                    }
                }
            }
        }
    }

    data class Guesser(val guesserID: Long, val groupID: Long, val reward: Int, val beatmapID: Long)

    data class GuessState(
        val games: List<GuessGameSnapshot> = emptyList(),
    )

    /**
     * 猜歌任务的停机快照。
     *
     * 不保存 [LazerScore] 本身，只保存 BP 所有者和对应的 scoreID；
     * 恢复时重新拉取 BP，再按 scoreID（必要时用 beatmapID）映射回来。
     */
    data class GuessGameSnapshot(
        val groupID: Long = 0L,
        val botID: Long? = null,
        val senderID: Long = 0L,
        val senderName: String? = null,
        val userID: Long = 0L,
        val username: String = "",
        /** OsuMode.modeValue，猜歌只会用到 0-3 */
        val mode: Byte = -1,
        val scoreIDs: List<Long> = emptyList(),
        val beatmapIDs: List<Long> = emptyList(),
        val artist: Boolean = false,
        val unicode: Boolean = false,
        val revealedLetters: String = "",
        val standardisedLetters: List<String> = emptyList(),
        val decrypted: List<Int> = emptyList(),
        val rewards: List<Int> = emptyList(),
        val results: List<Guesser?> = emptyList(),
        val startTime: Long = 0L,
        val lastPlayedTime: Long = 0L,
        val reminded: Boolean = false,
    )

    data class GuessGame(
        val user: OsuUser,
        val scores: List<LazerScore>,

        val event: MessageEvent,

        val artist: Boolean,
        val unicode: Boolean,

        val mode: OsuMode = user.mode,
        val startTime: LocalDateTime = LocalDateTime.now(),
    ) {
        /** 从数据库快照恢复出来时所属的 Recoverable 记录；运行期间新建的游戏为空。 */
        var recoverableID: Long? = null

        val revealedLetters: ConcurrentHashMap.KeySetView<Char, Boolean> = ConcurrentHashMap.newKeySet<Char>()
        val standardisedLetters: ConcurrentHashMap.KeySetView<String, Boolean> = ConcurrentHashMap.newKeySet<String>()

        private val size = scores.size

        // 使用 AtomicIntegerArray
        val decrypted = AtomicIntegerArray(IntArray(size) { Hint.ALL_LOCKED })
        val rewards = AtomicIntegerArray(IntArray(size) { 100 })
        val results = AtomicReferenceArray<Guesser?>(size)

        fun getAllResults(): List<Guesser?> {
            return (0 until size).map { results.get(it) }
        }

        fun getAllDecrypted(): List<Int> {
            return (0 until size).map { decrypted.get(it) }
        }

        fun setAllDecrypted(value: Int) {
            return (0 until size).forEach { decrypted.set(it, value) }
        }

        var lastPlayedTime: LocalDateTime = startTime

        var reminded: AtomicBoolean = AtomicBoolean(false)

        val nearingTimeout: Boolean
            get() = lastPlayedTime.plusMinutes(5).isBefore(LocalDateTime.now())

        val timeout: Boolean
            get() = lastPlayedTime.plusMinutes(10).isBefore(LocalDateTime.now())

        fun update() {
            this.lastPlayedTime = LocalDateTime.now()
            this.reminded.set(false)
        }

        enum class Hint {
            RANKED_OR_UPDATED_TIME,
            SOURCE_OR_TAG,
            LANGUAGE,
            GENRE,
            DIFFICULTY_NAME,
            ARTIST,
            CREATOR,
            AUDIO,
            COVER,

            ;

            val mask: Int get() = 1 shl this.ordinal

            companion object {
                val ALL_LOCKED: Int = entries.fold(0) { acc, hint -> acc or hint.mask }

                fun isLocked(mask: Int, hint: Hint): Boolean = (mask and hint.mask) != 0

                fun unlock(mask: Int, hint: Hint): Int = mask and hint.mask.inv()

                fun getRemaining(mask: Int): List<Hint> = entries.filter { isLocked(mask, it) }
            }
        }

        fun reward(index: Int): Int {
            val currentMask = decrypted[index]

            if (currentMask < 0) return 0

            val guessedHints = entries.size - Hint.getRemaining(currentMask).size
            val baseScore = 100 shr guessedHints

            val score = scores[index]

            val uniqueChars = (if (unicode) {
                score.beatmapset.displayUnicodeTitle()
            } else {
                score.beatmapset.title
            }).toCharArray()
                .map { it.toString().standardised() }
                .toSet()

            val totalCharsCount = uniqueChars.size

            val revealedCount = uniqueChars.count { it in standardisedLetters }

            val visibilityFactor = if (totalCharsCount > 0) {
                (totalCharsCount - revealedCount).toDouble() / totalCharsCount
            } else {
                1.0
            }

            // 3 个不重复字符：0.3，6 个：1.0， 10 个：1.34
            val titleLengthIndex = (0.5 * ln(uniqueChars.size.coerceIn(3, 20) - 2.0) + 0.3).coerceIn(0.3, 1.5)

            // 3. 最终得分 = 基准分 * 隐藏比例
            return (baseScore * visibilityFactor * titleLengthIndex).toInt().coerceAtLeast(0)
        }

        fun tip(index: Int, beatmapApiService: OsuBeatmapApiService): MessageChain {
            val currentMask = decrypted[index]

            if (currentMask < 0) {
                throw TipsException(GuessReply.Guessed)
            }

            val remaining = Hint.getRemaining(currentMask)

            if (remaining.size <= 2) {
                throw TipsException(GuessReply.ManyTips)
            }

            val hint = remaining.random()
            decrypted.set(index, Hint.unlock(currentMask, hint))

            return buildHintMessage(index, hint, beatmapApiService)
        }

        private fun buildHintMessage(index: Int, hint: Hint, beatmapApiService: OsuBeatmapApiService): MessageChain {
            val s = scores[index].beatmapset
            val b = scores[index].beatmap

            val i = index + 1

            return when (hint) {
                RANKED_OR_UPDATED_TIME -> if (s.rankedDate != null) {
                    MessageChain("谱面 #$i 的上架时间为：${s.rankedDate!!.format(DateTimeFormatter.ofPattern("yyyy-MM-dd"))}")
                } else {
                    MessageChain("谱面 #$i 的上次更新时间为：${s.lastUpdated.format(DateTimeFormatter.ofPattern("yyyy-MM-dd"))}")
                }

                SOURCE_OR_TAG -> if (s.source.isEmpty()) {
                    // 标签按原顺序保留，随机取一个长度为 5 的连续窗口（不足 5 个则全取），像滑动视角一样
                    val tags  = s.tags.split(REGEX_SPACE_MORE).filter { it.isNotBlank() }
                    val size  = minOf(5, tags.size)
                    val start = if (tags.size <= size) 0 else Random.nextInt(tags.size - size + 1)

                    if (size == 0) {
                        MessageChain("谱面 #$i 没有来源，也没有标签。")
                    } else {
                        MessageChain("谱面 #$i 没有来源。它的部分标签是：${
                            tags.subList(start, start + size).joinToString(", ")
                        }。")
                    }
                } else {
                    MessageChain("谱面 #$i 的来源是 ${s.source}。")
                }
                LANGUAGE -> MessageChain("谱面 #$i 的语言是 ${OsuLanguage.getFormalName(s.languageID)}。")
                DIFFICULTY_NAME -> MessageChain("谱面 #$i 的难度名是 ${b.difficultyName}。")
                GENRE -> MessageChain("谱面 #$i 的风格是 ${OsuGenre.getFormalName(s.genreID)}。")
                ARTIST -> MessageChain("谱面 #$i 的艺术家是 ${s.artistUnicode}。")
                CREATOR -> if (b.owners.isNullOrEmpty()) {
                    MessageChain("谱面 #$i 的创建者是 ${s.creator}。")
                } else {
                    MessageChain("谱面 #$i 的谱师是 ${b.owners!!.joinToString(", ") { it.username }}。")
                }
                AUDIO -> if (s.availability.downloadDisabled){
                    MessageChain("谱面 #$i 貌似有版权限制。")
                } else {
                    val data = beatmapApiService.getVoice(s.beatmapsetID)

                    if (data != null) {
                        MessageChainBuilder().addVoice(data).build()
                    } else {
                        MessageChain("""
                            下载谱面 #$i 的音频失败了。给你个其他的提示：
                            它的难度是 ${"%.2f".format(b.starRating)}。
                        """.trimIndent())
                    }
                }
                COVER -> {
                    val image = beatmapApiService.getCover(s.covers, Covers.Companion.CoverType.COVER)

                    if (image != null) {
                        MessageChain("谱面 #$i 的背景图片是：", image)
                    } else {
                        MessageChain("""
                            下载谱面 #$i 的背景图片失败了。给你个其他的提示：
                            它${if (s.video) "有" else "没有"}视频，并且${if (s.storyboard) "有" else "没有"}故事板。
                        """.trimIndent())
                    }
                }
            }
        }

        /**
         * 当自动触发时，会返回 null，并且执行 onAutoDecrypted
         */
        fun reveal(char: Char, onAutoDecrypted: (List<Int>) -> Unit = {}): Boolean? {
            update()

            val c = char.lowercaseChar()

            val std = c.toString().standardised()

            if (c.isWhitespace() || standardisedLetters.contains(std)) {
                return false
            }

            revealedLetters.add(c)
            standardisedLetters.add(std)

            val autoDecryptedIndices = mutableListOf<Int>()

            scores.forEachIndexed { i, score ->
                if (decrypted[i] >= 0) {
                    val s = score.beatmapset

                    val titleRevealed = isFullyRevealed(s.title)
                    val unicodeRevealed = unicode && isFullyRevealed(s.titleUnicode)
                    val aliasRevealed = s.aliases.orEmpty().any { alias ->
                        alias.isNotBlank() &&
                                alias.any { it.isLetterOrDigit() } &&
                                isFullyRevealed(alias, includeUnicodeCharacters = true)
                    }

                    if (titleRevealed || unicodeRevealed || aliasRevealed) {
                        rewards.set(i, reward(i))
                        decrypted.set(i, -1)
                        autoDecryptedIndices.add(i)
                    }
                }
            }

            if (autoDecryptedIndices.isNotEmpty()) {
                onAutoDecrypted(autoDecryptedIndices)
                return null
            }

            return true
        }

        private fun isFullyRevealed(text: String, includeUnicodeCharacters: Boolean = false): Boolean {
            val validText = text.replace(
                if (includeUnicodeCharacters) Regex("[^\\p{L}\\p{N}]") else Regex("[^a-zA-Z0-9]"),
                ""
            )

            if (validText.isEmpty()) return true

            val revealedCount = validText.count { c ->
                val std = c.toString().standardised()
                std in standardisedLetters
            }

            return revealedCount >= validText.length * 0.9
        }

        fun encrypt(text: String): String {
            val charArray = text.toCharArray()

            val protectedSymbols = setOf('(', ')', '[', ']', '{', '}', '（', '）', '【', '】', '.')

            for (i in charArray.indices) {
                val c = charArray[i]

                // 1. 如果是空格，原样保留
                if (c.isWhitespace()) continue

                // 2. 如果是括号类符号，原样保留
                if (protectedSymbols.contains(c)) continue

                // 3. 核心加密逻辑
                val std = c.toString().standardised()

                // 如果该字符还没被猜出来（不在已解锁集合中），则加密为 #
                if (std !in standardisedLetters) {
                    charArray[i] = '*'
                }
            }

            return String(charArray)
        }

        enum class GuessResultStatus {
            NOT_CLOSE, CONTAINS, ALMOST, DECRYPTED
        }

        fun guess(text: String): List<Pair<Int, GuessResultStatus>> {
            update()

            val processedInput = text.dropSuffix()
            val matchResults = mutableListOf<Pair<Int, GuessResultStatus>>()

            // 1. 收集所有非 NOT_CLOSE 的结果
            for ((i, b) in scores.withIndex()) {
                if (decrypted[i] < 0) continue // 已经解开的跳过

                val s = b.beatmapset

                // 罗马音标题、Unicode 标题和别名都算作可猜中的标题
                val bestStatus = s.guessableTitles()
                    .map { evaluate(it, processedInput) }
                    .maxOrNull() ?: GuessResultStatus.NOT_CLOSE

                if (bestStatus != GuessResultStatus.NOT_CLOSE) {
                    matchResults.add(i to bestStatus)
                }
            }

            // 2. 结算逻辑：只有触发 DECRYPTED (或你设定的其他标准) 才算真正解开
            matchResults.forEach { (index, status) ->
                if (status == GuessResultStatus.DECRYPTED) {
                    rewards.set(index, reward(index))
                    decrypted.set(index, -1)
                }
            }

            // 3. 将包含状态的结果返回给外层，方便 UI 做提示 (比如高亮 ALMOST 的题目)
            return matchResults
        }

        private fun evaluate(title: String, input: String): GuessResultStatus {
            val processedTitle = title.dropSuffix()

            if (processedTitle.equals(input, ignoreCase = true)) {
                return GuessResultStatus.DECRYPTED
            }

            // 3. 长词处理：相似度与包含关系并重
            val similarity = processedTitle.compareSimilarity(input)

            val contains = processedTitle.contains(input, ignoreCase = true)

            return when (input.length) {
                in 10..Int.MAX_VALUE -> when {
                    similarity >= 0.5 -> GuessResultStatus.DECRYPTED
                    similarity >= 0.3 -> GuessResultStatus.ALMOST
                    contains -> GuessResultStatus.CONTAINS
                    else -> GuessResultStatus.NOT_CLOSE
                }

                in 5..10 -> when {
                    similarity >= 0.6 -> GuessResultStatus.DECRYPTED
                    similarity >= 0.4 -> GuessResultStatus.ALMOST
                    contains -> GuessResultStatus.CONTAINS
                    else -> GuessResultStatus.NOT_CLOSE
                }

                else -> when {
                    similarity >= 0.8 -> GuessResultStatus.DECRYPTED
                    similarity >= 0.6 -> GuessResultStatus.ALMOST
                    contains -> GuessResultStatus.CONTAINS
                    else -> GuessResultStatus.NOT_CLOSE
                }
            }
        }

        private val isSettled = AtomicBoolean(false)

        val done: Boolean
            get() = getAllDecrypted().all { it < 0 }

        fun trySettle(): Boolean {
            return done && isSettled.compareAndSet(false, true)
        }

        fun decryptAll() {
            update()

            setAllDecrypted(-1)
        }

        fun getHintForSpecialWords(input: String): String {
            val matchedMark = SPECIAL_WORDS_REGEX.find(input)?.value?.trim('(', ')', '[', ']', ' ', '~', '-')
                ?: return GuessReply.Cheat.toString()

            val indices = scores.mapIndexedNotNull { index, score ->
                val isDecrypted = decrypted[index] < 0
                if (isDecrypted) return@mapIndexedNotNull null

                val s = score.beatmapset
                // 检查标题、原名或别名中是否包含玩家输入的那个标记
                val hasMark = s.guessableTitles().any {
                    it.contains(matchedMark, ignoreCase = true)
                }

                if (hasMark) index + 1 else null
            }

            return if (indices.isNotEmpty()) {
                """
                    ${GuessReply.Cheat}
                    不过，这里确实有 ${indices.size} 个题目符合这条匹配。
                """.trimIndent()
            } else {
                """
                    ${GuessReply.Cheat}这里没有 $matchedMark。
                    ${listOf("大叔", "大姐姐", "小笨蛋", "小猪").random()}下次还是换个词猜吧。
                """.trimIndent()
            }
        }

        fun getTextMessage(): MessageChain {
            val builder = StringBuilder()

            for (i in scores.indices) {
                val score = scores[i]

                if (decrypted[i] < 0) {
                    val set = score.beatmapset

                    val decrypt = if (unicode) {
                        set.artistUnicode + " - " + set.displayUnicodeTitleForText()
                    } else {
                        set.artist + " - " + set.title
                    }

                    builder.append("${i + 1}: ").append(decrypt)

                    // 绘图模块失效时，保底文字里的已猜出歌曲需要展示它的全部别名。
                    // 别名可能包含违禁词，展示前统一和谐。
                    val aliases = set.aliases.orEmpty()
                        .filter { it.isNotBlank() }
                        .map { RestrictWordUtil.harmonize(it) }

                    if (aliases.isNotEmpty()) {
                        builder.append(" ｜ 别名：").append(aliases.joinToString("、"))
                    }

                    builder.append('\n')
                } else {
                    val artist = if (this.artist) {
                        if (unicode) {
                            score.beatmapset.artistUnicode
                        } else {
                            score.beatmapset.artist
                        }.let { encrypt(it) } + " - "
                    } else {
                        ""
                    }

                    builder.append("${i + 1}: ").append(artist)

                    val title = if (unicode) {
                        score.beatmapset.displayUnicodeTitle()
                    } else {
                        score.beatmapset.title
                    }.let { encrypt(it) }

                    builder.append(title).append('\n')
                }
            }

            return MessageChain(builder.toString())
        }

        fun toMap(): Map<String, Any> {
            return mapOf(
                "user" to user,
                "scores" to scores.mapIndexed { i, score ->
                    val s = score.beatmapset
                    val b = score.beatmap

                    if (decrypted[i] >= 0) {
                        mapOf(
                            "beatmapset" to mapOf(
                                "id" to s.beatmapsetID,
                                "title" to encrypt(s.title),
                                "title_unicode" to encrypt(s.displayUnicodeTitle()),
                                "artist" to encrypt(s.artist),
                                "artist_unicode" to encrypt(s.artistUnicode),
                                "creator" to encrypt(s.creator),

                                "covers" to s.covers,
                            ),

                            "beatmap" to mapOf(
                                "version" to encrypt(b.difficultyName),

                                "id" to b.beatmapID,
                                "difficulty_rating" to b.starRating,
                                "ranked" to b.ranked,
                                "status" to b.status,
                            )

                        )
                    } else {
                        if (s.aliases != null) {
                            // 别名只通过 title_unicode 的位置展示，不让 yumu-image
                            // 的通用别名逻辑再显示一次；解密后直接展示完整别名。
                            val displaySet = s.copy(
                                titleUnicode = s.displayUnicodeTitle(),
                                aliases = null,
                            )
                            score.copyForRender(displaySet)
                        } else {
                            score
                        }
                    }
                },
                "letters" to revealedLetters.toSet(),
                "decrypted" to getAllDecrypted(),

                "artist" to artist,
                "unicode" to unicode,
            )
        }
    }

    override fun isHandle(event: MessageEvent, messageText: String): Boolean {
        return Instruction.GUESS.matcher(messageText).find() || Instruction.GUESS_GIVE_UP.matcher(messageText).find()
    }

    override fun beforeHandle(
        event: MessageEvent,
        messageText: String,
        data: MessageService.DataValue<GuessParam>
    ): Boolean {
        val matcher = Instruction.GUESS.matcher(messageText)
        val matcher2 = Instruction.GUESS_GIVE_UP.matcher(messageText)

        if (matcher.find()) {
            val isGuessing = CURRENT_GAMES.keys.contains(event.subject.contactID)

            data.value = getParam(event, matcher, isGuessing)
            return true
        } else if (matcher2.find()) {
            data.value = GuessParam.GuessEndParam
            return true
        }

        return false
    }

    override fun handleMessage(
        event: MessageEvent,
        param: GuessParam
    ): ServiceCallStatistic? {
        val groupID = event.subject.contactID
        val game = CURRENT_GAMES[groupID]

        when(param) {
            is GuessParam.GuessingParam -> {
                if (game == null) {
                    throw TipsException("猜歌异常：没有找到这个猜歌信息。")
                }

                val hasSpecialWords = SPECIAL_WORDS_REGEX.containsMatchIn(param.result)

                if (hasSpecialWords) {
                    val cores = param.result.dropSuffix()

                    if (cores.length < 3) {
                        event.replyAsync(game.getHintForSpecialWords(param.result))
                        return null
                    }
                }

                val result = game.guess(param.result)

                val decrypted = result.filter { it.second == GuessGame.GuessResultStatus.DECRYPTED }
                val almost = result.filter { it.second == GuessGame.GuessResultStatus.ALMOST }
                val contains = result.filter { it.second == GuessGame.GuessResultStatus.CONTAINS }

                when {
                    decrypted.isNotEmpty() -> {
                        handleDecrypted(game, event, GuessReply.Correct.toString(), decrypted.map { it.first })
                    }

                    almost.isNotEmpty() -> {
                        throw TipsException(GuessReply.Almost(almost.map { it.first }))
                    }

                    contains.isNotEmpty() -> {
                        throw TipsException(GuessReply.Contains)
                    }

                    else -> {
                        val reply = if (game.revealedLetters.size <= 8) {
                            GuessReply.Incorrect
                        } else {
                            GuessReply.IncorrectMuch
                        }
                        throw TipsException(reply)
                    }
                }
            }

            is GuessParam.GuessStartParam -> {
                if (game != null) {
                    throw TipsException("当前有正在进行中的猜歌，请等待此猜歌流程结束。")
                }

                event.replyAsync(GuessReply.Initializing)

                // 之前已经猜过的歌曲 set ID
                val history = serviceCallStatisticsDao.getLast10BeatmapsetIDs(
                    groupID, "GUESS", LocalDateTime.now().minusMonths(3)
                )

                val frequencyMap = history.groupingBy { it }.eachCount()

                val selected = param.scores
                    .filter { score ->
                        val set = score.beatmapset

                        fun getCoreLength(text: String): Int {
                            val onlyCore = text.replace(SPECIAL_WORDS_REGEX, "")
                            return onlyCore.replace(Regex("[^\\p{L}\\p{N}]"), "").length
                        }

                        val coreLen = getCoreLength(set.title)
                        val coreLenUnicode = getCoreLength(set.titleUnicode)

                        // 要求核心长度必须大于 2，否则这歌太难猜（全是标记）或者太容易误触
                        maxOf(coreLen, coreLenUnicode) in 3..30
                    }
                    // 先将 score 和它的固定随机权重绑定在一起
                    .map { score ->
                        val count = frequencyMap[score.beatmapset.beatmapsetID] ?: 0
                        val penalty = ln(E + count * 2)
                        val weight = Random.nextDouble().pow(penalty)
                        score to weight
                    }
                    .sortedByDescending { it.second }
                    .map { it.first }
                    .let { sortedList ->
                        val result = mutableListOf<LazerScore>()
                        for (s in sortedList) {
                            if (result.size >= 10) break

                            val currentTitle = s.beatmapset.title

                            // 检查是否与已加入结果集的标题太像
                            val isTooSimilar = result.any { existing ->
                                currentTitle.compareSimilarity(existing.beatmapset.title) > SIMILARITY_THRESHOLD
                            }

                            if (!isTooSimilar) {
                                result.add(s)
                            }
                        }
                        result
                    }
                    .shuffled()

                if (selected.size < 8) {
                    throw TipsException("能够作为猜歌题目的最好成绩数量不够呢...")
                }

                beatmapApiService.applyBeatmapExtend(selected)
                calculateApiService.applyStarToScores(selected)
                beatmapApiService.applyAlias(selected)

                val game = GuessGame(
                    param.user, selected,
                    event = event,
                    artist = false,
                    unicode = false,
                    mode = param.mode,
                )

                val maybePrevious = CURRENT_GAMES.putIfAbsent(groupID, game)

                if (maybePrevious != null) {
                    throw TipsException(GuessReply.Conflict)
                }

                event.replyGuess(game, GuessReply.Start(param.user.username, param.user.mode, selected.size))
            }

            is GuessParam.GuessEndParam -> {
                if (game == null) {
                    throw TipsException("无法结束不存在的猜歌。")
                }

                /*
                if (game.event.sender.contactID != event.sender.contactID && !Permission.isGroupAdmin(event)) {
                    throw TipsException(GuessReply.MustGuess)
                }

                 */

                val receipt = event.reply(GuessReply.StopCheck)
                receipt.recallIn(30 * 1000)

                val lock = AsyncMessageUtil.getLock(event, 30 * 1000)

                val ev = lock.await()

                if (ev != null && ev.rawMessage.contains("OK", ignoreCase = true)) {
                    ev.saveAndReplyDone(game)
                } else {
                    receipt.recall()
                }

                // 照常进行
            }

            is GuessParam.GuessOpenParam -> {
                if (game == null) throw TipsException("猜歌异常：没有找到这个猜歌信息。")

                val revealed = game.reveal(param.char) { result ->
                    handleDecrypted(game, event, "以下谱面已自动解开：", result)
                }

                if (revealed == false) {
                    throw TipsException("""
                        已经猜过 ${param.char} 了。
                        猜过的字母：${game.revealedLetters.joinToString(", ")}
                    """.trimIndent())
                } else if (revealed != null) {
                    event.replyGuess(game, "当前已开字母：${game.revealedLetters.joinToString(", ")}")
                }
            }

            is GuessParam.GuessTipParam -> {
                if (game == null) throw TipsException("猜歌异常：没有找到这个猜歌信息。")
                if (param.select == null) throw TipsException("想要全部的提示？门都没有！")

                if (param.select !in 0..game.scores.size) throw TipsException("你选中了棍木。")

                val message = game.tip(param.select, beatmapApiService)

                event.replyAsync(message)
            }
        }

        return null
    }

    private fun handleDecrypted(
        game: GuessGame,
        event: MessageEvent,
        tip: String = "以下谱面已自动解开：",
        result: List<Int>
    ) {
        val reply = StringBuilder("$tip\n\n")

        var rewards = 0
        var bingo = false

        result.forEachIndexed { i, r ->
            val b = game.scores[r]
            val set = b.beatmapset

            val displayUnicode = set.displayUnicodeTitle()
            val textUnicode = set.displayUnicodeTitleForText()

            val title = if (game.unicode) displayUnicode else set.title

            val additional = if (set.title.compareSimilarity(textUnicode) < SIMILARITY_THRESHOLD) {
                " (${set.title})"
            } else {
                ""
            }

            val decrypt =
                "${set.artistUnicode} - $textUnicode" + additional

            reply.append("#${r + 1}: $decrypt")

            if (i < result.size - 1) reply.append('\n')

            val isLuckyGuess = game.standardisedLetters.isEmpty() || (
                    title.replace(Regex("[^a-zA-Z0-9]"), "").all { c ->
                        val std = c.toString().standardised()

                        std !in game.standardisedLetters
                    })

            if (isLuckyGuess) {
                bingo = true
            }

            rewards += game.rewards.get(r)

            val guesser = Guesser(event.sender.contactID, event.subject.contactID, rewards, b.beatmapID)

            game.results.set(r, guesser)
        }

        if (bingo) {
            reply.append("\n\n${GuessReply.Bingo}")
        } else {
            reply.append("\n")
        }

        reply.append("\n得分：${rewards}")

        // replyGuess 是同步发送：这里返回时，结果图那条消息已经真正发到群里了。
        // 因此后面的「猜歌结束。」天然排在结果图之后，不会再被抢先。
        event.replyGuess(game, reply.toString())

        if (game.trySettle()) {
            event.saveAndReplyDone(game, "猜歌结束。", noGuess = true)
        }
    }

    fun getParam(event: MessageEvent, matcher: Matcher, isGuessing: Boolean = false): GuessParam {
        if (!isGuessing) {
            return getStartParam(event, matcher)
        }

        return getOtherParam(matcher)
    }

    fun getStartParam(event: MessageEvent, matcher: Matcher): GuessParam {
        val mode = InstructionUtil.getMode(matcher, groupDao.getGroupMode(event))

        val userID = UserIDUtil.getUserIDWithoutRange(event, matcher, mode)

        if (userID != null) {
            val (user, scores) = AsyncMethodExecutor.awaitPair(
                { userApiService.getOsuUser(userID, mode.data!!) },
                { scoreApiService.getBestScores(userID, mode.data!!) },
            )

            return GuessParam.GuessStartParam(user, scores, mode = mode.data.orElse(user.mode))
        } else {

            val user = runCatching {
                InstructionUtil.getUserWithoutRange(event, matcher, mode)
            }.onFailure { e ->
                if (e is NetworkException.UserException) {
                    val maybeUsername = matcher.group(FLAG_NAME) ?: ""

                    if (maybeUsername.length <= 1) {
                        throw TipsException(GuessReply.CannotStart)
                    } else {
                        throw TipsException(GuessReply.UserNotFound(maybeUsername))
                    }
                }
            }.getOrThrow()

            val scores = scoreApiService.getBestScores(user.userID, mode.data!!)

            return GuessParam.GuessStartParam(user, scores, mode = mode.data.orElse(user.mode))
        }
    }

    fun getOtherParam(matcher: Matcher): GuessParam {
        val anything = (matcher.group(FLAG_NAME) ?: "").trim()
        val select = (matcher.group(FLAG_ID) ?: "").trim().toIntOrNull()

        return if (select != null && anything.isEmpty()) {
            GuessParam.GuessTipParam(select - 1)
        } else if (anything.isEmpty()) {
            throw TipsException(GuessReply.MustGuess)
            // GuessParam.GuessEndParam
        } else if (anything.length == 1) {
            GuessParam.GuessOpenParam(anything[0])
        } else {
            GuessParam.GuessingParam(anything, select?.let { it - 1 })
        }
    }

    /**
     * 发送猜歌面板。
     *
     * 这里刻意使用同步发送（[reply] 而不是 [replyAsync]）：图片消息需要渲染 + base64 上传，
     * 耗时天然远大于一条纯文本消息。如果异步发送，调用方紧接着再发一条文字（比如「猜歌结束。」），
     * 文字几乎必定先于图片到达，顺序就反了。
     *
     * 需要异步执行时，由调用方自己放进协程 / 虚拟线程，确保同一串消息在同一个执行流里依次发送。
     */
    private fun MessageEvent.replyGuess(game: GuessGame, text: Any? = null) {
        val content = text?.toString()?.takeIf { it.isNotBlank() }

        runCatching {
            val image = imageService.getPanel(game.toMap(), "A8")

            if (content != null) {
                reply(image, content)
            } else {
                reply(image)
            }
        }.onFailure { e ->
            log.warn("猜歌面板发送失败，降级为文字消息：${e.message}")

            if (content != null) {
                runCatching { reply(content) }
            }

            runCatching { reply(game.getTextMessage()) }
        }
    }

    private fun MessageEvent.saveAndReplyDone(
        game: GuessGame, text: Any? = "猜歌结束。", noGuess: Boolean = false
    ): ServiceCallStatistic? {
        guessDao.save(game)

        val decryptedSetIDs = game.scores.zip(game.getAllDecrypted())
            .filter { it.second < 0 }
            .map { it.first.beatmapset.beatmapsetID }
            .toSet()

        game.decryptAll()

        if (noGuess && text != null) {
            game.event.replyAsync(text)
        } else {
            game.event.replyGuess(game, text)
        }

        if (CURRENT_GAMES.remove(this.subject.contactID, game)) {
            onGameFinished(game)
        }

        // 没猜出，或是根本没猜的就不放进去了
        return if (decryptedSetIDs.isNotEmpty()) {
            serviceCallStatisticsDao.saveService(
                ServiceCallStatistic.builds(game.event, beatmapsetIDs = decryptedSetIDs).apply {
                    this.setOther("GUESS", game.startTime.atZone(ZoneId.systemDefault()).toEpochSecond() * 1000, 0L)
                }
            )
        } else null
    }

    override fun accept(
        event: MessageEvent,
        messageText: String
    ): GuessParam? {
        return null
    }

    override fun reply(
        event: MessageEvent,
        param: GuessParam
    ): MessageChain? {
        return null
    }

    /**
     * 停机开始时立即启动猜歌的重启通知，不等待快照/清理流程。
     */
    @EventListener(ContextClosedEvent::class)
    @Order(Ordered.HIGHEST_PRECEDENCE)
    fun startRebootNotification() {
        if (!rebootNotificationStarted.compareAndSet(false, true)) return

        Thread.ofVirtual().name("guess-reboot-notify").start {
            try {
                runBlocking { stopAllGamesFromReboot() }
                rebootNotification.complete(null)
            } catch (e: Throwable) {
                log.warn("猜歌停机通知发送失败: {}", e.message ?: e::class.java.simpleName)
                rebootNotification.complete(null)
            }
        }
    }

    /**
     * 等待停机通知发送完成。
     *
     * 通知在 [startRebootNotification] 已经开始；这里只负责在容器关闭前等它结束。
     */
    fun awaitRebootNotification(timeoutMillis: Long) {
        startRebootNotification()

        try {
            rebootNotification.get(timeoutMillis, TimeUnit.MILLISECONDS)
        } catch (_: Exception) {
            log.warn("猜歌停机通知等待超时")
        }
    }

    override fun pause(current: RecoverableService): Recoverable? {
        return buildSnapshot(CURRENT_GAMES.entries.toList())
    }

    /**
     * 把仍在运行的一组猜歌压缩成停机快照。
     *
     * [entries] 只会传入属于同一个 Recoverable 记录的猜歌，供部分任务结束时刷新使用。
     */
    private fun buildSnapshot(entries: Collection<Map.Entry<Long, GuessGame>>): Recoverable? {
        if (entries.isEmpty()) return null

        val games = entries.map { (groupID, game) ->
            GuessGameSnapshot(
                groupID = groupID,
                botID = game.event.bot?.getBotID(),
                senderID = game.event.sender.contactID,
                senderName = game.event.sender.name,
                userID = game.user.userID,
                username = game.user.username,
                mode = game.mode.modeValue,
                scoreIDs = game.scores.map { it.scoreID },
                beatmapIDs = game.scores.map { it.beatmapID },
                artist = game.artist,
                unicode = game.unicode,
                revealedLetters = game.revealedLetters.joinToString(""),
                standardisedLetters = game.standardisedLetters.toList(),
                decrypted = game.getAllDecrypted(),
                rewards = List(game.scores.size) { game.rewards.get(it) },
                results = game.getAllResults(),
                startTime = game.startTime.toEpochMillis(),
                lastPlayedTime = game.lastPlayedTime.toEpochMillis(),
                reminded = game.reminded.get(),
            )
        }

        val earliest = games.map { it.startTime }.filter { it > 0L }.minOrNull()

        return Recoverable(
            time = earliest?.toLocalDateTime() ?: LocalDateTime.now(),
            expire = 30.minutes.inWholeSeconds,
            param = JacksonUtil.toJson(GuessState(games)),
        )
    }

    /**
     * 猜歌自然结束（猜完、手动结束、超时）后同步 Recoverable 记录。
     *
     * 同一个快照里还有别的猜歌在运行时，只刷新 param 去掉已经结束的猜歌；
     * 最后一个猜歌也结束时把记录标记为 FINISHED，避免下次启动把它恢复回来。
     */
    private fun onGameFinished(game: GuessGame) {
        val taskID = game.recoverableID ?: return

        synchronized(recoverableLock) {
            if (taskID !in managedRecoverableIDs) return@synchronized

            val remaining = CURRENT_GAMES.entries.filter { it.value.recoverableID == taskID }
            if (remaining.isEmpty()) {
                recoverableManager.finish(taskID)
                managedRecoverableIDs.remove(taskID)
            } else {
                val snapshot = buildSnapshot(remaining) ?: return@synchronized
                recoverableManager.updateSnapshot(taskID, snapshot)
            }
        }
    }

    override fun targetGroups(recoverable: Recoverable): Set<Long> {
        val state = recoverable.param
            ?.let { JacksonUtil.parseObject<GuessState>(it) }
            ?: return emptySet()

        return state.games.map { it.groupID }.toSet()
    }

    override fun resume(recoverable: Recoverable): RecoverableResumeResult {
        val state = recoverable.param
            ?.let { JacksonUtil.parseObject<GuessState>(it) }
            ?: return RecoverableResumeResult.RETRY
        if (state.games.isEmpty()) return RecoverableResumeResult.FINISHED

        // 先构造出全部猜歌，全部成功后再一起放进 CURRENT_GAMES。
        // 这样可以避免部分恢复后重试时重复恢复，也不会对未恢复的任务误写快照。
        val pending = mutableListOf<Pair<Long, GuessGame>>()

        for (snapshot in state.games) {
            val existing = CURRENT_GAMES[snapshot.groupID]
            if (existing != null) {
                log.warn("猜歌恢复：群 {} 已经有进行中的猜歌，跳过", snapshot.groupID)
                continue
            }

            val event = RecoverableService.restoreGroupMessageEvent(
                botContainer = botContainer,
                botID = snapshot.botID,
                groupID = snapshot.groupID,
                senderID = snapshot.senderID.takeIf { it > 0L } ?: snapshot.userID,
                senderName = snapshot.senderName,
            )
            if (event == null) {
                log.debug("猜歌恢复：等待机器人或群聊，groupID={}", snapshot.groupID)
                continue
            }

            val mode = snapshot.mode.toOsuMode()

            val user = try {
                userApiService.getOsuUser(snapshot.userID, mode)
            } catch (e: Exception) {
                log.warn("猜歌恢复：获取用户失败 {}，使用最小用户信息", snapshot.userID, e)
                OsuUser(snapshot.userID).apply {
                    username = snapshot.username
                    defaultMode = mode
                }
            }

            val bestScores = try {
                scoreApiService.getBestScores(snapshot.userID, mode)
            } catch (e: Exception) {
                log.warn("猜歌恢复：获取玩家 BP 失败 {}", snapshot.userID, e)
                continue
            }

            val byScoreID = bestScores.associateBy { it.scoreID }
            val byBeatmapID = bestScores.associateBy { it.beatmapID }

            val scores = snapshot.scoreIDs.mapIndexed { index, scoreID ->
                byScoreID[scoreID] ?: byBeatmapID[snapshot.beatmapIDs.getOrNull(index) ?: -1L]
            }

            if (scores.any { it == null }) {
                log.warn(
                    "猜歌恢复：部分 BP 已不存在，groupID={}, userID={}",
                    snapshot.groupID, snapshot.userID,
                )
                continue
            }

            val selected = scores.filterNotNull()

            if (selected.size != snapshot.decrypted.size ||
                selected.size != snapshot.rewards.size ||
                selected.size != snapshot.results.size
            ) {
                log.warn("猜歌恢复：快照数据长度不匹配，groupID={}", snapshot.groupID)
                continue
            }

            runCatching { beatmapApiService.applyBeatmapExtend(selected) }
                .onFailure { log.warn("猜歌恢复：补全谱面失败", it) }

            runCatching { calculateApiService.applyStarToScores(selected) }
                .onFailure { log.warn("猜歌恢复：计算星数失败", it) }
            runCatching { beatmapApiService.applyAlias(selected) }
                .onFailure { log.warn("猜歌恢复：应用别名失败", it) }

            val startTime = snapshot.startTime.takeIf { it > 0L }?.toLocalDateTime()
                ?: LocalDateTime.now()

            val game = GuessGame(
                user = user,
                scores = selected,
                event = event,
                artist = snapshot.artist,
                unicode = snapshot.unicode,
                mode = mode,
                startTime = startTime,
            )

            snapshot.revealedLetters.forEach { game.revealedLetters.add(it) }
            game.standardisedLetters.addAll(snapshot.standardisedLetters)

            snapshot.decrypted.forEachIndexed { index, value -> game.decrypted.set(index, value) }
            snapshot.rewards.forEachIndexed { index, value -> game.rewards.set(index, value) }
            snapshot.results.forEachIndexed { index, value -> game.results.set(index, value) }

            game.lastPlayedTime = snapshot.lastPlayedTime.takeIf { it > 0L }?.toLocalDateTime()
                ?: startTime
            game.reminded.set(snapshot.reminded)

            pending.add(snapshot.groupID to game)
        }

        if (pending.size != state.games.size) return RecoverableResumeResult.RETRY

        val inserted = mutableListOf<Pair<Long, GuessGame>>()
        for ((groupID, game) in pending) {
            if (CURRENT_GAMES.putIfAbsent(groupID, game) != null) {
                inserted.forEach { (gid, g) -> CURRENT_GAMES.remove(gid, g) }
                log.warn("猜歌恢复：群 {} 已经有进行中的猜歌，回滚本次恢复", groupID)
                return RecoverableResumeResult.RETRY
            }
            inserted.add(groupID to game)
        }

        inserted.forEach { (_, game) -> game.recoverableID = recoverable.id }
        log.info("猜歌恢复：成功恢复 {}/{} 个任务", inserted.size, state.games.size)

        val taskID = recoverable.id ?: return RecoverableResumeResult.RESUMED
        synchronized(recoverableLock) {
            val remaining = buildSnapshot(
                CURRENT_GAMES.entries.filter { it.value.recoverableID == taskID }
            )
            if (remaining == null) {
                return RecoverableResumeResult.FINISHED
            }
            if (remaining.param != recoverable.param) {
                recoverableManager.updateSnapshot(taskID, remaining)
            }
            managedRecoverableIDs.add(taskID)
        }

        return RecoverableResumeResult.RESUMED
    }

    private fun LocalDateTime.toEpochMillis(): Long {
        return atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
    }

    private fun Long.toLocalDateTime(): LocalDateTime {
        return LocalDateTime.ofInstant(Instant.ofEpochMilli(this), ZoneId.systemDefault())
    }
}
