package com.company.workforce.domain.room

import jakarta.persistence.*
import org.hibernate.annotations.JdbcTypeCode
import org.hibernate.type.SqlTypes
import java.time.Instant
import java.util.UUID

@Entity
@Table(name = "meeting_rooms")
class MeetingRoom(
    @Id val id: UUID = UUID.randomUUID(),
    var name: String,
    var capacity: Int,
    var location: String? = null,
    @JdbcTypeCode(SqlTypes.ARRAY)
    @Column(columnDefinition = "text[]")
    var equipment: List<String> = emptyList(),
    var isActive: Boolean = true,
    val createdAt: Instant = Instant.now(),
    var updatedAt: Instant = Instant.now()
)
