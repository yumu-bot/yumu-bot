package com.now.nowbot.service.messageServiceImpl

import com.now.nowbot.dao.OsuUserInfoDao
import com.now.nowbot.dao.ScoreDao
import com.now.nowbot.entity.ServiceCallStatistic
import com.now.nowbot.model.enums.OsuMode
import com.now.nowbot.model.enums.OsuMode.Companion.toOsuMode
import com.now.nowbot.qq.event.MessageEvent
import com.now.nowbot.restrict.RestrictUtils.isNotSuperAdmin
import com.now.nowbot.restrict.RestrictUtils.isSuperAdmin
import com.now.nowbot.service.DailyStatisticsService
import com.now.nowbot.service.MessageService
import com.now.nowbot.service.divingFishApiService.ChunithmApiService
import com.now.nowbot.service.divingFishApiService.MaimaiApiService
import com.now.nowbot.service.lxnsApiService.LxMaiApiService
import com.now.nowbot.service.messageServiceImpl.UpdateTriggerService.UpdateType.*
import com.now.nowbot.service.osuApiService.OsuBeatmapApiService
import com.now.nowbot.throwable.botRuntimeException.PermissionException.DeniedException.BelowSuperAdministrator
import com.now.nowbot.throwable.botRuntimeException.UnsupportedOperationException
import com.now.nowbot.util.AsyncMessageUtil
import com.now.nowbot.util.DataUtil
import com.now.nowbot.util.Instruction
import com.now.nowbot.util.command.FLAG_ANY
import com.now.nowbot.util.command.FLAG_MODE
import org.springframework.stereotype.Service

