package com.company.workforce.api.room

import com.company.workforce.api.common.NotFoundException
import com.company.workforce.api.room.dto.*
import com.company.workforce.domain.room.MeetingRoom
import com.company.workforce.domain.room.MeetingRoomRepository
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Instant
import java.util.UUID

@Service
class RoomService(private val rooms: MeetingRoomRepository) {

    @Transactional(readOnly = true)
    fun list(activeOnly: Boolean = true): List<RoomResponse> =
        (if (activeOnly) rooms.findByIsActive(true) else rooms.findAll())
            .map(RoomResponse::from)

    @Transactional(readOnly = true)
    fun get(id: UUID): RoomResponse =
        RoomResponse.from(rooms.findById(id).orElseThrow { NotFoundException("Room not found") })

    @Transactional
    fun create(req: CreateRoomRequest): RoomResponse {
        val room = MeetingRoom(
            name = req.name, capacity = req.capacity,
            location = req.location, equipment = req.equipment
        )
        return RoomResponse.from(rooms.save(room))
    }

    @Transactional
    fun update(id: UUID, req: UpdateRoomRequest): RoomResponse {
        val room = rooms.findById(id).orElseThrow { NotFoundException("Room not found") }
        req.name?.let { room.name = it }
        req.capacity?.let { room.capacity = it }
        req.location?.let { room.location = it }
        req.equipment?.let { room.equipment = it }
        req.isActive?.let { room.isActive = it }
        room.updatedAt = Instant.now()
        return RoomResponse.from(rooms.save(room))
    }

    @Transactional
    fun delete(id: UUID) {
        val room = rooms.findById(id).orElseThrow { NotFoundException("Room not found") }
        room.isActive = false
        room.updatedAt = Instant.now()
        rooms.save(room)
    }
}
