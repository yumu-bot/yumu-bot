package com.now.nowbot.service.messageServiceImpl

import com.now.nowbot.dao.BindDao
import com.now.nowbot.entity.ServiceCallStatistic
import com.now.nowbot.model.BindUser
import com.now.nowbot.model.enums.OsuMode
import com.now.nowbot.model.osu.OsuUser
import com.now.nowbot.qq.event.MessageEvent
import com.now.nowbot.service.MessageService
import com.now.nowbot.service.MessageService.DataValue
import com.now.nowbot.service.messageServiceImpl.BlockService.BlockParam
import com.now.nowbot.service.osuApiService.OsuUserApiService
import com.now.nowbot.throwable.botRuntimeException.BlockException
import com.now.nowbot.throwable.botRuntimeException.NoSuchElementException
import com.now.nowbot.throwable.botRuntimeException.UnsupportedOperationException
import com.now.nowbot.util.CommandUtil
import com.now.nowbot.util.Instruction
import com.now.nowbot.util.command.FLAG_ANY
import com.now.nowbot.util.command.StripPipeline
import org.springframework.stereotype.Service
import org.springframework.web.client.HttpClientErrorException

@Service("BLOCK")
class BlockService(
    private val userApiService: OsuUserApiService,
    private val bindDao: BindDao,
    private val commandUtil: CommandUtil,
) : MessageService<BlockParam> {

    data class BlockParam(val userID: Long)

    override fun isHandle(
        event: MessageEvent,
        messageText: String,
        data: DataValue<BlockParam>,
    ): Boolean {
        val matcher = Instruction.BLOCK.matcher(messageText)
        if (!matcher.find()) return false

        val context = StripPipeline(matcher.group(FLAG_ANY).orEmpty())
            .trim()
            .context

        if (!event.hasAt() && context.text.isBlank()) {
            throw BlockException.WrongException.CannotBlockSelf()
        }

        val userID = commandUtil.getUserID(context, event)
            ?: throw NoSuchElementException.Player()

        data.value = BlockParam(userID)

        return true
    }

    override fun handleMessage(event: MessageEvent, param: BlockParam): ServiceCallStatistic? {
        val bindUser = bindDao.getBindFromQQ(event.sender.contactID)
        if (!bindUser.hasToken) {
            throw UnsupportedOperationException.NoOauthBind()
        }

        val me = userApiService.refreshUserTokenInstant(bindUser, isMyself = true)
        val target = try {
            userApiService.getOsuUserWithToken(me, param.userID, OsuMode.DEFAULT)
        } catch (_: HttpClientErrorException.NotFound) {
            throw NoSuchElementException.Player(param.userID.toString())
        }

        val attributes = target.currentUserAttributes ?: throw BlockException.Unknown()

        throw if (attributes.hasBlocked) {
            BlockException.BlockResult.Blocked(target.username)
        } else {
            BlockException.BlockResult.NotBlocked(target.username, getPrivateMessageHint(target))
        }
    }

    private fun getPrivateMessageHint(target: OsuUser): String {
        return if (target.pmFriendsOnly) {
            "对方只接收好友的私聊。"
        } else {
            "对方可以接收任何私聊。"
        }
    }

}
