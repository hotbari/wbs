package com.company.workforce.api.room.dto

import jakarta.validation.constraints.Size
import java.time.Instant
import java.util.UUID

data class UpdateBookingRequest(
    val roomId: UUID? = null,
    @field:Size(max = 200) val title: String? = null,
    val memo: String? = null,
    val startAt: Instant? = null,
    val endAt: Instant? = null,
    val attendeeIds: List<UUID>? = null
)
