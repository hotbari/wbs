package com.company.workforce.domain.room

import com.company.workforce.domain.employee.Employee
import jakarta.persistence.*
import java.time.Instant
import java.util.UUID

@Entity
@Table(name = "room_bookings")
class RoomBooking(
    @Id val id: UUID = UUID.randomUUID(),

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "room_id", nullable = false)
    var room: MeetingRoom,

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "host_id", nullable = false)
    var host: Employee,

    var title: String,
    var memo: String? = null,
    var startAt: Instant,
    var endAt: Instant,

    @ManyToMany(fetch = FetchType.LAZY)
    @JoinTable(
        name = "room_booking_attendees",
        joinColumns = [JoinColumn(name = "booking_id")],
        inverseJoinColumns = [JoinColumn(name = "employee_id")]
    )
    var attendees: MutableSet<Employee> = mutableSetOf(),

    val createdAt: Instant = Instant.now(),
    var updatedAt: Instant = Instant.now()
)
