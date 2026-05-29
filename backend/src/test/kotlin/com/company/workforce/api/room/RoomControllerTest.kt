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

@AutoConfigureMockMvc
@DirtiesContext(classMode = DirtiesContext.ClassMode.BEFORE_EACH_TEST_METHOD)
class RoomControllerTest : IntegrationTestBase() {

    @Autowired lateinit var mvc: MockMvc
    @Autowired lateinit var om: ObjectMapper
    @Autowired lateinit var roomRepo: MeetingRoomRepository
    @Autowired lateinit var employeeRepo: EmployeeRepository
    @Autowired lateinit var userRepo: UserRepository
    @Autowired lateinit var passwordEncoder: PasswordEncoder
    @Autowired lateinit var refreshTokenRepo: RefreshTokenRepository
    @Autowired lateinit var taskCommentRepo: TaskCommentRepository
    @Autowired lateinit var projectTaskRepo: ProjectTaskRepository
    @Autowired lateinit var phaseRepo: PhaseRepository
    @Autowired lateinit var projectRepo: ProjectRepository
    @Autowired lateinit var assignmentRepo: ProjectAssignmentRepository
    @Autowired lateinit var employeeSkillRepo: EmployeeSkillRepository

    lateinit var adminToken: String
    lateinit var employeeToken: String

    @BeforeEach
    fun setup() {
        // Clean dependents first to avoid V12/V13 seed-data FK violations
        refreshTokenRepo.deleteAll()
        taskCommentRepo.deleteAll()
        projectTaskRepo.deleteAll()
        phaseRepo.deleteAll()
        assignmentRepo.deleteAll()
        projectRepo.deleteAll()
        employeeSkillRepo.deleteAll()
        roomRepo.deleteAll()
        userRepo.deleteAll()
        employeeRepo.deleteAll()
        val adminEmp = createEmployee(employeeRepo, email = "admin@test.com")
        createUser(userRepo, passwordEncoder, adminEmp.id, email = "admin@test.com", role = UserRole.ADMIN)
        adminToken = login("admin@test.com", "Password1")
        val emp = createEmployee(employeeRepo, email = "emp@test.com")
        createUser(userRepo, passwordEncoder, emp.id, email = "emp@test.com", role = UserRole.EMPLOYEE)
        employeeToken = login("emp@test.com", "Password1")
    }

    @Test
    fun `admin can create room`() {
        mvc.post("/api/rooms") {
            header("Authorization", "Bearer $adminToken")
            contentType = MediaType.APPLICATION_JSON
            content = om.writeValueAsString(mapOf("name" to "Room A", "capacity" to 4, "equipment" to listOf("프로젝터")))
        }.andExpect {
            status { isCreated() }
            jsonPath("$.name") { value("Room A") }
        }
    }

    @Test
    fun `employee cannot create room`() {
        mvc.post("/api/rooms") {
            header("Authorization", "Bearer $employeeToken")
            contentType = MediaType.APPLICATION_JSON
            content = om.writeValueAsString(mapOf("name" to "Room A", "capacity" to 4))
        }.andExpect { status { isForbidden() } }
    }

    @Test
    fun `list excludes soft-deleted by default`() {
        val id = createRoom("A")
        createRoom("B")
        mvc.delete("/api/rooms/$id") { header("Authorization", "Bearer $adminToken") }.andExpect { status { isNoContent() } }
        mvc.get("/api/rooms") { header("Authorization", "Bearer $employeeToken") }
            .andExpect {
                status { isOk() }
                jsonPath("$.length()") { value(1) }
                jsonPath("$[0].name") { value("B") }
            }
    }

    @Test
    fun `active=false includes deactivated (admin only)`() {
        createRoom("A").also { id ->
            mvc.delete("/api/rooms/$id") { header("Authorization", "Bearer $adminToken") }
        }
        mvc.get("/api/rooms?active=false") { header("Authorization", "Bearer $adminToken") }
            .andExpect { status { isOk() }; jsonPath("$.length()") { value(1) } }
    }

    @Test
    fun `patch updates fields`() {
        val id = createRoom("A")
        mvc.patch("/api/rooms/$id") {
            header("Authorization", "Bearer $adminToken")
            contentType = MediaType.APPLICATION_JSON
            content = om.writeValueAsString(mapOf("capacity" to 10))
        }.andExpect { status { isOk() }; jsonPath("$.capacity") { value(10) } }
    }

    @Test
    fun `validation error on missing name`() {
        mvc.post("/api/rooms") {
            header("Authorization", "Bearer $adminToken")
            contentType = MediaType.APPLICATION_JSON
            content = om.writeValueAsString(mapOf("capacity" to 4))
        }.andExpect { status { isBadRequest() } }
    }

    private fun createRoom(name: String): java.util.UUID {
        val resp = mvc.post("/api/rooms") {
            header("Authorization", "Bearer $adminToken")
            contentType = MediaType.APPLICATION_JSON
            content = om.writeValueAsString(mapOf("name" to name, "capacity" to 4))
        }.andReturn().response.contentAsString
        return java.util.UUID.fromString(om.readTree(resp)["id"].asText())
    }

    private fun login(email: String, password: String): String {
        val r = mvc.post("/api/auth/login") {
            contentType = MediaType.APPLICATION_JSON
            content = om.writeValueAsString(mapOf("email" to email, "password" to password))
        }.andReturn().response
        return om.readTree(r.contentAsString)["accessToken"].asText()
    }
}
