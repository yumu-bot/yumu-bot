package com.now.nowbot.throwable.botRuntimeException

import com.now.nowbot.throwable.BotException
import com.now.nowbot.throwable.TipsRuntimeException

open class BlockException(message: String) : TipsRuntimeException(message), BotException {
    class Unknown : BlockException("无法获取对方用户是否屏蔽了你。")

    open class WrongException(message: String) : BlockException(message) {
        class CannotBlockSelf : WrongException("你无法屏蔽自己。")
    }

    open class BlockResult(message: String) : BlockException(message) {
        class Blocked(name: String) :
            BlockResult("玩家 $name 已经屏蔽了你。或许不打扰才是最好的选择。")

        class NotBlocked(name: String, hint: String) :
            BlockResult("玩家 $name 没有屏蔽你。$hint")
    }
}
