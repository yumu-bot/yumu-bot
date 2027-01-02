package com.now.nowbot.service.messageServiceImpl

import com.now.nowbot.dao.BindDao
import com.now.nowbot.entity.ServiceCallStatistic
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

    data class BlockParam(val userID: Long?)

    override fun isHandle(event: MessageEvent, messageText: String): Boolean {
        return Instruction.BLOCK.matcher(messageText).find()
    }

    override fun beforeHandle(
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

        data.value = BlockParam(userID)

        return true
    }

    override fun handleMessage(event: MessageEvent, param: BlockParam): ServiceCallStatistic? {
        val userID = param.userID
        if (userID == null) {
            event.reply(NoSuchElementException.Player())
            return null
        }

        val bindUser = bindDao.getBindFromQQ(event.sender.contactID)
        if (!bindUser.hasToken) {
            event.reply(UnsupportedOperationException.NoOauthBind())
            return null
        }

        val me = userApiService.refreshUserTokenInstant(bindUser, isMyself = true)
        val target = try {
            userApiService.getOsuUserWithToken(me, userID, OsuMode.DEFAULT)
        } catch (_: HttpClientErrorException.NotFound) {
            event.reply(NoSuchElementException.Player(userID.toString()))
            return null
        }

        val attributes = target.currentUserAttributes
        if (attributes == null) {
            event.reply(BlockException.Unknown())
            return null
        }

        if (attributes.hasBlocked) {
            event.reply(BlockException.BlockResult.Blocked(target.username))
        } else {
            event.reply(BlockException.BlockResult.NotBlocked(target.username, getPrivateMessageHint(target)))
        }

        return null
    }

    private fun getPrivateMessageHint(target: OsuUser): String {
        return if (target.pmFriendsOnly) {
            "对方只接收好友的私聊。"
        } else {
            "对方可以接收任何私聊。"
        }
    }

}
