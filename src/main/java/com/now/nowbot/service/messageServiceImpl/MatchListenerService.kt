package com.now.nowbot.service.messageServiceImpl

import com.mikuac.shiro.core.BotContainer
import com.now.nowbot.entity.Recoverable
import com.now.nowbot.entity.ServiceCallStatistic
import com.now.nowbot.model.match.Match
import com.now.nowbot.model.match.MatchAdapter
import com.now.nowbot.model.match.MatchListener
import com.now.nowbot.model.match.MatchRating
import com.now.nowbot.model.osu.Beatmap
import com.now.nowbot.model.osu.LazerMod.Companion.toLazerMods
import com.now.nowbot.qq.event.GroupMessageEvent
import com.now.nowbot.qq.event.MessageEvent
import com.now.nowbot.restrict.RestrictUtils.isSuperAdmin
import com.now.nowbot.service.ImageService
import com.now.nowbot.service.MessageService
import com.now.nowbot.service.RecoverableManager
import com.now.nowbot.service.RecoverableResumeResult
import com.now.nowbot.service.RecoverableService
import com.now.nowbot.service.messageServiceImpl.MatchMapService.PanelE7Param
import com.now.nowbot.service.osuApiService.OsuBeatmapApiService
import com.now.nowbot.service.osuApiService.OsuCalculateApiService
import com.now.nowbot.service.osuApiService.OsuMatchApiService
import com.now.nowbot.service.osuApiService.OsuUserApiService
import com.now.nowbot.throwable.TipsRuntimeException
import com.now.nowbot.throwable.botRuntimeException.*
import com.now.nowbot.util.AsyncMessageUtil
import com.now.nowbot.util.BeatmapUtil
import com.now.nowbot.util.Instruction
import com.now.nowbot.util.JacksonUtil
import com.now.nowbot.util.command.FLAG_MATCH_ID
import com.now.nowbot.util.command.FLAG_OPERATE
import com.now.nowbot.util.command.FLAG_SKIP
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.web.client.HttpClientErrorException
import java.time.LocalDateTime
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.max
import kotlin.math.min
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

