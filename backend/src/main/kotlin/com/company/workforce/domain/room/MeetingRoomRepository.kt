package com.company.workforce.domain.room

import org.springframework.data.jpa.repository.JpaRepository
import java.util.UUID

interface MeetingRoomRepository : JpaRepository<MeetingRoom, UUID> {
    fun findByIsActive(isActive: Boolean): List<MeetingRoom>
}
