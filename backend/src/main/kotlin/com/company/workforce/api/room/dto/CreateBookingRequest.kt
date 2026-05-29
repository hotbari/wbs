package com.company.workforce.api.room.dto

import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.NotNull
import jakarta.validation.constraints.Size
import java.time.Instant
import java.util.UUID

data class CreateBookingRequest(
    @field:NotNull val roomId: UUID,
    @field:NotBlank @field:Size(max = 200) val title: String,
    val memo: String? = null,
    @field:NotNull val startAt: Instant,
    @field:NotNull val endAt: Instant,
    val attendeeIds: List<UUID> = emptyList()
)