@Service("UPDATE")
class UpdateTriggerService(
    private val maimaiApiService: MaimaiApiService,
    private val lxMaiApiService: LxMaiApiService,
    private val chunithmApiService: ChunithmApiService,
    private val dailyStatisticsService: DailyStatisticsService,
    private val beatmapApiService: OsuBeatmapApiService,
    private val infoDao: OsuUserInfoDao,
    private val scoreDao: ScoreDao,
) : MessageService<Pair<UpdateTriggerService.UpdateType, String?>> {

    enum class UpdateType {
        DIVING_FISH, LXNS, OSU_PERCENT, OSU_DAILY, OSU_TTH_INIT, OSU_STAR_RATING, OSU_EXTEND, OSU_BEATMAP_TAG;

        companion object {
            fun getType(string: String?): UpdateType {
                return when(string?.trim()) {
                    "e", "ex", "ext", "extend" -> OSU_EXTEND
                    "m", "mai", "maimai" -> DIVING_FISH
                    "l", "lx", "lxns", "luoxue", "lady" -> LXNS
                    "o", "p", "percent", "per" -> OSU_PERCENT
                    "d", "daily" -> OSU_DAILY
                    "s", "r", "star", "sr", "rating" -> OSU_STAR_RATING
                    "i", "tth", "init" -> OSU_TTH_INIT
                    "t", "tag" -> OSU_BEATMAP_TAG
                    else -> throw UnsupportedOperationException("""
                        请输入需要更新的种类：
                        
                        e -> osu extend beatmap update
                        m -> maimai
                        i -> osu totalhits init
                        l -> lxns
                        p -> osu percent
                        d -> osu daily
                        r -> flush osu star rating
                        t -> update beatmap tags
                    """.trimIndent())
                }
            }
        }
    }

    override fun isHandle(event: MessageEvent, messageText: String): Boolean {
        return Instruction.UPDATE.matcher(messageText).find()
    }

    override fun beforeHandle(
        event: MessageEvent,
        messageText: String,
        data: MessageService.DataValue<Pair<UpdateType, String?>>
    ): Boolean {
        val matcher = Instruction.UPDATE.matcher(messageText)
        if (!matcher.find()) {
            return false
        }

        if (event.isSuperAdmin()) {
            val any: String? = matcher.group(FLAG_MODE)

            data.value = UpdateType.getType(any) to matcher.group(FLAG_ANY)
            return true
        } else return false
    }

    override fun handleMessage(event: MessageEvent, param: Pair<UpdateType, String?>): ServiceCallStatistic? {
        when(param.first) {
            OSU_PERCENT -> {
                event.replyAsync("正在尝试更新玩家百分比数据！")
                val count = infoDao.percentilesDailyUpsert()
                event.replyAsync("已更新 $count 条玩家百分比数据。")
            }

            DIVING_FISH -> {
                event.replyAsync(
                    """
                    正在尝试更新水鱼数据！
                    注意，这不会更新落雪数据。
                    """.trimIndent()
                )

                val startTime = System.currentTimeMillis()

                maimaiApiService.updateMaimaiSongLibraryDatabase()
                val time1 = System.currentTimeMillis()
                maimaiApiService.updateMaimaiAliasLibraryDatabase()
                val time3 = System.currentTimeMillis()
                maimaiApiService.updateMaimaiFitLibraryDatabase()
                val time4 = System.currentTimeMillis()
                chunithmApiService.updateChunithmSongLibraryDatabase()
                val time5 = System.currentTimeMillis()
                chunithmApiService.updateChunithmAliasLibraryDatabase()

                val endTime = System.currentTimeMillis()

                event.replyAsync("""
                    更新水鱼数据完成。
                    舞萌歌曲库：${DataUtil.time2HMS(time1 - startTime)}
                    舞萌玩家排名库：${DataUtil.time2HMS(time3 - time1)}
                    舞萌拟合定数库：${DataUtil.time2HMS(time4 - time3)}
                    中二节奏歌曲数据库：${DataUtil.time2HMS(time5 - time4)}
                    中二节奏外号库：${DataUtil.time2HMS(endTime - time5)}
                    
                    总耗时：${DataUtil.time2HMS(endTime - startTime)}
                    """.trimIndent()
                )
            }

            LXNS -> {
                event.replyAsync("正在尝试更新落雪数据！")

                val startTime = System.currentTimeMillis()
                lxMaiApiService.saveLxMaiSongs()
                val time1 = System.currentTimeMillis()
                lxMaiApiService.saveLxMaiCollections()
                val endTime = System.currentTimeMillis()

                event.replyAsync("""
                    更新落雪数据完成。
                    
                    歌曲数据库：${DataUtil.time2HMS(time1 - startTime)}
                    收藏库：${DataUtil.time2HMS(endTime - time1)}
                    总耗时：${DataUtil.time2HMS(endTime - startTime)}
                    """.trimIndent()
                )
            }

            OSU_DAILY -> {
                if (event.isNotSuperAdmin()) {
                    throw BelowSuperAdministrator()
                }

                AsyncMessageUtil.doubleCheck(
                    event,
                    onCheck = {
                        event.reply("高耗时操作：你确定要开始统计所有玩家的今日数据吗？回复 OK 确认。")
                    },
                    onSuccess = {
                        val startTime = System.currentTimeMillis()

                        val started = dailyStatisticsService.collectInfoAndScores {
                            val endTime = System.currentTimeMillis()
                            event.replyAsync("每日数据更新已完成，耗时：${DataUtil.time2HMS(endTime - startTime)}")
                        }
                        event.replyAsync(if (started) "已提交更新指令, 系统正在后台处理..." else "每日统计正在运行, 未重复提交.")
                    }
                )
            }

            OSU_STAR_RATING -> {
                val mode = param.second.toOsuMode()

                val modeStr = if (mode == OsuMode.DEFAULT) {
                    "所有"
                } else {
                    " ${mode.fullName} "
                }

                AsyncMessageUtil.doubleCheck(
                    event,
                    onCheck = {
                        event.reply("高危操作：你确定要删去${modeStr}模式的星数吗？回复 OK 确认。")
                    },
                    onSuccess = {
                        val count = scoreDao.deleteByMode(mode)

                        val c = if (count > 0) {
                            "\n总计 $count 条。"
                        } else {
                            ""
                        }

                        event.replyAsync("已经清除 $modeStr 模式的星数。${c}")
                    }
                )
            }

            OSU_TTH_INIT -> {
                AsyncMessageUtil.doubleCheck(
                    event,
                    onCheck = {
                        event.reply("高耗时操作：你确定要开始刷新所有玩家的数据 (user_statistics) 吗？回复 OK 确认。")
                    },
                    onSuccess = {
                        event.replyAsync("已提交更新指令，系统正在后台处理...")
                        Thread.startVirtualThread {
                            dailyStatisticsService.initializingBindUser()
                        }
                    }
                )
            }

            OSU_EXTEND -> {
                event.replyAsync("正在尝试更新最旧 500 条扩展谱面数据！")
                val (count, count2) = beatmapApiService.updateExtendedBeatmapFailTimes()
                if (count < 0 || count2 < 0) {
                    event.replyAsync("出现了错误。")
                } else {
                    event.replyAsync("已更新 $count($count2) 条扩展谱面数据。")
                }
            }

            OSU_BEATMAP_TAG -> {
                event.replyAsync("正在尝试更新谱面标签！")
                beatmapApiService.updateBeatmapTagLibraryDatabase()
            }
        }

        return null
    }
}
