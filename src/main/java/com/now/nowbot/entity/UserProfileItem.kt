package com.now.nowbot.entity

import com.fasterxml.jackson.annotation.JsonIgnore
import jakarta.persistence.*
import org.hibernate.annotations.JdbcTypeCode
import org.hibernate.type.SqlTypes
import java.io.Serializable
import java.time.OffsetDateTime
import java.util.*

@Entity
@IdClass(UserProfileKey::class)
class UserProfileItem(
    @Id
    var userId: Long,

    @Id
    @Column(name = "type", columnDefinition = "TEXT")
    var type: String,

    @Column(name = "path", columnDefinition = "TEXT")
    var path: String? = null,

    var verify:Boolean = false,

    @Column(name = "audit", columnDefinition = "TEXT")
    var audit:String? = null,

    var lastUpdate: OffsetDateTime = OffsetDateTime.now(),

    @Embedded
    @get:JsonIgnore
    var review: CustomReview? = null,
)

@Embeddable
class CustomReview(
    var applicantId: Long?,
    var sourceGroupId: Long?,
    var sourceBotId: Long?,

    @JdbcTypeCode(SqlTypes.VARBINARY)
    var reviewImage: ByteArray,

    @Column(unique = true)
    var reviewId: UUID = UUID.randomUUID(),
)


data class UserProfileKey(
    var userId: Long,
    var type: String,
) : Serializable {
    constructor() : this(0, "")
}
