package com.now.nowbot.entity

import jakarta.persistence.*

@Entity
@Table(
    name = "captcha", indexes = [
        Index(name = "idx_captcha_user_used", columnList = "user_id, used"),
        Index(name = "idx_captcha_expires", columnList = "expires_at")
    ]
)
class Captcha(
    @Id @Column(length = 6) var code: String = "",
    @Column(name = "user_id", nullable = false) var userID: Long = 0,
    @Column(nullable = false) var used: Boolean = false,
    @Column(name = "expires_at", nullable = false) var expiresAt: Long = 0
)
