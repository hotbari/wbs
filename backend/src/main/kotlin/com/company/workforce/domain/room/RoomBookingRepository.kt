package com.company.workforce.domain.room

import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.query.Param
import java.time.Instant
import java.util.UUID

interface RoomBookingRepository : JpaRepository<RoomBooking, UUID> {

    @Query("""
        select distinct b from RoomBooking b
        join fetch b.room
        join fetch b.host
        left join fetch b.attendees
        where b.startAt < :end and b.endAt > :start
          and (:roomId is null or b.room.id = :roomId)
        order by b.startAt asc
    """)
    fun findOverlappingRange(
        @Param("start") start: Instant,
        @Param("end") end: Instant,
        @Param("roomId") roomId: UUID?
    ): List<RoomBooking>

    @Query("""
        select distinct b from RoomBooking b
        join fetch b.room
        join fetch b.host
        left join fetch b.attendees
        where b.startAt < :end and b.endAt > :start
          and (b.host.id = :employeeId
               or exists (select 1 from b.attendees att where att.id = :employeeId))
        order by b.startAt asc
    """)
    fun findMineInRange(
        @Param("employeeId") employeeId: UUID,
        @Param("start") start: Instant,
        @Param("end") end: Instant
    ): List<RoomBooking>
}
