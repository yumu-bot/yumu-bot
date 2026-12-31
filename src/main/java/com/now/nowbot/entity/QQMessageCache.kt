package com.now.nowbot.entity

import jakarta.persistence.*
import org.hibernate.annotations.JdbcTypeCode
import org.hibernate.type.SqlTypes

@Entity
@Table(
    name = "qq_message_cache",
    uniqueConstraints = [UniqueConstraint(
        name = "uq_qq_message_cache_message",
        columnNames = ["group_id", "message_id", "sender_id", "bot_id"]
    )],
    indexes = [
        Index(name = "idx_qq_message_group_order", columnList = "group_id, is_bot, id"),
        Index(name = "idx_qq_message_sender", columnList = "group_id, sender_id, is_bot"),
        Index(name = "idx_qq_message_expires", columnList = "expires_at")
    ]
)
class QQMessageCache(
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY)
    var id: Long? = null,
    @Column(name = "group_id", nullable = false)
    var groupID: Long = 0,
    @Column(name = "message_id", nullable = false)
    var messageID: Long = 0,
    @Column(name = "sender_id", nullable = false)
    var senderID: Long = 0,
    @Column(name = "bot_id", nullable = false)
    var botID: Long = 0,
    @Column(name = "is_bot", nullable = false)
    var isBot: Boolean = false,
    @Column(name = "message_time", nullable = false)
    var messageTime: Long = 0,
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(columnDefinition = "jsonb")
    var payload: String? = null,
    @Column(name = "expires_at", nullable = false)
    var expiresAt: Long = 0
)
