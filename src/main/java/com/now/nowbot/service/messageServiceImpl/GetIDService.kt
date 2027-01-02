package com.now.nowbot.service.messageServiceImpl

import com.now.nowbot.dao.BindDao
import com.now.nowbot.entity.ServiceCallStatistic
import com.now.nowbot.qq.event.MessageEvent
import com.now.nowbot.restrict.RestrictUtils.isCommonUser
import com.now.nowbot.service.MessageService
import com.now.nowbot.service.MessageService.DataValue
import com.now.nowbot.service.osuApiService.OsuUserApiService

import com.now.nowbot.throwable.botRuntimeException.BindException
import com.now.nowbot.throwable.botRuntimeException.IllegalStateException
import com.now.nowbot.throwable.botRuntimeException.PermissionException
import com.now.nowbot.util.AsyncMethodExecutor
import com.now.nowbot.util.DataUtil.splitString
import com.now.nowbot.util.Instruction
import org.springframework.stereotype.Service
import java.util.concurrent.Callable

@Service("GET_ID")
class GetIDService(private val userApiService: OsuUserApiService, private val bindDao: BindDao) : MessageService<List<String>> {

    override fun isHandle(event: MessageEvent, messageText: String): Boolean {
        return Instruction.GET_ID.matcher(messageText).find()
    }

    @Throws(Throwable::class) override fun beforeHandle(
        event: MessageEvent,
        messageText: String,
        data: DataValue<List<String>>
    ): Boolean {
        val m = Instruction.GET_ID.matcher(messageText)
        if (m.find()) {

            val str: String? = m.group("data")

            val names = if (event.hasAt()) {
                val bs = bindDao.getBindFromQQs(event.targets).ifEmpty { throw BindException.NotBindException.UserNotBind() }

                event.replyAsync(bs.joinToString(",") { it.userID.toString() })
                return false
            } else {
                splitString(str)
            }

            data.value = names ?: throw IllegalStateException.Fetch("玩家名")
            return true
        } else return false
    }

    @Throws(Throwable::class) override fun handleMessage(event: MessageEvent, param: List<String>): ServiceCallStatistic? {
        if (event.isCommonUser()) {
            throw PermissionException.DeniedException.BelowGroupAdministrator()
        }

        val sb = StringBuilder()

        val actions = param.map {
            Callable {
                try {
                    it to userApiService.getOsuID(it)
                } catch (_: Exception) {
                    it to -1L
                }
            }
        }

        val ids = AsyncMethodExecutor.awaitBatch(actions)
            .filter { it.second > 0L }
            .toMap()

        param.forEach {
            val id = ids[it] ?: -1

            sb.append(id).append(',')
        }

        /*

        for (name in names) {
            if (name.isBlank()) {
                continue
            }

            val id: Long

            try {
                id = userApiService.getOsuId(name)
            } catch (e: Exception) {
                sb.append("name=").append(name).append(" not found").append(',')
                continue
            }

            sb.append(id).append(',')
        }

         */

        event.replyAsync(sb.toString().removeSuffix(","))

        return ServiceCallStatistic.builds(event, userIDs = ids.values)
    }
}
