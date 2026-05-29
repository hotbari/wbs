package com.company.workforce.api.room.dto

import com.company.workforce.domain.room.MeetingRoom
import java.util.UUID

data class RoomResponse(
    val id: UUID,
    val name: String,
    val capacity: Int,
    val location: String?,
    val equipment: List<String>,
    val isActive: Boolean
) {
    companion object {
        fun from(r: MeetingRoom) = RoomResponse(r.id, r.name, r.capacity, r.location, r.equipment, r.isActive)
    }
}
