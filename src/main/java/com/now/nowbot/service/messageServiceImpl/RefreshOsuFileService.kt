package com.now.nowbot.service.messageServiceImpl

import com.now.nowbot.dao.ServiceCallStatisticsDao
import com.now.nowbot.entity.ServiceCallStatistic
import com.now.nowbot.qq.event.MessageEvent
import com.now.nowbot.service.MessageService
import com.now.nowbot.service.osuApiService.OsuBeatmapApiService

import com.now.nowbot.throwable.botRuntimeException.IllegalArgumentException
import com.now.nowbot.throwable.botRuntimeException.IllegalStateException
import com.now.nowbot.throwable.botRuntimeException.NoSuchElementException
import com.now.nowbot.util.Instruction
import org.slf4j.Logger
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import java.io.IOException

@Service("REFRESH_FILE")
class RefreshOsuFileService(
    private val osuBeatmapApiService: OsuBeatmapApiService,
    private val serviceCallStatisticsDao: ServiceCallStatisticsDao
) :
    MessageService<Long> {
    override fun isHandle(event: MessageEvent, messageText: String): Boolean {
        return Instruction.REFRESH_FILE.matcher(messageText).find()
    }

    override fun beforeHandle(
        event: MessageEvent,
        messageText: String,
        data: MessageService.DataValue<Long>,
    ): Boolean {
        val matcher = Instruction.REFRESH_FILE.matcher(messageText)

        return if (matcher.find()) {
            val bid = matcher.group("bid")?.toLongOrNull() ?:
            serviceCallStatisticsDao.getLastBeatmapID(event) ?:
            throw IllegalArgumentException.WrongException.BeatmapID()

            data.value = bid
            true
        } else {
            false
        }
    }

    override fun handleMessage(event: MessageEvent, param: Long): ServiceCallStatistic? {
        val sid =
            try {
                osuBeatmapApiService.getBeatmapFromDatabase(param).beatmapsetID
            } catch (_: Exception) {
                throw NoSuchElementException.Beatmap(param)
            }

        val s =
            try {
                osuBeatmapApiService.getBeatmapset(sid)
            } catch (_: Exception) {
                throw NoSuchElementException.Beatmap(sid)
            }

        var count = 0

        for (b in s.beatmaps!!) try {
            if (osuBeatmapApiService.refreshBeatmapFileFromDirectory(b.beatmapID)) {
                count++
            }
        } catch (e: IOException) {
            log.error("刷新文件：IO 异常", e)
            throw IllegalStateException.ReadFile("刷新文件")
        }

        if (count == 0) {
            event.replyAsync(NoSuchElementException.BeatmapCache(s.previewName))
        } else {
            event.replyAsync("已成功刷新谱面 ${s.previewName} 的所有相关联的 $count 个缓存文件。")
        }

        return ServiceCallStatistic.builds(event, beatmapIDs = s.beatmaps?.map { it.beatmapID })
    }

    companion object {
        private val log: Logger = LoggerFactory.getLogger(RefreshOsuFileService::class.java)
    }
}
