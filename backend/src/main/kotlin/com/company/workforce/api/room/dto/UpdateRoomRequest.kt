package com.company.workforce.api.room.dto

import jakarta.validation.constraints.*

data class UpdateRoomRequest(
    @field:Size(max = 100) val name: String? = null,
    @field:Min(1) val capacity: Int? = null,
    @field:Size(max = 200) val location: String? = null,
    val equipment: List<String>? = null,
    val isActive: Boolean? = null
)
