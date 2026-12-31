package com.now.nowbot.entity

import jakarta.persistence.*

@Entity
@Table(name = "message_dedup", indexes = [Index(name = "idx_message_dedup_expires", columnList = "expires_at")])
class MessageDedup(
    @Id
    @Column(name = "message_key")
    var messageKey: String,

    @Column(name = "bot_id")
    var botID: Long?,

    @Column(name = "created_at", nullable = false)
    var createdAt: Long,

    @Column(name = "expires_at", nullable = false)
    var expiresAt: Long,
)
