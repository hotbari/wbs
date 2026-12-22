package com.company.workforce.domain.auth

import jakarta.persistence.*
import java.time.Instant
import java.util.UUID

@Entity
@Table(name = "refresh_tokens")
class RefreshToken(
    @Id val id: UUID = UUID.randomUUID(),
    val userId: UUID,
    /** 평문. 이 값으로 한 행만 찾는다. */
    val selector: String,
    /** secret 부분의 bcrypt 해시. 검증은 이 값으로 한다. */
    var tokenHash: String,
    val expiresAt: Instant,
    var revoked: Boolean = false,
    val createdAt: Instant = Instant.now()
)
