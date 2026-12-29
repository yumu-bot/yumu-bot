package com.now.nowbot.qq.tencent

import com.now.nowbot.qq.message.ImageMessage
import com.now.nowbot.qq.message.KeyboardMessage
import com.now.nowbot.qq.message.MessageChain
import com.now.nowbot.qq.message.TextMessage
import com.now.nowbot.restrict.RestrictImplement
import com.now.nowbot.service.osuApiService.OsuUserApiService
import com.now.nowbot.service.qqImageApiService.QQImageMarkdownConverter
import com.now.nowbot.throwable.botRuntimeException.BindException
import com.now.nowbot.throwable.botRuntimeException.OAUTH_BIND_TIP
import com.now.nowbot.util.QQMsgUtil
import com.yumu.YumuService
import com.yumu.model.packages.Command
import com.yumu.model.packages.QueryName
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlin.time.Duration.Companion.seconds

object YumuServer : YumuService {
    lateinit var userApiService: OsuUserApiService

    /** 由 [QQImageMarkdownConverter] 初始化时注入, 用于把图文消息转成带图 Markdown */
    @Volatile
    var imageMarkdownConverter: QQImageMarkdownConverter? = null

    override suspend fun onCommand(param: Command.Request): Command.Response {
        val channel = Channel<Command.Response>(0, BufferOverflow.DROP_LATEST)
        val scope = CoroutineScope(currentCoroutineContext())
        val contact = Contact(param.uid) {
            scope.launch { channel.send(it) }
        }
        val df = CompletableDeferred<MessageChain?>()
        val event = Event(contact, param.command)
        RestrictImplement.onTencentMessage(event) {
            df.complete(it)
        }
        val response = try {
            val messageChain = withTimeout(10.seconds) {
                df.await()
            }
            if (messageChain == null) {
                // 全空数据为忽略消息
                Command.Response()
            } else {
                messageToResponse(messageChain)
            }
        } catch (_: TimeoutCancellationException) {
            return Command.Response("结果处理超时啦, 压力比较大, 请稍后再试")
        }
        return response
    }

    override suspend fun onQueryName(param: QueryName.Request): QueryName.Response {
        val userID = userApiService.getOsuID(param.name)
        return QueryName.Response(param.name, userID)
    }

    fun messageToResponse(messageChain: MessageChain): Command.Response {
        val (textList, imageList) = messageChain.messageList.filter { it is TextMessage || it is ImageMessage }
            .partition { it is TextMessage }
        val md = messageChain.markdown
        val keyboard: String? = messageChain.keyboard?.toString()

        // markdown 会覆盖普通消息
        if (md != null) {
            return Command.Response(
                md.toString(),
                image = null,
                isUrl = false,
                isMarkdown = true,
                keyboard = keyboard
            )
        }

        val api = TencentBotListener.safeOpenApi
        // 按钮(keyboard)只在 Markdown 消息上渲染, 带按钮的单图消息也必须转 Markdown
        val hasKeyboard = messageChain.keyboard != null
        val canUpload = imageList.isNotEmpty() &&
                (imageList.size > 1 || textList.isNotEmpty() || hasKeyboard) &&
                messageChain.messageList.all { it is TextMessage || it is ImageMessage || it is KeyboardMessage }

        if (api != null) {
            val markdown = if (canUpload) runBlocking { TencentMarkdownUploader(api).upload(messageChain) } else null
            markdown?.let {
                return Command.Response(
                    it,
                    image = null,
                    isUrl = false,
                    isMarkdown = true,
                    keyboard = keyboard
                )
            }
        } else if (canUpload) {
            return buildWsMarkdownResponse(messageChain, keyboard)
        } else {
            imageMarkdownConverter?.convert(messageChain)?.markdown?.let {
                return Command.Response(
                    it,
                    image = null,
                    isUrl = false,
                    isMarkdown = true,
                    keyboard = keyboard
                )
            }
        }

        var text = textList.joinToString { it.toString() }
        if (text.contains(OAUTH_BIND_TIP)) {
            text = BindException.TokenExpiredException.OfficialTokenExpired().message!!
        }
        var image: String? = null
        var isUrl = false
        if (imageList.isNotEmpty()) {
            val imageData = imageList.first() as ImageMessage
            if (imageData.isUrl) {
                isUrl = true
                image = imageData.path
            } else {
                image = QQMsgUtil.byte2str(imageData.data)
            }
        }
        val result = Command.Response(
            text,
            image,
            isUrl = isUrl,
            isMarkdown = false,
            keyboard = keyboard
        )
        return result
    }

    private fun buildWsMarkdownResponse(messageChain: MessageChain, keyboard: String?): Command.Response {
        val markdownImages = mutableListOf<Command.MarkdownImage>()
        val content = buildString {
            for (part in messageChain.messageList) {
                when (part) {
                    is TextMessage -> append(TencentMarkdownUploader.replaceBindingPlaceholder(part.message))
                    is ImageMessage -> {
                        val placeholder = "{{md_img_${markdownImages.size}}}"
                        val image = if (part.isUrl && !part.path.isNullOrBlank()) {
                            Command.MarkdownImage(
                                placeholder = placeholder,
                                data = part.path!!,
                                isUrl = true,
                            )
                        } else {
                            val base64 = if (part.data != null) {
                                QQMsgUtil.byte2str(part.data)
                            } else {
                                QQMsgUtil.byte2str(runBlocking { TencentMarkdownUploader.readBytes(part) })
                            }
                            Command.MarkdownImage(
                                placeholder = placeholder,
                                data = base64,
                                isUrl = false,
                            )
                        }
                        markdownImages += image
                        append("\n\n$placeholder\n\n")
                    }
                }
            }
        }
        return Command.Response(
            text = content,
            image = null,
            isUrl = false,
            isMarkdown = true,
            keyboard = keyboard,
            markdownImages = markdownImages,
        )
    }
}
