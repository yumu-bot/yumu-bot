package com.now.nowbot.entity

import jakarta.persistence.*
import org.hibernate.annotations.JdbcTypeCode
import org.hibernate.type.SqlTypes
import java.time.OffsetDateTime

@Entity
@Table(name = "osu_bounty", indexes = [Index(name = "idx_bounty_group_expiry", columnList = "group_id, expires_at")])
class Bounty(
    @Column(name = "group_id", nullable = false) var groupID: Long,
    @Column(name = "creator_qq", nullable = false) var creatorQQ: Long,
    @Column(name = "beatmap_id", nullable = false) var beatmapID: Long,
    @Column(nullable = false, columnDefinition = "text") var title: String,
    @Column(columnDefinition = "text") var reward: String?,
    @Column(nullable = false, columnDefinition = "text") var expression: String,
    @Column(
        name = "compiled_expression",
        nullable = false,
        columnDefinition = "bytea"
    ) var compiledExpression: ByteArray,
    @Column(name = "max_winners") var maxWinners: Int?,
    @Column(name = "created_at", nullable = false) var createdAt: OffsetDateTime,
    @Column(name = "expires_at", nullable = false) var expiresAt: OffsetDateTime,
    @Column(name = "cancelled_at") var cancelledAt: OffsetDateTime? = null,
    @Column(name = "winner_count", nullable = false) var winnerCount: Int = 0,
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY) var id: Long = 0,
)

@Entity
@Table(
    name = "osu_bounty_completion",
    uniqueConstraints = [UniqueConstraint(columnNames = ["bounty_id", "score_id"])],
    indexes = [
        Index(name = "idx_bounty_completion_qq", columnList = "qq, bounty_id"),
        Index(name = "idx_bounty_completion_user", columnList = "bounty_id, user_id"),
        Index(name = "idx_bounty_completion_time", columnList = "bounty_id, score_time, id"),
    ]
)
class BountyCompletion(
    @ManyToOne(fetch = FetchType.LAZY, optional = false) @JoinColumn(name = "bounty_id") var bounty: Bounty,
    @Column(nullable = false) var qq: Long,
    @Column(name = "user_id", nullable = false) var userID: Long,
    @Column(nullable = false) var username: String,
    @Column(name = "score_id", nullable = false) var scoreID: Long,
    @Column(name = "score_time", nullable = false) var scoreTime: OffsetDateTime,
    @Column(name = "submitted_at", nullable = false) var submittedAt: OffsetDateTime,
    @JdbcTypeCode(SqlTypes.JSON) @Column(name = "score_snapshot", nullable = false, columnDefinition = "jsonb")
    var scoreSnapshot: String,
    @Column(name = "kicked_at") var kickedAt: OffsetDateTime? = null,
    @Column(name = "qq_banned", nullable = false) var qqBanned: Boolean = false,
    @Id @GeneratedValue(strategy = GenerationType.IDENTITY) var id: Long = 0,
)
