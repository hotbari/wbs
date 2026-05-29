package com.company.workforce.api.room.dto

import jakarta.validation.constraints.*

data class CreateRoomRequest(
    @field:NotBlank @field:Size(max = 100) val name: String,
    @field:Min(1) val capacity: Int,
    @field:Size(max = 200) val location: String? = null,
    val equipment: List<String> = emptyList()
)
