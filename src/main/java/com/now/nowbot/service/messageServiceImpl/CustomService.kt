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
import com.now.nowbot.throwable.BotException
import com.now.nowbot.throwable.TipsException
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
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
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
        FILE_DIV_PATH = Path.of(fileConfig.bgdir, "user-profile").toAbsolutePath().normalize()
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

    override fun isHandle(event: MessageEvent, messageText: String): Boolean {
        return Instruction.CUSTOM.matcher(messageText).find()
    }

    override fun beforeHandle(event: MessageEvent, messageText: String, data: DataValue<CustomParam>): Boolean {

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
                val removed = deleteItem(UserProfileKey(param.uid, param.type.column))
                val profile =
                    userProfileRepository.findTopById(param.uid)?.takeIf { param.type.profileField.get(it) != null }
                if (profile != null) updateProfile(profile, param.type, null)
                removed || profile != null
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

    private fun lockItem(key: UserProfileKey, replacing: Boolean = false): UserProfileItem? {
        userProfileItemRepository.lockProfile(key.userId)
        // 旧版允许每种类型各有一条申请, 升级后只保留最新的一条.
        val pending = userProfileItemRepository.findPendingReviews(key.userId)
        val keep = if (replacing) key.type else pending.firstOrNull()?.type
        pending.filter { it.type != keep }.forEach(::clearReview)
        return userProfileItemRepository.findByIdOrNull(key)
    }

    private fun clearReview(item: UserProfileItem) {
        item.review = null
        item.lastUpdate = OffsetDateTime.now()
        if (item.path == null) userProfileItemRepository.delete(item)
    }

    private fun deleteItem(key: UserProfileKey): Boolean {
        val item = lockItem(key) ?: return false
        if (item.review != null) updateWait(key.userId, null)
        userProfileItemRepository.delete(item)
        return true
    }

    private fun submit(event: MessageEvent, param: CustomParam, image: ByteArray) {
        val review = CustomReview(
            applicantId = event.sender.contactID,
            sourceGroupId = (event as? GroupMessageEvent)?.group?.contactID,
            sourceBotId = event.bot?.botID,
        )
        val key = UserProfileKey(param.uid, param.type.column)
        transactions.executeWithoutResult {
            val item = lockItem(key, replacing = true) ?: UserProfileItem(key.userId, key.type)
            item.review = review
            item.lastUpdate = OffsetDateTime.now()
            userProfileItemRepository.save(item)
            updateWait(param.uid, image)
        }

        val text = buildString {
            appendLine("$REVIEW_PREFIX ${review.reviewId}")
            appendLine("上传者: ${event.sender.name.orEmpty().lineSequence().first()} (QQ: ${review.applicantId})")
            appendLine("osu! ID: ${param.uid} | 类型: ${param.type}")
            appendLine("申请群: ${review.sourceGroupId ?: "非群聊"}")
            appendLine("Bot 管理员请回复本消息: 通过 或 拒绝 [原因]")
        }
        if (!pushReview(review, text, image)) {
            resolve(key, review.reviewId, false)
            throw TipsException("未能送达审核群, 请稍后重试.")
        }
        event.replyAsync("自定义 ${param.type} 已提交审核, 通过后生效. 再次提交任意类型将替换本次申请.")
    }

    private fun pushReview(review: CustomReview, text: String, image: ByteArray): Boolean {
        val message = MessageChain.builder().addText(text).addImage(image).build()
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
        if (event !is GroupMessageEvent || event.group.contactID !in reviewGroups) return false

        val key: UserProfileKey?
        val review: CustomReview?
        try {
            val id = repliedReviewId(event) ?: return false
            if (!event.isSuperAdmin()) throw TipsException("权限不足, 只有 Bot 管理员可以审核自定义图片.")

            key = userProfileItemRepository.findReviewKey(id)
            review = key?.let { resolve(it, id, approved) }
        } catch (e: Exception) {
            if (e is BotException) throw e
            log.error("自定义: 群 {} 处理审核申请失败", event.group.contactID, e)
            throw TipsException("处理审核申请失败, 请稍后重试.").apply { initCause(e) }
        }
        if (key == null || review == null) {
            event.replyAsync("该申请已被替换, 已处理或已取消.")
            return true
        }

        if (!approved) notifyRejected(review, key.profileType, messageText.removePrefix("拒绝").trim())
        event.replyAsync("${key.userId} 的 ${key.profileType} 申请已${if (approved) "通过" else "拒绝"}.")
        return true
    }

    private fun repliedReviewId(event: GroupMessageEvent): UUID? {
        val replyId = event.replyMessage?.id ?: return null
        val bot = event.bot?.botID?.let { botContainer.robots[it] }
            ?: throw TipsException("当前 Bot 不在线, 无法读取引用消息.")
        val original = bot.getResponseFromStringOrArray(replyId.toInt())
        val text = when (val message = original.message) {
            is String -> message
            is List<*> -> message.filterIsInstance<Map<*, *>>()
                .filter { it["type"] == "text" }
                .joinToString("") { (it["data"] as? Map<*, *>)?.get("text") as? String ?: "" }
            else -> return null
        }
        val header = text.lineSequence().first().trim()
        if (!header.startsWith(REVIEW_PREFIX)) return null

        val groupId = event.group.contactID
        val senderId = original.sender?.userId
        if (original.groupID != null && original.groupID != groupId) {
            throw TipsException("不能跨群审核, 请引用本群的审核消息.")
        }
        if (senderId == null || senderId !in botContainer.robots.keys && !messageCache.isBotSender(groupId, senderId)) {
            throw TipsException("无法确认审核消息来源, 请引用 Bot 发送的原始审核消息.")
        }
        return try {
            UUID.fromString(header.removePrefix(REVIEW_PREFIX).trim())
        } catch (e: IllegalArgumentException) {
            throw TipsException("审核 ID 无效, 请引用完整的审核消息.").apply { initCause(e) }
        }
    }

    private fun resolve(key: UserProfileKey, id: UUID, approved: Boolean): CustomReview? {
        return transactions.execute {
            val item = lockItem(key) ?: return@execute null
            val review = item.review?.takeIf { it.reviewId == id } ?: return@execute null
            if (approved) {
                val wait = waitFile(key.userId)
                review.reviewImage?.let { replaceImage(wait, it) }
                if (!Files.isRegularFile(wait)) throw TipsException("待审图片不存在, 请重新提交.")
                val profile = userProfileRepository.findTopById(key.userId) ?: UserProfileLite().apply {
                    userId = key.userId
                    this.id = key.userId
                }
                item.path = updateProfile(profile, key.profileType, wait)
                item.verify = true
                item.audit = null
            } else {
                updateWait(key.userId, null)
            }
            clearReview(item)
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

    private fun waitFile(uid: Long): Path = FILE_DIV_PATH.resolve("$uid-WAIT.png")

    private fun updateWait(uid: Long, image: ByteArray?) {
        val wait = waitFile(uid)
        val previous = if (Files.isRegularFile(wait)) Files.readAllBytes(wait) else null
        replaceImage(wait, image)
        TransactionSynchronizationManager.registerSynchronization(object : TransactionSynchronization {
            override fun afterCompletion(status: Int) {
                if (status == TransactionSynchronization.STATUS_ROLLED_BACK) replaceImage(wait, previous)
            }
        })
    }

    private fun updateProfile(profile: UserProfileLite, type: UserProfileType, wait: Path?): String? {
        val uid = requireNotNull(profile.id)
        val file = FILE_DIV_PATH.resolve("$uid-$type.png")
        val path = if (wait == null) null else file.toString()
        type.profileField.set(profile, path)
        userProfileRepository.save(profile)
        notifications.publish(PROFILE_CHANGED, uid.toString())

        // 同名覆盖时只在事务内保留回滚所需的旧内容.
        val previous = if (wait != null && Files.isRegularFile(file)) Files.readAllBytes(file) else null
        if (wait != null) Files.move(wait, file, ATOMIC_MOVE, REPLACE_EXISTING)

        TransactionSynchronizationManager.registerSynchronization(object : TransactionSynchronization {
            override fun afterCompletion(status: Int) {
                when (status) {
                    TransactionSynchronization.STATUS_COMMITTED -> {
                        ImageService.evictUserProfileCache(uid)
                        if (wait == null) Files.deleteIfExists(file)
                        deleteLegacyImages(uid, type)
                    }

                    TransactionSynchronization.STATUS_ROLLED_BACK -> if (wait != null) {
                        Files.move(file, wait, ATOMIC_MOVE, REPLACE_EXISTING)
                        if (previous != null) replaceImage(file, previous)
                    }
                }
            }
        })
        return path
    }

    private fun replaceImage(file: Path, image: ByteArray?) {
        if (image == null) {
            Files.deleteIfExists(file)
            return
        }
        Files.createDirectories(file.parent)
        val temp = file.resolveSibling("${file.fileName}.tmp")
        try {
            Files.write(temp, image)
            Files.move(temp, file, ATOMIC_MOVE, REPLACE_EXISTING)
        } finally {
            Files.deleteIfExists(temp)
        }
    }

    private fun deleteLegacyImages(uid: Long, type: UserProfileType) {
        val legacy = Regex("""$uid-[0-9a-f]{8}-(?:[0-9a-f]{4}-){3}[0-9a-f]{12}-$type\.png""")
        try {
            Files.newDirectoryStream(FILE_DIV_PATH) { legacy.matches(it.fileName.toString()) }.use { files ->
                files.forEach { Files.deleteIfExists(it) }
            }
        } catch (e: Exception) {
            log.warn("自定义: 清理 {} 的旧 {} 图片失败", uid, type, e)
        }
    }

    /**
     * 删除某类型的自定义配置
     */
    fun removeProfileItem(userId: Long, type: UserProfileType) {
        transactions.executeWithoutResult { deleteItem(UserProfileKey(userId, type.column)) }
    }

    /**
     * 删除所有的自定义配置
     */
    fun removeAllProfileItem(userId: Long) {
        transactions.executeWithoutResult {
            userProfileItemRepository.lockProfile(userId)
            updateWait(userId, null)
            userProfileItemRepository.deleteAllByUserId(userId)
        }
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
        private const val REVIEW_PREFIX = "CUSTOM 审核 ID:"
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
