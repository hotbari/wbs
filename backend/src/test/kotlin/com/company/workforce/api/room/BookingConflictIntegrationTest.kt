package com.company.workforce.api.room

import com.company.workforce.IntegrationTestBase
import com.company.workforce.api.common.ConflictException
import com.company.workforce.api.room.dto.CreateBookingRequest
import com.company.workforce.api.room.dto.CreateRoomRequest
import com.company.workforce.domain.auth.RefreshTokenRepository
import com.company.workforce.domain.employee.EmployeeRepository
import com.company.workforce.domain.project.*
import com.company.workforce.domain.allocation.ProjectAssignmentRepository
import com.company.workforce.domain.skill.EmployeeSkillRepository
import com.company.workforce.domain.room.MeetingRoomRepository
import com.company.workforce.domain.room.RoomBookingRepository
import com.company.workforce.domain.user.UserRepository
import com.company.workforce.domain.user.UserRole
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.security.crypto.password.PasswordEncoder
import org.springframework.test.annotation.DirtiesContext
import java.time.Instant
import java.util.UUID

@DirtiesContext(classMode = DirtiesContext.ClassMode.BEFORE_EACH_TEST_METHOD)
class BookingConflictIntegrationTest : IntegrationTestBase() {

    @Autowired lateinit var rooms: RoomService
    @Autowired lateinit var bookings: BookingService
    @Autowired lateinit var bookingRepo: RoomBookingRepository
    @Autowired lateinit var roomRepo: MeetingRoomRepository
    @Autowired lateinit var employeeRepo: EmployeeRepository
    @Autowired lateinit var userRepo: UserRepository
    @Autowired lateinit var passwordEncoder: PasswordEncoder
    @Autowired lateinit var refreshTokenRepo: RefreshTokenRepository
    @Autowired lateinit var taskCommentRepo: TaskCommentRepository
    @Autowired lateinit var projectTaskRepo: ProjectTaskRepository
    @Autowired lateinit var phaseRepo: PhaseRepository
    @Autowired lateinit var assignmentRepo: ProjectAssignmentRepository
    @Autowired lateinit var projectRepo: ProjectRepository
    @Autowired lateinit var employeeSkillRepo: EmployeeSkillRepository

    lateinit var roomA: UUID
    lateinit var roomB: UUID
    lateinit var hostId: UUID

    @BeforeEach
    fun setup() {
        refreshTokenRepo.deleteAll(); taskCommentRepo.deleteAll(); projectTaskRepo.deleteAll()
        phaseRepo.deleteAll(); assignmentRepo.deleteAll(); projectRepo.deleteAll()
        employeeSkillRepo.deleteAll(); bookingRepo.deleteAll(); roomRepo.deleteAll()
        userRepo.deleteAll(); employeeRepo.deleteAll()

        val host = createEmployee(employeeRepo, email = "host@test.com")
        createUser(userRepo, passwordEncoder, host.id, email = "host@test.com", role = UserRole.EMPLOYEE)
        hostId = host.id
        roomA = rooms.create(CreateRoomRequest("A", 4)).id
        roomB = rooms.create(CreateRoomRequest("B", 4)).id
    }

    private fun req(roomId: UUID, start: String, end: String) = CreateBookingRequest(
        roomId = roomId, title = "T",
        startAt = Instant.parse(start), endAt = Instant.parse(end)
    )

    @Test
    fun `same room overlapping times - second create throws Conflict`() {
        bookings.create(req(roomA, "2026-06-01T05:00:00Z", "2026-06-01T06:00:00Z"), hostId)
        assertThrows<ConflictException> {
            bookings.create(req(roomA, "2026-06-01T05:30:00Z", "2026-06-01T06:30:00Z"), hostId)
        }
    }

    @Test
    fun `same room back-to-back - both succeed (half-open interval)`() {
        bookings.create(req(roomA, "2026-06-01T05:00:00Z", "2026-06-01T06:00:00Z"), hostId)
        bookings.create(req(roomA, "2026-06-01T06:00:00Z", "2026-06-01T07:00:00Z"), hostId)
        assertEquals(2, bookingRepo.count())
    }

    @Test
    fun `same room disjoint times - both succeed`() {
        bookings.create(req(roomA, "2026-06-01T05:00:00Z", "2026-06-01T06:00:00Z"), hostId)
        bookings.create(req(roomA, "2026-06-01T07:00:00Z", "2026-06-01T08:00:00Z"), hostId)
        assertEquals(2, bookingRepo.count())
    }

    @Test
    fun `different rooms same time - both succeed`() {
        bookings.create(req(roomA, "2026-06-01T05:00:00Z", "2026-06-01T06:00:00Z"), hostId)
        bookings.create(req(roomB, "2026-06-01T05:00:00Z", "2026-06-01T06:00:00Z"), hostId)
        assertEquals(2, bookingRepo.count())
    }

    @Test
    fun `end before start - IllegalArgumentException`() {
        assertThrows<IllegalArgumentException> {
            bookings.create(req(roomA, "2026-06-01T06:00:00Z", "2026-06-01T05:00:00Z"), hostId)
        }
    }

    @Test
    fun `inactive room - IllegalArgumentException`() {
        rooms.delete(roomA)
        assertThrows<IllegalArgumentException> {
            bookings.create(req(roomA, "2026-06-01T05:00:00Z", "2026-06-01T06:00:00Z"), hostId)
        }
    }

    @Test
    fun `unknown attendee - IllegalArgumentException`() {
        val req = req(roomA, "2026-06-01T05:00:00Z", "2026-06-01T06:00:00Z")
            .copy(attendeeIds = listOf(UUID.randomUUID()))
        assertThrows<IllegalArgumentException> { bookings.create(req, hostId) }
    }

    @Test
    fun `update into a conflicting range - 409`() {
        val first = bookings.create(req(roomA, "2026-06-01T05:00:00Z", "2026-06-01T06:00:00Z"), hostId)
        bookings.create(req(roomA, "2026-06-01T07:00:00Z", "2026-06-01T08:00:00Z"), hostId)
        assertThrows<ConflictException> {
            bookings.update(
                first.id,
                com.company.workforce.api.room.dto.UpdateBookingRequest(
                    startAt = Instant.parse("2026-06-01T07:30:00Z"),
                    endAt = Instant.parse("2026-06-01T08:30:00Z")
                ),
                hostId, false
            )
        }
    }

    @Test
    fun `non-host non-admin cannot update`() {
        val first = bookings.create(req(roomA, "2026-06-01T05:00:00Z", "2026-06-01T06:00:00Z"), hostId)
        val other = createEmployee(employeeRepo, email = "other@test.com").id
        assertThrows<com.company.workforce.api.common.ForbiddenException> {
            bookings.update(
                first.id,
                com.company.workforce.api.room.dto.UpdateBookingRequest(title = "x"),
                other, false
            )
        }
    }

    @Test
    fun `admin can update other people's booking`() {
        val first = bookings.create(req(roomA, "2026-06-01T05:00:00Z", "2026-06-01T06:00:00Z"), hostId)
        val other = createEmployee(employeeRepo, email = "admin2@test.com").id
        val updated = bookings.update(
            first.id,
            com.company.workforce.api.room.dto.UpdateBookingRequest(title = "edited"),
            other, true
        )
        assertEquals("edited", updated.title)
    }
}
