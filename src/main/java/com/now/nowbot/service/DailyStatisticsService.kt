package com.now.nowbot.service

import com.now.nowbot.config.IocAllReadyRunner
import com.now.nowbot.dao.BindDao
import com.now.nowbot.dao.OsuUserInfoDao
import com.now.nowbot.dao.ScoreDao
import com.now.nowbot.model.BindUser
import com.now.nowbot.model.enums.OsuMode
import com.now.nowbot.model.enums.OsuMode.Companion.toOsuMode
import com.now.nowbot.model.osu.MicroUser
import com.now.nowbot.service.osuApiService.OsuScoreApiService
import com.now.nowbot.service.osuApiService.OsuUserApiService
import com.now.nowbot.util.DataUtil
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

@Service
class DailyStatisticsService(
    private val userApiService: OsuUserApiService,
    private val scoreApiService: OsuScoreApiService,
    private val userInfoDao: OsuUserInfoDao,
    private val bindDao: BindDao,
    private val scoreDao: ScoreDao,
) {
    private val isRunning = AtomicBoolean(false)

    private val lastRequestTime = AtomicLong(0L)  // 原子变量，记录最后请求时间

    private val updateCoolingTime: Duration = 8.seconds
    private val getRecentCoolingTime: Duration = 3.seconds

    // 简单的速率限制方法
    private fun waitForRateLimit(intervalMillis: Long = 1000) {
        while (true) {
            val now = System.currentTimeMillis()
            val last = lastRequestTime.get()
            val elapsed = now - last

            if (elapsed >= intervalMillis) {
                if (lastRequestTime.compareAndSet(last, now)) {
                    return
                }
            } else {
                Thread.sleep(intervalMillis - elapsed)
            }
        }
    }

    fun collectInfoAndScores(callback: () -> Unit = {}): Boolean {
        if (!isRunning.compareAndSet(false, true)) {
            log.info("任务已在运行中, 跳过本次触发")
            return false
        }

        Thread.ofVirtual().name("DailyStat-Main").start {
            try {
                collectingBindUser()
                callback()
            } catch (e: Exception) {
                log.error("任务失败", e)
            } finally {
                isRunning.set(false)
            }
        }
        return true
    }

    fun collectPercentiles() {
        Thread.ofVirtual().name("DailyStat-Percentiles").start {
            val startTime = System.currentTimeMillis()
            try {
                val updated = userInfoDao.percentilesDailyUpsert()
                val endTime = System.currentTimeMillis()
                log.info("更新玩家百分比完成, 更新 $updated 条, 耗时: ${DataUtil.time2HMS(endTime - startTime)}")
            } catch (e: Exception) {
                // 虚拟线程里的异常不会冒泡到调度器，必须在这里记录。
                log.error("更新玩家百分比失败", e)
            }
        }
    }

    fun initializingBindUser() {
        log.info("开始串行统计全部绑定用户（只更新游玩次数）")

        val startTime = System.currentTimeMillis()

        val offset = AtomicInteger(0)
        val batch = AtomicInteger(1)
        val count = AtomicInteger(0)
        val bindCount = bindDao.getBindUserCount()

        while (IocAllReadyRunner.APP_ALIVE && !Thread.currentThread().isInterrupted) {
            // 获取一批用户
            val users = bindDao.getBindUsersLimit50(offset.get())
            if (users.isEmpty()) {
                break
            }

            try {
                val r = userApiService.getMicroUsers(users = users.map { it.userID }, isVariant = true, isBackground = true).size

                val currentCount = count.addAndGet(r)
                val currentOffset = offset.addAndGet(users.size)
                val progress = "%.2f".format((currentOffset * 100.0 / bindCount).coerceIn(0.0, 100.0))

                val now = System.currentTimeMillis()
                val elapsed = now - startTime

                val expect = if (currentCount > 0) {
                    val remaining = bindCount - currentOffset
                    val estimatedRemainingMillis = (elapsed.toDouble() / currentOffset * remaining).toLong()

                    java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss")
                        .format(java.util.Date(now + estimatedRemainingMillis))
                } else {
                    "计算中..."
                }

                if (currentOffset > bindCount * 1.2) {
                    log.error("偏移量 ($currentOffset) 远超总数 ($bindCount)，疑似死循环，强制退出")
                    break
                }

                log.info("""
                    第 ${batch.get()} 批用户已更新完成：
                    进度：$progress %
                    预期完成时间：${expect}
                    """.trimIndent())
            } catch (e: Exception) {
                log.error("第 ${batch.get()} 批次发生异常：", e)
            } finally {
                batch.incrementAndGet()
            }

            waitForRateLimit(8000)
        }

        val endTime = System.currentTimeMillis()

        log.info("统计已完成，耗时： ${DataUtil.time2HMS(endTime - startTime)}")
    }

    fun collectingBindUser() {
        log.info("开始串行统计全部绑定用户")

        val startTime = System.currentTimeMillis()

        val offset = AtomicInteger(0)
        val batch = AtomicInteger(1)
        val count = AtomicInteger(0)
        val score = AtomicInteger(0)

        val bindCount = bindDao.getBindUserCount()

        while (IocAllReadyRunner.APP_ALIVE && !Thread.currentThread().isInterrupted) {
            // 获取一批用户
            val users = bindDao.getBindUsersLimit50(offset.get())
            if (users.isEmpty()) {
                break
            }

            try {
                val (u, r, s) = collectingUsers(users)
                val currentCount = count.addAndGet(r)
                val currentOffset = offset.addAndGet(users.size)
                val currentScore = score.addAndGet(s)
                val progress = "%.2f".format((currentOffset * 100.0 / bindCount).coerceIn(0.0, 100.0))

                val now = System.currentTimeMillis()
                val elapsed = now - startTime

                val expect = if (currentCount > 0) {
                    val remaining = bindCount - currentOffset
                    val estimatedRemainingMillis = (elapsed.toDouble() / currentOffset * remaining).toLong()

                    java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss")
                        .format(java.util.Date(now + estimatedRemainingMillis))
                } else {
                    "计算中..."
                }

                if (currentOffset > bindCount * 1.2) {
                    log.error("偏移量 ($currentOffset) 远超总数 ($bindCount)，疑似死循环，强制退出")
                    break
                }

                log.info("""
                    第 ${batch.get()} 批用户已更新完成：
                    含有变化：$u 人，需要更新：$r 人，总计 $currentCount 人。
                    其中包含：$s 条成绩，总计 $currentScore 条。
                    进度：$progress %
                    预期完成时间：${expect}
                    """.trimIndent())
            } catch (e: Exception) {
                log.error("第 ${batch.get()} 批次发生异常：", e)
            } finally {
                batch.incrementAndGet()
                waitForRateLimit(updateCoolingTime.inWholeMilliseconds)
            }
        }

        val endTime = System.currentTimeMillis()

        log.info("统计已完成，耗时：${DataUtil.time2HMS(endTime - startTime)}")
    }

    private fun collectingUsers(users: List<BindUser>): Triple<Int, Int, Int> {
        val userIDs = users.map { it.userID }

        val micros = userApiService.getMicroUsers(users = userIDs, isVariant = true, isBackground = true, isAsyncSave = false)

        val today = LocalDate.now(ZoneOffset.UTC)
        val from = today.minusDays(1)

        val recordedUserMap: Map<Long, Map<Byte, Pair<Long, Long>>> = userInfoDao.getTargetOrLatestBatch(userIDs, from)
            .groupBy { it.userID }
            .mapValues { (_, projections) -> projections.associate { it.mode to (it.id!! to it.playCount) } }

        log.debug("收到数据库的可用数据：{}", recordedUserMap.size)

        val needUpdate = micros.flatMap { micro ->
            val userID = micro.userID
            val userPCMap = recordedUserMap[userID] ?: emptyMap()

            val userPCList = List(4) { i -> userPCMap[i.toByte()] ?: (-1L to -1L) }

            val currents = listOf(
                micro.rulesets?.osu?.playCount ?: 0L,
                micro.rulesets?.taiko?.playCount ?: 0L,
                micro.rulesets?.fruits?.playCount ?: 0L,
                micro.rulesets?.mania?.playCount ?: 0L,
            )

            userPCList.mapIndexedNotNull { index, (id, record) ->
                val current = currents[index]

                if (record !in 0..< current) {
                    log.debug("跳过玩家: {}: {}，当前: {}，记录 pc: {}，记录 id: {}", micro.username, index, current, record, id)
                    return@mapIndexedNotNull null
                }

                // 这里可能造成新玩家没法触发增量查询，但是我觉得可以接受
                log.debug("当前玩家: {}: {}，当前 pc: {}，记录 pc: {}，记录 id: {}", micro.username, index, current, record, id)

                val delta = current - record
                val mode = index.toOsuMode()
                Triple(micro, mode, delta)
            }
        }

        if (needUpdate.isEmpty()) return Triple(0, 0, 0)

        val reallyNeedUpgrade = needUpdate.filter { (micro, mode, delta) ->
            val saved = scoreDao.getYesterdayCount(micro.userID, mode)

            log.debug("当前玩家: {}: {}，当前差值: {}，记录昨日成绩数: {}", micro.username, mode.modeValue, delta, saved)

            delta > saved
        }.map { it.first to it.second }

        val scoreCount = updatingUsers(reallyNeedUpgrade)

        val needSize = needUpdate.map { it.first.userID }.toSet().size
        val reallySize = reallyNeedUpgrade.map { it.first.userID }.toSet().size

        waitForRateLimit(updateCoolingTime.inWholeMilliseconds)

        return Triple(needSize, reallySize, scoreCount)
    }

    private fun updatingUsers(needUpdate: List<Pair<MicroUser, OsuMode>>): Int {
        val scoreCount = AtomicInteger(0)

        needUpdate.forEach { (user, mode) ->
            try {
                waitForRateLimit(getRecentCoolingTime.inWholeMilliseconds)
                val count = scoreApiService.getRecentScore(user.userID, mode, 0, 999, isBackground = true).size
                log.info("正在刷新 ${user.username}：${mode.shortName} 模式的 $count 条成绩...")
                scoreCount.addAndGet(count)
            } catch (e: Exception) {
                log.warn("获取 ${user.username} 成绩失败: ${e.message}")
            }
        }

        return scoreCount.get()
    }

    companion object {
        private val log = LoggerFactory.getLogger(DailyStatisticsService::class.java)
    }
}