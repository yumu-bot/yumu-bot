package com.now.nowbot.service.messageServiceImpl

import com.mikuac.shiro.core.BotContainer
import com.now.nowbot.cache.QQMessageCacheProvider
import com.now.nowbot.config.FileConfig
import com.now.nowbot.config.NewbieConfig
import com.now.nowbot.dao.BindDao
import com.now.nowbot.entity.*
import com.now.nowbot.mapper.UserProfileItemRepository
import com.now.nowbot.mapper.UserProfileRepository
import com.now.nowbot.model.UserProfile.UserProfileType
import com.now.nowbot.model.UserProfile.UserProfileType.*
import com.now.nowbot.qq.event.GroupMessageEvent
import com.now.nowbot.qq.event.MessageEvent
import com.now.nowbot.qq.event.getResponseFromStringOrArray
import com.now.nowbot.qq.message.MessageChain
import com.now.nowbot.qq.onebot.contact.Group
import com.now.nowbot.restrict.RestrictUtils.isSuperAdmin
import com.now.nowbot.service.*
import com.now.nowbot.service.MessageService.DataValue
import com.now.nowbot.service.messageServiceImpl.CustomService.CustomOperate.DELETE
import com.now.nowbot.service.messageServiceImpl.CustomService.CustomOperate.UNKNOWN
import com.now.nowbot.service.messageServiceImpl.CustomService.CustomParam
import com.now.nowbot.throwable.TipsException
import com.now.nowbot.throwable.TipsRuntimeException
import com.now.nowbot.throwable.botRuntimeException.IllegalStateException
import com.now.nowbot.util.AsyncMessageUtil
import com.now.nowbot.util.Instruction
import com.now.nowbot.util.exchangeToBody
import org.slf4j.Logger
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.core.annotation.Order
import org.springframework.data.repository.findByIdOrNull
import org.springframework.stereotype.Service
import org.springframework.transaction.support.TransactionSynchronization
import org.springframework.transaction.support.TransactionSynchronizationManager
import org.springframework.transaction.support.TransactionTemplate
import org.springframework.web.client.RestClient
import java.nio.file.Files
import java.nio.file.Path
import java.time.OffsetDateTime
import java.util.*
import java.util.concurrent.CompletableFuture
import java.util.regex.Matcher
import kotlin.time.Duration.Companion.seconds

