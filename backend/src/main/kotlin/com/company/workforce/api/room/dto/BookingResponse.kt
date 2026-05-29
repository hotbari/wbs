package com.company.workforce.api.room.dto

import com.company.workforce.domain.room.RoomBooking
import java.time.Instant
import java.util.UUID

data class BookingResponse(
    val id: UUID,
    val title: String,
    val memo: String?,
    val startAt: Instant,
    val endAt: Instant,
    val room: RoomBrief,
    val host: PersonBrief,
    val attendees: List<PersonBrief>
) {
    data class RoomBrief(val id: UUID, val name: String)
    data class PersonBrief(val id: UUID, val fullName: String)

    companion object {
        fun from(b: RoomBooking) = BookingResponse(
            id = b.id, title = b.title, memo = b.memo,
            startAt = b.startAt, endAt = b.endAt,
            room = RoomBrief(b.room.id, b.room.name),
            host = PersonBrief(b.host.id, b.host.fullName),
            attendees = b.attendees
                .sortedBy { it.fullName }
                .map { PersonBrief(it.id, it.fullName) }
        )
    }
}
