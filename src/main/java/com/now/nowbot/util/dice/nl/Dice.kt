package com.now.nowbot.util.dice.nl

import org.slf4j.LoggerFactory
import java.time.Clock
import java.util.concurrent.ThreadLocalRandom

class Dice : AutoCloseable {
    private val log = LoggerFactory.getLogger(Dice::class.java)
    private var model: DiceNL? = null
    private var closed = false

    fun reply(body: String): String? {
        val text = body.trim { Character.isWhitespace(it) }
        if (text.isEmpty()) return null
        if (text.codePointCount(0, text.length) > DiceNL.MAX_CHARS) {
            return "太长了, 缩短到 ${DiceNL.MAX_CHARS} 个字以内吧."
        }

        val ir = synchronized(this) {
            if (closed) return null
            try {
                val parser = model ?: DiceNL().also { model = it }
                parser.parse(text)
            } catch (e: RuntimeException) {
                if (model != null && e is IllegalArgumentException) return "这个范围里没有可以抽的数, 重新选吧!"
                return unavailable(e)
            } catch (e: LinkageError) {
                return unavailable(e)
            }
        }
        return Replies.draw(ir, ThreadLocalRandom.current(), Clock.systemDefaultZone())
    }

    private fun unavailable(e: Throwable): String? {
        log.warn("DiceNL {}失败: {}", if (model == null) "加载" else "推理", e.javaClass.simpleName)
        close()
        return null
    }

    @Synchronized
    override fun close() {
        if (closed) return
        closed = true
        model?.close()
    }
}
