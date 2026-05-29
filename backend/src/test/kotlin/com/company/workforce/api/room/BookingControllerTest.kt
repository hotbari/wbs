package com.company.workforce.api.room

import com.company.workforce.IntegrationTestBase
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
import com.company.workforce.domain.user.UserRole
import com.fasterxml.jackson.databind.ObjectMapper
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc
import org.springframework.http.MediaType
import org.springframework.security.crypto.password.PasswordEncoder
import org.springframework.test.annotation.DirtiesContext
import org.springframework.test.web.servlet.*
import java.util.UUID

@AutoConfigureMockMvc
@DirtiesContext(classMode = DirtiesContext.ClassMode.BEFORE_EACH_TEST_METHOD)
class BookingControllerTest : IntegrationTestBase() {

    @Autowired lateinit var mvc: MockMvc
    @Autowired lateinit var om: ObjectMapper
    @Autowired lateinit var roomRepo: MeetingRoomRepository
    @Autowired lateinit var bookingRepo: RoomBookingRepository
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

    lateinit var adminToken: String
    lateinit var hostToken: String
    lateinit var otherToken: String
    lateinit var roomId: UUID
    lateinit var hostEmployeeId: UUID

    @BeforeEach
    fun setup() {
        refreshTokenRepo.deleteAll(); taskCommentRepo.deleteAll(); projectTaskRepo.deleteAll()
        phaseRepo.deleteAll(); assignmentRepo.deleteAll(); projectRepo.deleteAll()
        employeeSkillRepo.deleteAll(); bookingRepo.deleteAll(); roomRepo.deleteAll()
        userRepo.deleteAll(); employeeRepo.deleteAll()

        val adminEmp = createEmployee(employeeRepo, email = "admin@test.com")
        createUser(userRepo, passwordEncoder, adminEmp.id, email = "admin@test.com", role = UserRole.ADMIN)
        adminToken = login("admin@test.com")

        val hostEmp = createEmployee(employeeRepo, email = "host@test.com")
        hostEmployeeId = hostEmp.id
        createUser(userRepo, passwordEncoder, hostEmp.id, email = "host@test.com", role = UserRole.EMPLOYEE)
        hostToken = login("host@test.com")

        val otherEmp = createEmployee(employeeRepo, email = "other@test.com")
        createUser(userRepo, passwordEncoder, otherEmp.id, email = "other@test.com", role = UserRole.EMPLOYEE)
        otherToken = login("other@test.com")

        val r = mvc.post("/api/rooms") {
            header("Authorization", "Bearer $adminToken")
            contentType = MediaType.APPLICATION_JSON
            content = om.writeValueAsString(mapOf("name" to "R", "capacity" to 4))
        }.andReturn().response.contentAsString
        roomId = UUID.fromString(om.readTree(r)["id"].asText())
    }

    @Test
    fun `authenticated user creates booking`() {
        post("/api/bookings", hostToken, mapOf(
            "roomId" to roomId, "title" to "T",
            "startAt" to "2026-06-01T05:00:00Z", "endAt" to "2026-06-01T06:00:00Z"
        )).andExpect {
            status { isCreated() }
            jsonPath("$.host.id") { value(hostEmployeeId.toString()) }
        }
    }

    @Test
    fun `range query returns embedded room and host`() {
        createBooking(hostToken, "2026-06-01T05:00:00Z", "2026-06-01T06:00:00Z")
        mvc.get("/api/bookings?start=2026-06-01T00:00:00Z&end=2026-06-02T00:00:00Z") {
            header("Authorization", "Bearer $hostToken")
        }.andExpect {
            status { isOk() }
            jsonPath("$.length()") { value(1) }
            jsonPath("$[0].room.name") { value("R") }
            jsonPath("$[0].host.fullName") { value("Test User") }
        }
    }

    @Test
    fun `conflict returns 409`() {
        createBooking(hostToken, "2026-06-01T05:00:00Z", "2026-06-01T06:00:00Z")
        post("/api/bookings", otherToken, mapOf(
            "roomId" to roomId, "title" to "T2",
            "startAt" to "2026-06-01T05:30:00Z", "endAt" to "2026-06-01T06:30:00Z"
        )).andExpect {
            status { isConflict() }
            jsonPath("$.message") { value("해당 시간에 이미 다른 예약이 있어요") }
        }
    }

    @Test
    fun `non-host non-admin cannot delete`() {
        val id = createBooking(hostToken, "2026-06-01T05:00:00Z", "2026-06-01T06:00:00Z")
        mvc.delete("/api/bookings/$id") { header("Authorization", "Bearer $otherToken") }
            .andExpect { status { isForbidden() } }
    }

    @Test
    fun `host can delete own booking`() {
        val id = createBooking(hostToken, "2026-06-01T05:00:00Z", "2026-06-01T06:00:00Z")
        mvc.delete("/api/bookings/$id") { header("Authorization", "Bearer $hostToken") }
            .andExpect { status { isNoContent() } }
    }

    @Test
    fun `admin can delete other booking`() {
        val id = createBooking(hostToken, "2026-06-01T05:00:00Z", "2026-06-01T06:00:00Z")
        mvc.delete("/api/bookings/$id") { header("Authorization", "Bearer $adminToken") }
            .andExpect { status { isNoContent() } }
    }

    @Test
    fun `end before start returns 400`() {
        post("/api/bookings", hostToken, mapOf(
            "roomId" to roomId, "title" to "T",
            "startAt" to "2026-06-01T07:00:00Z", "endAt" to "2026-06-01T06:00:00Z"
        )).andExpect { status { isBadRequest() } }
    }

    private fun createBooking(token: String, start: String, end: String): UUID {
        val resp = post("/api/bookings", token, mapOf(
            "roomId" to roomId, "title" to "T",
            "startAt" to start, "endAt" to end
        )).andReturn().response.contentAsString
        return UUID.fromString(om.readTree(resp)["id"].asText())
    }

    private fun post(path: String, token: String, body: Map<String, Any?>) = mvc.post(path) {
        header("Authorization", "Bearer $token")
        contentType = MediaType.APPLICATION_JSON
        content = om.writeValueAsString(body)
    }

    private fun login(email: String): String {
        val r = mvc.post("/api/auth/login") {
            contentType = MediaType.APPLICATION_JSON
            content = om.writeValueAsString(mapOf("email" to email, "password" to "Password1"))
        }.andReturn().response
        return om.readTree(r.contentAsString)["accessToken"].asText()
    }
}
