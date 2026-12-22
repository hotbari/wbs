package com.company.workforce.api.room

import com.company.workforce.IntegrationTestBase
import com.company.workforce.api.room.dto.CreateBookingRequest
import com.company.workforce.api.room.dto.CreateRoomRequest
import com.company.workforce.domain.employee.EmployeeRepository
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.test.annotation.DirtiesContext
import java.time.Instant

@DirtiesContext(classMode = DirtiesContext.ClassMode.BEFORE_EACH_TEST_METHOD)
class RoomBookingCascadeTest : IntegrationTestBase() {

    @Autowired lateinit var rooms: RoomService
    @Autowired lateinit var bookings: BookingService
    @Autowired lateinit var employeeRepo: EmployeeRepository

    @BeforeEach
    fun setup() {
        cleanDatabase()
    }

    @Test
    fun `deleting booking removes attendees rows`() {
        val host = createEmployee(employeeRepo, email = "h@t.com")
        val a1 = createEmployee(employeeRepo, email = "a1@t.com")
        val a2 = createEmployee(employeeRepo, email = "a2@t.com")
        val roomId = rooms.create(CreateRoomRequest("R", 4)).id
        val booking = bookings.create(CreateBookingRequest(
            roomId = roomId, title = "T",
            startAt = Instant.parse("2026-06-01T05:00:00Z"),
            endAt = Instant.parse("2026-06-01T06:00:00Z"),
            attendeeIds = listOf(a1.id, a2.id)
        ), host.id)

        assertEquals(2L, jdbc.queryForObject(
            "select count(*) from room_booking_attendees where booking_id = ?",
            Long::class.java, booking.id))

        bookings.delete(booking.id, host.id, false)

        assertEquals(0L, jdbc.queryForObject(
            "select count(*) from room_booking_attendees where booking_id = ?",
            Long::class.java, booking.id))
    }
}