@Service("CUSTOM")
@Order(0)
class CustomService(
    @field:Qualifier("restClient")
    private val restClient: RestClient,
    private val bindDao: BindDao,
    private val userProfileRepository: UserProfileRepository,
    private val userProfileItemRepository: UserProfileItemRepository,
    private val transactions: TransactionTemplate,
    private val notifications: PostgresNotificationService,
    private val botContainer: BotContainer,
    private val messageCache: QQMessageCacheProvider,
    config: NewbieConfig,
    fileConfig: FileConfig,
) : MessageService<CustomParam>, PassiveMessageHandler {
    private val reviewGroups = config.customReviewGroups.filter { it > 0 }.toSet()

    init {
        FILE_DIV_PATH = Path.of(fileConfig.bgdir, "user-profile")
        notifications.subscribe(PROFILE_CHANGED) { id ->
            id.toLongOrNull()?.let { ImageService.evictUserProfileCache(it) }
        }
    }

    // url == null 是删除图片
    data class CustomParam(
        val uid: Long,
        val type: UserProfileType,
        val url: String?,
    )

    override fun isHandle(event: MessageEvent, messageText: String, data: DataValue<CustomParam>): Boolean {

        val matcher = Instruction.CUSTOM.matcher(messageText)
        if (!matcher.find()) {
            return false
        }

        data.value = getParam(event, matcher).get()

        return true
    }

    private fun getParam(event: MessageEvent, matcher: Matcher): CompletableFuture<CustomParam> {
        val first = matcher.group("operate")?.lowercase()
        val operate = CustomOperate.getOperate(first)
        val type = UserProfileType.getType(matcher.group("type")?.lowercase() ?: first.takeIf { operate == UNKNOWN })
        val userId = bindDao.getBindFromQQ(event.sender.contactID).userID

        if (operate == DELETE) return confirmDeleteAsync(userId, type, event)
        if (reviewGroups.isEmpty()) throw TipsException("未配置 custom 审核群, 暂时无法提交图片.")

        val url = event.image?.path
        return if (url.isNullOrBlank()) {
            waitImageAsync(userId, type, event)
        } else {
            CompletableFuture.completedFuture(CustomParam(userId, type, url))
        }
    }

    private fun confirmDeleteAsync(
        userId: Long,
        type: UserProfileType,
        event: MessageEvent
    ): CompletableFuture<CustomParam> {
        val future = CompletableFuture<CustomParam>()

        AsyncMessageUtil.doubleCheck(
            event = event,
            keywords = listOf("OK"),
            onCheck = {
                event.reply("清除自定义 ${type.name} 并取消该类型的待审申请? 回复 OK 确认.")
            },
            onOverTime = {
                future.completeExceptionally(TipsException("操作超时，请重试。"))
            },
            onFailure = {
                future.completeExceptionally(TipsException("清除过程已中止。"))
            },
            onSuccess = { _ ->
                future.complete(CustomParam(userId, type, null))
            }
        )

        return future
    }

    private fun waitImageAsync(
        userId: Long,
        type: UserProfileType,
        event: MessageEvent
    ): CompletableFuture<CustomParam> {
        val future = CompletableFuture<CustomParam>()

        AsyncMessageUtil.doubleCheck(
            event = event,
            keywords = emptyList(),
            onCheck = {
                event.reply("请发送一张图片。")
            },
            onOverTime = {
                future.completeExceptionally(TipsException("等待图片超时，请重试。"))
            },
            onFailure = {
                future.completeExceptionally(TipsException("未收到图片，请重试。"))
            },
            timeout = 60.seconds,
            onSuccess = { response ->
                if (response.hasImage() && !response.image?.path.isNullOrEmpty()) {
                    future.complete(CustomParam(userId, type, response.image!!.path))
                } else {
                    future.completeExceptionally(TipsException("没有获取到您发送的图片。请重试。"))
                }
            }
        )

        return future
    }

    override fun handleMessage(event: MessageEvent, param: CustomParam): ServiceCallStatistic? {
        if (param.url == null) {
            val deleted = transactions.execute {
                val item = lockItem(UserProfileKey(param.uid, param.type.column))
                val profile =
                    userProfileRepository.findTopById(param.uid)?.takeIf { param.type.profileField.get(it) != null }
                if (item != null) userProfileItemRepository.delete(item)
                if (profile != null) updateProfile(profile, param.type, null)
                item != null || profile != null
            }
            event.replyAsync(if (deleted == true) "已清除自定义 ${param.type}." else "没有设置自定义 ${param.type}.")
        } else {
            val image = try {
                restClient.get().uri(param.url).exchangeToBody<ByteArray>()
            } catch (_: Exception) {
                throw IllegalStateException.Fetch("自定义图片")
            }
            if (image.isEmpty()) throw IllegalStateException.Fetch("自定义图片")
            submit(event, param, image)
        }
        return ServiceCallStatistic.building(event)
    }

    private fun lockItem(key: UserProfileKey): UserProfileItem? {
        // 不同类型共用同一条生效配置, 首次设置时该行还不存在.
        userProfileItemRepository.lockProfile(key.userId)
        return userProfileItemRepository.findByIdOrNull(key)
    }

    private fun submit(event: MessageEvent, param: CustomParam, image: ByteArray) {
        val review = CustomReview(
            applicantId = event.sender.contactID,
            sourceGroupId = (event as? GroupMessageEvent)?.group?.contactID,
            sourceBotId = event.bot?.botID,
            reviewImage = image,
        )
        val key = UserProfileKey(param.uid, param.type.column)
        transactions.executeWithoutResult {
            val item = lockItem(key) ?: UserProfileItem(key.userId, key.type)
            if (item.review != null) throw TipsRuntimeException("已有 ${param.type} 图片等待审核, 请勿重复提交.")
            item.review = review
            item.lastUpdate = OffsetDateTime.now()
            userProfileItemRepository.save(item)
        }

        val text = buildString {
            appendLine("$REVIEW_PREFIX${review.reviewId}")
            appendLine("上传者: ${event.sender.name.orEmpty().lineSequence().first()} (QQ: ${review.applicantId})")
            appendLine("osu! ID: ${param.uid} | 类型: ${param.type}")
            appendLine("申请群: ${review.sourceGroupId ?: "非群聊"}")
            appendLine("Bot 管理员请回复本消息: 通过 或 拒绝 [原因]")
        }
        if (!pushReview(review, text)) {
            resolve(key, review.reviewId, false)
            throw TipsException("未能送达审核群, 请稍后重试.")
        }
        event.replyAsync("自定义 ${param.type} 已提交审核, 通过后生效.")
    }

    private fun pushReview(review: CustomReview, text: String): Boolean {
        val message = MessageChain.builder().addText(text).addImage(review.reviewImage).build()
        var sent = false
        for (groupId in reviewGroups) {
            try {
                val bot = RecoverableRestoreService.findBotForGroup(groupId)
                    ?: review.sourceBotId?.let { botContainer.robots[it] } ?: continue
                if (Group(bot, groupId).sendMessage(message).getTarget() != null) sent = true
            } catch (e: Exception) {
                log.warn("自定义: 推送申请 {} 到群 {} 失败", review.reviewId, groupId, e)
            }
        }
        return sent
    }

    override fun handlePassiveMessage(event: MessageEvent, messageText: String): Boolean {
        val approved = messageText == "通过"
        if (!approved && messageText != "拒绝" && !messageText.startsWith("拒绝 ")) return false
        if (event !is GroupMessageEvent || event.group.contactID !in reviewGroups || !event.isSuperAdmin()) return false

        val id = repliedReviewId(event) ?: return false
        val key = userProfileItemRepository.findReviewKey(id)
        val review = key?.let { resolve(it, id, approved) }
        if (key == null || review == null) {
            event.replyAsync("该申请已处理或已取消.")
            return true
        }

        if (!approved) notifyRejected(review, key.profileType, messageText.removePrefix("拒绝").trim())
        event.replyAsync("${key.userId} 的 ${key.profileType} 申请已${if (approved) "通过" else "拒绝"}.")
        return true
    }

    private fun repliedReviewId(event: GroupMessageEvent): UUID? {
        val replyId = event.replyMessage?.id ?: return null
        val bot = botContainer.robots[event.bot?.botID ?: return null] ?: return null
        val original = bot.getResponseFromStringOrArray(replyId.toInt())
        val groupId = event.group.contactID
        if (original.groupID != null && original.groupID != groupId) return null
        val senderId = original.sender?.userId ?: return null
        if (!botContainer.robots.containsKey(senderId) && !messageCache.isBotSender(groupId, senderId)) return null

        val text = when (val message = original.message) {
            is String -> message
            is List<*> -> {
                val segment = message.filterIsInstance<Map<*, *>>().firstOrNull { it["type"] == "text" }
                (segment?.get("data") as? Map<*, *>)?.get("text") as? String ?: return null
            }

            else -> return null
        }
        val header = text.lineSequence().first().trim()
        if (!header.startsWith(REVIEW_PREFIX)) return null
        return runCatching { UUID.fromString(header.removePrefix(REVIEW_PREFIX)) }.getOrNull()
    }

    private fun resolve(key: UserProfileKey, id: UUID, approved: Boolean): CustomReview? {
        return transactions.execute {
            val item = lockItem(key) ?: return@execute null
            val review = item.review?.takeIf { it.reviewId == id } ?: return@execute null
            if (approved) {
                val profile = userProfileRepository.findTopById(key.userId) ?: UserProfileLite().apply {
                    userId = key.userId
                    this.id = key.userId
                }
                item.path = updateProfile(profile, key.profileType, review)
                item.verify = true
                item.audit = null
            }
            item.review = null
            item.lastUpdate = OffsetDateTime.now()
            if (item.path == null) userProfileItemRepository.delete(item)
            review
        }
    }

    private fun notifyRejected(review: CustomReview, type: UserProfileType, reason: String) {
        val groupId = review.sourceGroupId ?: return
        val qq = review.applicantId ?: return
        if (groupId <= 0 || qq <= 0) return
        val bot = review.sourceBotId?.let { botContainer.robots[it] }
            ?: RecoverableRestoreService.findBotForGroup(groupId) ?: return
        try {
            val member = bot.getGroupMemberInfo(groupId, qq, true) ?: return
            if (member.retCode != 0 || member.data?.userId != qq) return
            val message = MessageChain.builder().addAt(qq).addText(" 你的自定义 $type 图片未通过审核.")
            if (reason.isNotBlank()) message.addText(" 原因: $reason")
            Group(bot, groupId).sendMessage(message.build())
        } catch (e: Exception) {
            log.warn("自定义: 无法在原群 {} 通知申请人 {}", groupId, qq, e)
        }
    }

    private fun updateProfile(profile: UserProfileLite, type: UserProfileType, review: CustomReview?): String? {
        val uid = requireNotNull(profile.id)
        val previous = type.profileField.get(profile)?.let { Path.of(it) }
        val path = review?.let { FILE_DIV_PATH.resolve("$uid-${it.reviewId}-$type.png").toAbsolutePath() }

        // 使用独立文件, 事务提交后才清理旧图, 回滚时只清理本次写入的图片.
        TransactionSynchronizationManager.registerSynchronization(object : TransactionSynchronization {
            override fun afterCompletion(status: Int) {
                when (status) {
                    TransactionSynchronization.STATUS_COMMITTED -> {
                        ImageService.evictUserProfileCache(uid)
                        deleteImage(uid, previous)
                    }

                    TransactionSynchronization.STATUS_ROLLED_BACK -> deleteImage(uid, path)
                }
            }
        })
        if (path != null && review != null) {
            Files.createDirectories(FILE_DIV_PATH)
            Files.write(path, review.reviewImage)
        }
        type.profileField.set(profile, path?.toString())
        userProfileRepository.save(profile)
        notifications.publish(PROFILE_CHANGED, uid.toString())
        return path?.toString()
    }

    private fun deleteImage(uid: Long, path: Path?) {
        val file = path?.toAbsolutePath()?.normalize() ?: return
        if (file.parent != FILE_DIV_PATH.toAbsolutePath().normalize() || !file.fileName.toString()
                .startsWith("$uid-")
        ) return
        try {
            Files.deleteIfExists(file)
        } catch (e: Exception) {
            log.warn("自定义: 清理图片 {} 失败", file, e)
        }
    }

    /**
     * 删除某类型的自定义配置
     */
    fun removeProfileItem(userId: Long, type: UserProfileType) {
        userProfileItemRepository.deleteByUserIdAndType(UserProfileKey(userId, type.column))
    }

    /**
     * 删除所有的自定义配置
     */
    fun removeAllProfileItem(userId: Long) {
        userProfileItemRepository.deleteAllByUserId(userId)
    }

    internal enum class CustomOperate {
        ADD,
        DELETE,
        UNKNOWN,

        ;
        companion object {
            fun getOperate(input: String?): CustomOperate {
                return when (input?.trim()) {
                    "s",
                    "save",
                    "a",
                    "add" -> ADD

                    "c",
                    "clear",
                    "d",
                    "delete",
                    "r",
                    "remove" -> DELETE

                    else -> UNKNOWN
                }
            }
        }
    }

    companion object {
        private val log: Logger = LoggerFactory.getLogger(CustomService::class.java)
        private const val REVIEW_PREFIX = "CUSTOM 审核 ID: "
        private const val PROFILE_CHANGED = "nowbot_custom_profile"
        lateinit var FILE_DIV_PATH: Path

        private val UserProfileKey.profileType
            get() = UserProfileType.entries.first { it.column == type }

        private val UserProfileType.profileField
            get() = when (this) {
                CARD -> UserProfileLite::card
                MASCOT -> UserProfileLite::mascot
                AVATAR_FRAME -> UserProfileLite::avatarFrame
                INFO -> UserProfileLite::infoPanel
                SCORE -> UserProfileLite::scorePanel
                PPM -> UserProfileLite::ppmPanel
                BANNER -> UserProfileLite::banner
            }
    }
}