@Service("MATCH_LISTENER")
class MatchListenerService(
    private val matchApiService: OsuMatchApiService,
    private val beatmapApiService: OsuBeatmapApiService,
    private val calculateApiService: OsuCalculateApiService,
    private val userApiService: OsuUserApiService,
    private val imageService: ImageService,
    private val botContainer: BotContainer,
    private val recoverableManager: RecoverableManager,
) : MessageService<MatchListenerService.ListenerParam>, RecoverableService
{

    // 状态管理移至实例或单例管理器中 (此处暂留 Service 内但改用并发容器)
    companion object {
        private val log = LoggerFactory.getLogger(MatchListenerService::class.java)
        const val BREAK_ROUND = 20
        private const val USER_MAX = 3
        private const val GROUP_MAX = 3

        private val LISTEN_EXPIRE_SECONDS = 30.minutes.inWholeSeconds

        private val listeners = ConcurrentHashMap<Long, MatchListener>()
        private val listenerData = ConcurrentHashMap.newKeySet<ListenerData>()
        // 上限检查与占位必须原子执行，否则并发开监听可能同时通过检查。
        private val registerLock = Any()

        /**
         * 已经发送过"恢复时比赛已结束"提示的群。
         *
         * 恢复失败重试时 resume 会再次执行，不能因为重试就在同一个群里重复发消息。
         * key 为 `任务ID:群号`，同一个任务在同一个群最多提示一次。
         */
        private val endedNoticeKeys = ConcurrentHashMap.newKeySet<String>()

        /** 停机时由 RecoverableManager 负责保存快照，监听器清理不能再把刚保存的快照完成掉。 */
        @Volatile
        private var shutdownInProgress = false

        /** 已经完整恢复过的监听任务；恢复过程中的任务结束由 resume 末尾统一校准快照。 */
        private val managedRecoverableIDs = ConcurrentHashMap.newKeySet<Long>()

        suspend fun stopAllListenerFromReboot() {
            shutdownInProgress = true

            val items = listeners.values

            log.info("开始停止 ${items.size} 个监听器...")

            coroutineScope {
                items.forEachIndexed { index, listener ->
                    launch {
                        try {
                            if (items.size < 20) {
                                val delayTime = (index / 5) * 500L
                                if (delayTime > 0) {
                                    delay(delayTime.milliseconds)
                                }
                            }

                            listener.stop(MatchListener.StopType.SERVER_REBOOT)
                        } catch (e: Exception) {
                            log.error("停止监听 ${listener.match.statistics.matchID} 时出错", e)
                        }
                    }
                }
            }

            listeners.clear()
            listenerData.clear()

            log.info("所有监听器已清理完毕")
        }
    }

    private val recoverableLock = Any()

    override fun isHandle(event: MessageEvent, messageText: String): Boolean {
        return Instruction.MATCH_LISTENER.matcher(messageText).find()
    }

    override fun beforeHandle(
        event: MessageEvent,
        messageText: String,
        data: MessageService.DataValue<ListenerParam>,
    ): Boolean {
        val matcher = Instruction.MATCH_LISTENER.matcher(messageText)
        if (!matcher.find()) return false

        val operate = parseOperation(matcher.group(FLAG_OPERATE))
        val idStr = matcher.group(FLAG_MATCH_ID) ?: ""
        val id = idStr.toLongOrNull() ?: 0L
        val skip = matcher.group(FLAG_SKIP)?.toIntOrNull() ?: 0
        val isSuper = event.isSuperAdmin()

        return when {
            operate == Operation.STOP && id == 0L -> {
                handleGlobalStop(event, isSuper)
                false
            }

            id != 0L -> {
                data.value = ListenerParam(id, operate, skip)
                true
            }

            idStr.isNotBlank() -> throw IllegalArgumentException.WrongException.MatchID()

            else -> throw MatchException.NormalOperate.Instructions()
        }
    }

    private fun handleGlobalStop(event: MessageEvent, isSuper: Boolean) {
        if (isSuper) {
            val stopped = stopAllListenerFromSuper()
            event.replyAsync(MatchException.NormalOperate.StopAll(stopped))
        } else {
            val stopped = stopByGroup(event.subject.contactID)
            event.replyAsync(MatchException.NormalOperate.StopGroup(stopped))
        }
    }

    override fun handleMessage(event: MessageEvent, param: ListenerParam): ServiceCallStatistic? {
        if (event !is GroupMessageEvent) throw UnsupportedOperationException.NotGroup()

        when (param.operate) {
            Operation.INFO -> {
                val groupMatchIDs =
                    listenerData.filter { it.groupID == event.group.contactID }.map { it.listener.matchID }

                val msg = if (groupMatchIDs.isEmpty()) {
                    MatchException.NoListener()
                } else {
                    MatchException.ListListener(groupMatchIDs)
                }

                event.replyAsync(msg)
                return null
            }

            Operation.START -> {
                val match = fetchMatch(param.id)

                if (match.isMatchEnd) {
                    throw MatchException.MatchAlreadyEnd(match.statistics.matchID)
                }

                register(event, param, match)
                event.replyAsync(MatchException.NormalOperate.Start(match))
            }

            Operation.STOP -> {
                cancelListener(event.group.contactID, param.id, event.isSuperAdmin())
            }

            else -> {}
        }

        return ServiceCallStatistic.building(event) { setParam(mapOf("mids" to listOf(param.id))) }
    }

    // --- 逻辑提取 ---

    private fun fetchMatch(id: Long) = runCatching {
        matchApiService.getMatch(id)
    }.getOrElse {
        throw NoSuchElementException.Match()
    }

    private fun register(event: GroupMessageEvent, param: ListenerParam, match: Match) {
        val groupID = event.group.contactID
        val userID = event.sender.contactID

        val implement = MatchAdapterImpl(
            beatmapApiService, calculateApiService, imageService, event, param.id, param.skip
        )
        val data = ListenerData(groupID, userID, implement)

        // 检查与占位放在同一把锁里：并发开监听时不会同时通过上限检查。
        synchronized(registerLock) {
            if (listenerData.count { it.groupID == groupID } >= GROUP_MAX)
                throw MatchException.MaxListenerInGroup()
            if (listenerData.count { it.userID == userID } >= USER_MAX)
                throw MatchException.MaxListenerByUser()

            if (listenerData.any { it.groupID == groupID && it.listener.matchID == param.id }) {
                throw MatchException.MatchAlreadyListen(param.id)
            }

            listenerData.add(data)
        }

        try {
            // 复用 handleMessage 已经拉取到的 match，避免二次请求失败后留下没有监听器的脏索引。
            attachListener(match, implement)
        } catch (e: Throwable) {
            listenerData.remove(data)
            throw e
        }
    }

    /**
     * 把适配器挂到 matchID 对应的监听器上。
     *
     * 调用前必须先把 [ListenerData] 写入 [listenerData] 再调用本方法：监听器的第一次
     * 轮询可能立刻发现比赛已结束并触发 onStopped，如果索引晚于 start 写入，就会残留
     * 一条永远不会被清理的占位，进而占满群内/用户监听上限。
     */
    private fun attachListener(match: Match, adapter: MatchAdapterImpl) {
        var created: MatchListener? = null

        val listener = listeners.compute(match.id) { _, existing ->
            existing ?: MatchListener(match, matchApiService, adapter).apply {
                beforeGame = this@MatchListenerService::initBeatmapAndUser
                onStopped = this@MatchListenerService::cleanupStoppedListener
                created = this
            }
        } ?: return

        listener.addListener(adapter)

        val newListener = created ?: return
        try {
            newListener.start()
        } catch (e: Throwable) {
            // 启动失败时移除这个无法轮询的监听器，避免留下占位。
            cleanupStoppedListener(newListener)
            throw e
        }
    }

    /**
     * 监听器停止（自然结束、超时、手动停止或停机）后，清理按 matchID 组织的索引。
     *
     * 只清理属于该实例的适配器，避免误删同一场比赛上后来新建的监听器。
     */
    private fun cleanupStoppedListener(listener: MatchListener) {
        val matchID = listener.match.id
        listeners.remove(matchID, listener)
        removeListenerData {
            it.listener.matchID == matchID && listener.containsAdapter(it.listener)
        }
    }

    /**
     * 从内存索引里移除监听者，并同步对应 Recoverable 快照。
     *
     * 停机清理时由 [shutdownInProgress] 拦住，避免把 pause 刚保存的快照标记完成。
     */
    private fun removeListenerData(predicate: (ListenerData) -> Boolean): List<ListenerData> {
        val removed = listenerData.filter(predicate)
        if (removed.isNotEmpty()) {
            listenerData.removeAll(removed.toSet())
        }

        if (!shutdownInProgress) {
            removed.mapNotNull { it.recoverableID }.distinct().forEach(::syncRecoverableAfterTaskEnd)
        }
        return removed
    }

    /**
     * 监听者结束后同步它所属的 Recoverable 记录。
     *
     * 同一个快照里还有别的监听者在运行时，只保留它们并刷新 param；
     * 最后一个监听者也结束时把记录标记为 FINISHED，避免下次启动重新恢复。
     */
    private fun syncRecoverableAfterTaskEnd(taskID: Long) {
        synchronized(recoverableLock) {
            if (taskID !in managedRecoverableIDs) return@synchronized

            val remaining = listenerData.filter { it.recoverableID == taskID }
            val snapshot = buildSnapshot(remaining)

            if (snapshot == null) {
                recoverableManager.finish(taskID)
                managedRecoverableIDs.remove(taskID)
            } else {
                recoverableManager.updateSnapshot(taskID, snapshot)
            }
            endedNoticeKeys.removeIf { it.startsWith("$taskID:") }
        }
    }

    private fun initBeatmapAndUser(event: Match.MatchEvent, listener: MatchListener) {
        val game = event.round ?: return

        // 完善谱面信息
        game.beatmap = game.beatmap?.let {
            beatmapApiService.getBeatmap(it.beatmapID)
        } ?: Beatmap().apply { this.beatmapID = game.beatmapID }

        game.beatmap?.let {
            calculateApiService.applyStarToBeatmap(it, game.mode, game.mods.toLazerMods())
        }

        // 批量获取用户信息
        val missingUserIds = game.scores.map { it.userID }.filterNot { listener.userMap.containsKey(it) }
        if (missingUserIds.isNotEmpty()) {
            userApiService.getMicroUsers(missingUserIds).forEach { listener.userMap[it.userID] = it }
        }
    }

    // --- 内部类: 核心处理器 ---

    inner class MatchAdapterImpl(
        private val beatmapApiService: OsuBeatmapApiService,
        private val calculateApiService: OsuCalculateApiService,
        private val imageService: ImageService,
        private val messageEvent: MessageEvent,
        val matchID: Long,
        private val skipCount: Int,
    ) : MatchAdapter {
        private var roundCounter = 0
        override lateinit var match: Match

        /** 生成停机快照：只保存恢复所需的最小状态，不保存比赛和对局数据 */
        fun toSnapshot(groupID: Long, userID: Long) = ListenerSnapshot(
            groupID = groupID,
            userID = userID,
            matchID = matchID,
            skip = skipCount,
            botID = messageEvent.bot?.getBotID(),
            senderName = messageEvent.sender.name,
        )

        private fun createRating(isSkipping: Boolean): MatchRating {
            val actualSkip = min(skipCount, max(match.events.count { it.round != null } - 1, 0))
            return MatchRating(
                match, MatchRating.RatingParam(skip = actualSkip),
                beatmapApiService, calculateApiService, isSkipping
            ).apply { calculate() }
        }

        override fun onStart() {}

        override fun onGameStart(event: MatchAdapter.GameStartEvent) {
            if (!event.isTeamVS && !checkContinue()) {
                cancelListener(messageEvent.subject.contactID, matchID, false)
                return
            }

            val isSkipping = skipCount >= match.events.count { it.round != null }
            val mr = createRating(isSkipping)

            // 谱面增强处理
            var bm = event.beatmap

            if (bm.cs == null) {
                bm = beatmapApiService.getBeatmap(bm.beatmapID)
            }

            BeatmapUtil.applyBeatmapChanges(bm, event.mods)

            // 谱面卡直接传 beatmap，这里给它所属的谱面集挂上别名
            beatmapApiService.applyAlias(bm)

            val param = PanelE7Param(
                mr, event.mode, event.mods, event.users, bm,
                beatmapApiService.getBeatmapObjectGrouping26(bm), BeatmapUtil.getDetailMap(bm)
            )

            val fallback = MatchException.NormalOperate.Start(match).message

            renderAndReply(param, "E7", fallback)
        }

        override fun onGameEnd(event: MatchAdapter.GameEndEvent) {
            val isSkipping = skipCount >= match.events.count { it.round != null }
            val mr = createRating(isSkipping)

            val round = mr.rounds.find { it.roundID == event.game.roundID }
                ?: mr.rounds.lastOrNull()
                ?: throw NoSuchElementException.MatchRound()

            BeatmapUtil.applyBeatmapChanges(round.beatmap, round.mods.toLazerMods())

            // 排序逻辑
            round.scores = if (round.scores.size > 2) {
                round.scores.sortedByDescending { it.score }

            } else {
                round.scores.sortedBy { it.playerStat?.slot }
            }

            val body = mapOf("match" to mr, "round" to round, "index" to mr.rounds.indexOf(round), "panel" to "RR")
            renderAndReply(body, "F4")
        }

        private fun renderAndReply(param: Any, panelType: String, fallback: String? = null) {
            try {
                val image = imageService.getPanel(param, panelType)
                messageEvent.replyAsync(image)
            } catch (e: Exception) {
                if (e is NetworkException && fallback != null) {
                    log.info("比赛监听：$panelType 图片渲染失败，回退到文字信息（{}）", e.code)
                } else {
                    log.error("比赛监听：$panelType 图片渲染失败。", e)
                }

                fallback?.let { messageEvent.replyAsync(it) }
                    ?: throw IllegalStateException.Render("比赛监听")
            }
        }

        private fun checkContinue(): Boolean {
            if (roundCounter <= BREAK_ROUND) {
                roundCounter++
                return true
            }

            return AsyncMessageUtil.doubleCheckSync(
                event = messageEvent,
                onCheck = {
                    messageEvent.reply(MatchException.NormalOperate.Continue(matchID, roundCounter))
                },

                onSuccess = {
                    true
                },

                timeout = 60.seconds,
                anyoneCanResponse = true,
                defaultValue = false,
            )
        }

        override fun onMatchEnd(type: MatchListener.StopType) {
            // 1. 消息过滤逻辑：只有特定类型才发消息
            val shouldNotify = when (type) {
                MatchListener.StopType.SERVER_REBOOT,
                MatchListener.StopType.USER_STOP -> false

                else -> true
            }

            if (shouldNotify) {
                messageEvent.replyAsync(MatchException.NormalOperate.Stop(matchID, type))
            }

        }

        override fun onGameAbort(beatmapID: Long) {
            messageEvent.replyAsync(MatchException.MatchAborted(matchID, beatmapID))
        }

        override fun onError(e: Throwable) {
            log.warn("比赛监听：发生错误: $matchID", e)
            when (e) {
                is HttpClientErrorException -> return
                is TipsRuntimeException -> messageEvent.replyAsync(e.message ?: "未知错误")
                else -> messageEvent.replyAsync("监听期间出现错误, id: $matchID")
            }
        }
    }

    // --- 工具方法 ---

    private fun parseOperation(str: String?): Operation = when (str?.trim()?.lowercase()) {
        "stop", "p", "end", "e", "off", "f" -> Operation.STOP
        "start", "s", "on", "o", null, "" -> Operation.START
        "list", "l", "info", "i" -> Operation.INFO
        else -> throw MatchException.NormalOperate.Instructions()
    }

    private fun stopByGroup(groupID: Long): List<Long> {
        val targets = listenerData.filter { it.groupID == groupID }

        val removedMatchIDs = targets.mapNotNull { data ->
            val mid = data.listener.matchID
            var removed: Long? = null

            listeners[mid]?.let { matchListener ->
                if (matchListener.removeListener(data.listener)) {
                    listeners.remove(mid)
                    removed = mid
                }
            }

            removed
        }.distinct()

        // 3. 清理全局群组索引
        removeListenerData { it.groupID == groupID }

        return removedMatchIDs
    }

    private fun stopAllListenerFromSuper(): List<Long> {
        val ids = listeners.keys().toList()

        val removedData = listenerData.toList()
        listenerData.clear()
        listeners.forEach { (_, u) -> u.stop(MatchListener.StopType.SUPER_STOP) }
        listeners.clear()
        if (!shutdownInProgress) {
            removedData.mapNotNull { it.recoverableID }.distinct().forEach(::syncRecoverableAfterTaskEnd)
        }

        return ids
    }

    fun cancelListener(groupID: Long, matchID: Long, isSuper: Boolean) {
        val stopType = if (isSuper) {
            MatchListener.StopType.SUPER_STOP
        } else {
            MatchListener.StopType.USER_STOP
        }

        listenerData.filter { it.listener.matchID == matchID && (isSuper || it.groupID == groupID) }
            .forEach { data ->
                data.listener.onMatchEnd(stopType)
                if (listeners[matchID]?.removeListener(data.listener) == true) {
                    listeners.remove(matchID)
                }
            }

        removeListenerData { it.groupID == groupID && it.listener.matchID == matchID }
    }

    // --- 可恢复服务 ---

    /**
     * 停机快照：把每个仍在运行的监听者压缩成"群 + 用户 + 比赛 + 跳过数"。
     *
     * 比赛本身、对局、谱面和用户信息都不落库，恢复时重新从 osu! API 拉取，
     * 这样快照很小，也不会把过期的 API 数据带回来。
     */
    override fun pause(current: RecoverableService): Recoverable? {
        return buildSnapshot(listenerData)
    }

    /**
     * 把仍在运行的监听者压缩成停机快照。
     *
     * [source] 只传入属于同一个 Recoverable 记录的监听者，部分任务结束时更新快照使用。
     */
    private fun buildSnapshot(source: Collection<ListenerData>): Recoverable? {
        val snapshots = source.mapNotNull { data ->
            val listener = listeners[data.listener.matchID]
            if (listener == null || !listener.isRunning()) return@mapNotNull null
            data.listener.toSnapshot(data.groupID, data.userID)
        }

        if (snapshots.isEmpty()) return null

        // 以最早开始的比赛作为快照时间，超过监听器自身的 6 小时上限后自然过期。
        val earliest = snapshots.mapNotNull { listeners[it.matchID]?.match?.startTime }.minOrNull()

        return Recoverable(
            time = earliest?.toLocalDateTime() ?: LocalDateTime.now(),
            expire = LISTEN_EXPIRE_SECONDS,
            param = JacksonUtil.toJson(MatchListenerState(snapshots)),
        )
    }

    override fun targetGroups(recoverable: Recoverable): Set<Long> {
        return recoverable.state()?.listeners?.map { it.groupID }?.toSet() ?: emptySet()
    }

    override fun resume(recoverable: Recoverable): RecoverableResumeResult {
        val state = recoverable.state() ?: return RecoverableResumeResult.RETRY
        if (state.listeners.isEmpty()) return RecoverableResumeResult.FINISHED

        var handled = 0

        // 恢复时已经结束的比赛：按群聚合，稍后每个群只提示一条。
        val endedByGroup = mutableMapOf<Long, MutableList<Long>>()
        val endedSenders = mutableMapOf<Long, ListenerSnapshot>()

        state.listeners.groupBy { it.matchID }.forEach matchLoop@ { (matchID, snapshots) ->
            val match = try {
                matchApiService.getMatch(matchID)
            } catch (e: Exception) {
                log.warn("比赛监听恢复：获取比赛 {} 失败，稍后重试", matchID, e)
                return@matchLoop
            }

            // 比赛已经结束，没必要重新监听；把它当作已处理，避免反复重试。
            if (match.isMatchEnd) {
                snapshots.forEach { snapshot ->
                    endedByGroup.getOrPut(snapshot.groupID) { mutableListOf() }.add(matchID)
                    endedSenders.putIfAbsent(snapshot.groupID, snapshot)
                }
                handled += snapshots.size
                log.info("比赛监听恢复：比赛 {} 已结束，跳过 {} 个监听者", matchID, snapshots.size)
                return@matchLoop
            }

            var restored = 0

            snapshots.forEach snapshotLoop@ { snapshot ->
                // 上一次恢复已经处理过（resume 失败重试时避免重复添加）。
                val exists = listenerData.any {
                    it.groupID == snapshot.groupID &&
                        it.userID == snapshot.userID &&
                        it.listener.matchID == matchID
                }
                if (exists) {
                    handled++
                    return@snapshotLoop
                }

                val event = try {
                    RecoverableService.restoreGroupMessageEvent(
                        botContainer = botContainer,
                        botID = snapshot.botID,
                        groupID = snapshot.groupID,
                        senderID = snapshot.userID,
                        senderName = snapshot.senderName,
                    )
                } catch (e: Exception) {
                    log.warn("比赛监听恢复：构造群 {} 的消息事件失败", snapshot.groupID, e)
                    null
                }

                // 机器人还没进群时先跳过，保留任务等待下一次机器人上线。
                if (event == null) {
                    log.debug("比赛监听恢复：等待机器人进入群 {}，matchID={}", snapshot.groupID, matchID)
                    return@snapshotLoop
                }

                val adapter = MatchAdapterImpl(
                    beatmapApiService, calculateApiService, imageService, event, matchID, snapshot.skip
                )
                val data = ListenerData(
                    snapshot.groupID,
                    snapshot.userID,
                    adapter,
                    recoverable.id,
                )

                listenerData.add(data)
                try {
                    attachListener(match, adapter)
                } catch (e: Throwable) {
                    listenerData.remove(data)
                    throw e
                }
                restored++
                handled++
            }

            log.info("比赛监听恢复：比赛 {} 已恢复 {}/{} 个监听者", matchID, restored, snapshots.size)
        }

        if (handled > 0) {
            log.info("比赛监听恢复：成功恢复 {}/{} 个监听者", handled, state.listeners.size)
        }

        notifyEndedListeners(recoverable, endedByGroup, endedSenders)

        if (handled != state.listeners.size) return RecoverableResumeResult.RETRY

        val taskID = recoverable.id ?: return RecoverableResumeResult.RESUMED
        synchronized(recoverableLock) {
            val remaining = buildSnapshot(listenerData.filter { it.recoverableID == taskID })
            if (remaining == null) {
                endedNoticeKeys.removeIf { it.startsWith("$taskID:") }
                return RecoverableResumeResult.FINISHED
            }

            if (remaining.param != recoverable.param) {
                recoverableManager.updateSnapshot(taskID, remaining)
            }
            managedRecoverableIDs.add(taskID)
            endedNoticeKeys.removeIf { it.startsWith("$taskID:") }
        }

        return RecoverableResumeResult.RESUMED
    }

    /**
     * 通知目标群：恢复的监听对应的比赛已经结束。
     *
     * 同一个群里即使有多个已结束的监听，也只发送一条合并消息；
     * 恢复失败重试时通过 [endedNoticeKeys] 避免重复发送。
     */
    private fun notifyEndedListeners(
        recoverable: Recoverable,
        endedByGroup: Map<Long, List<Long>>,
        senders: Map<Long, ListenerSnapshot>,
    ) {
        if (endedByGroup.isEmpty()) return

        // 任务 ID 在重试时保持不变；没有落库 ID 时退化为对象身份，同样能去重。
        val taskKey = recoverable.id?.toString() ?: "local-${System.identityHashCode(recoverable)}"

        endedByGroup.forEach { (groupID, matchIDs) ->
            val key = "$taskKey:$groupID"
            if (!endedNoticeKeys.add(key)) return@forEach

            val snapshot = senders[groupID]
            if (snapshot == null) {
                endedNoticeKeys.remove(key)
                return@forEach
            }

            val event = try {
                RecoverableService.restoreGroupMessageEvent(
                    botContainer = botContainer,
                    botID = snapshot.botID,
                    groupID = groupID,
                    senderID = snapshot.userID,
                    senderName = snapshot.senderName,
                )
            } catch (e: Exception) {
                log.warn("比赛监听恢复：通知群 {} 比赛已结束失败", groupID, e)
                endedNoticeKeys.remove(key)
                return@forEach
            }

            if (event == null) {
                log.debug("比赛监听恢复：机器人不在群 {}，暂时无法通知比赛已结束", groupID)
                endedNoticeKeys.remove(key)
                return@forEach
            }

            val distinctIDs = matchIDs.distinct()
            event.replyAsync(MatchException.NormalOperate.RecoverEnded(distinctIDs))
            log.info("比赛监听恢复：已在群 {} 提示 {} 个比赛已结束", groupID, distinctIDs.size)
        }
    }

    private fun Recoverable.state(): MatchListenerState? {
        return param?.let { JacksonUtil.parseObject<MatchListenerState>(it) }
    }

    /** 停机快照的根节点 */
    data class MatchListenerState(
        val listeners: List<ListenerSnapshot> = emptyList(),
    )

    /**
     * 单个监听者的停机快照。
     *
     * 不保存 [MatchListener] 和 [MatchAdapterImpl] 本身，恢复时按 [matchID]
     * 重新拉取比赛并重建监听器。
     */
    data class ListenerSnapshot(
        val groupID: Long = 0L,
        val userID: Long = 0L,
        val matchID: Long = 0L,
        val skip: Int = 0,
        val botID: Long? = null,
        val senderName: String? = null,
    )

    enum class Operation { INFO, START, STOP, END }
    data class ListenerParam(val id: Long, val operate: Operation = Operation.END, val skip: Int = 0)
    data class ListenerData(
        val groupID: Long,
        val userID: Long,
        val listener: MatchAdapterImpl,
        /** 从数据库快照恢复出来时所属的 Recoverable 记录；运行期间新建的监听者为空。 */
        val recoverableID: Long? = null,
    )
}
