package com.company.workforce.api.room

import com.company.workforce.IntegrationTestBase
import com.company.workforce.api.room.dto.CreateBookingRequest
import com.company.workforce.api.room.dto.CreateRoomRequest
import com.company.workforce.domain.allocation.ProjectAssignmentRepository
import com.company.workforce.domain.auth.RefreshTokenRepository
import com.company.workforce.domain.employee.EmployeeRepository
import com.company.workforce.domain.project.PhaseRepository
import com.company.workforce.domain.project.ProjectRepository
import com.company.workforce.domain.project.ProjectTaskRepository
import com.company.workforce.domain.project.TaskCommentRepository
import com.company.workforce.domain.room.MeetingRoomRepository
import com.company.workforce.domain.room.RoomBookingRepository
import com.company.workforce.domain.skill.EmployeeSkillRepository
import com.company.workforce.domain.user.UserRepository
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.security.crypto.password.PasswordEncoder
import org.springframework.test.annotation.DirtiesContext
import java.time.Instant

@DirtiesContext(classMode = DirtiesContext.ClassMode.BEFORE_EACH_TEST_METHOD)
class RoomBookingCascadeTest : IntegrationTestBase() {

    @Autowired lateinit var rooms: RoomService
    @Autowired lateinit var bookings: BookingService
    @Autowired lateinit var bookingRepo: RoomBookingRepository
    @Autowired lateinit var roomRepo: MeetingRoomRepository
    @Autowired lateinit var employeeRepo: EmployeeRepository
    @Autowired lateinit var userRepo: UserRepository
    @Autowired lateinit var refreshTokenRepo: RefreshTokenRepository
    @Autowired lateinit var passwordEncoder: PasswordEncoder
    @Autowired lateinit var jdbc: JdbcTemplate
    @Autowired lateinit var taskCommentRepo: TaskCommentRepository
    @Autowired lateinit var projectTaskRepo: ProjectTaskRepository
    @Autowired lateinit var phaseRepo: PhaseRepository
    @Autowired lateinit var assignmentRepo: ProjectAssignmentRepository
    @Autowired lateinit var projectRepo: ProjectRepository
    @Autowired lateinit var employeeSkillRepo: EmployeeSkillRepository

    @BeforeEach
    fun setup() {
        refreshTokenRepo.deleteAll(); taskCommentRepo.deleteAll(); projectTaskRepo.deleteAll()
        phaseRepo.deleteAll(); assignmentRepo.deleteAll(); projectRepo.deleteAll()
        employeeSkillRepo.deleteAll(); bookingRepo.deleteAll(); roomRepo.deleteAll()
        userRepo.deleteAll(); employeeRepo.deleteAll()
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
