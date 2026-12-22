package com.company.workforce.api.auth

import com.company.workforce.IntegrationTestBase
import com.company.workforce.domain.employee.EmployeeRepository
import com.company.workforce.domain.user.UserRepository
import com.fasterxml.jackson.databind.ObjectMapper
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc
import org.springframework.http.MediaType
import org.springframework.security.crypto.password.PasswordEncoder
import org.springframework.test.annotation.DirtiesContext
import org.springframework.test.web.servlet.MockMvc
import jakarta.servlet.http.Cookie
import org.springframework.test.web.servlet.post

@AutoConfigureMockMvc
@DirtiesContext(classMode = DirtiesContext.ClassMode.BEFORE_EACH_TEST_METHOD)
class AuthControllerTest : IntegrationTestBase() {

    @Autowired lateinit var mvc: MockMvc
    @Autowired lateinit var objectMapper: ObjectMapper
    @Autowired lateinit var userRepository: UserRepository
    @Autowired lateinit var employeeRepository: EmployeeRepository
    @Autowired lateinit var passwordEncoder: PasswordEncoder

    @BeforeEach
    fun setup() {
        cleanDatabase()
        val emp = createEmployee(employeeRepository, email = "alice@test.com", fullName = "Alice")
        createUser(userRepository, passwordEncoder, emp.id, email = "alice@test.com", password = "Password1")
    }

    @Test
    fun `login with valid credentials returns access token and sets refresh cookie`() {
        val resp = mvc.post("/api/auth/login") {
            contentType = MediaType.APPLICATION_JSON
            content = objectMapper.writeValueAsString(
                mapOf("email" to "alice@test.com", "password" to "Password1")
            )
        }.andExpect { status { isOk() } }
         .andReturn().response

        val body = objectMapper.readTree(resp.contentAsString)
        assertThat(body["accessToken"].asText()).isNotBlank()
        assertThat(resp.getCookie("refreshToken")).isNotNull()
    }

    @Test
    fun `login with wrong password returns 401`() {
        mvc.post("/api/auth/login") {
            contentType = MediaType.APPLICATION_JSON
            content = objectMapper.writeValueAsString(
                mapOf("email" to "alice@test.com", "password" to "wrong")
            )
        }.andExpect { status { isUnauthorized() } }
    }

    private fun login(password: String = "Password1"): Cookie {
        val resp = mvc.post("/api/auth/login") {
            contentType = MediaType.APPLICATION_JSON
            content = objectMapper.writeValueAsString(
                mapOf("email" to "alice@test.com", "password" to password)
            )
        }.andExpect { status { isOk() } }.andReturn().response
        return resp.getCookie("refreshToken")!!
    }

    private fun refresh(cookie: Cookie) =
        mvc.post("/api/auth/refresh") { cookie(cookie) }.andReturn().response

    @Test
    fun `refresh returns a new refresh cookie so a second refresh also succeeds`() {
        val first = login()

        val firstResp = refresh(first)
        assertThat(firstResp.status).isEqualTo(200)
        // 회전된 토큰을 클라이언트에게 돌려줘야 다음 재발급이 가능하다.
        val rotated = firstResp.getCookie("refreshToken")
        assertThat(rotated).isNotNull()
        assertThat(rotated!!.value).isNotBlank().isNotEqualTo(first.value)

        val secondResp = refresh(rotated)
        assertThat(secondResp.status).isEqualTo(200)
        assertThat(objectMapper.readTree(secondResp.contentAsString)["accessToken"].asText()).isNotBlank()
    }

    @Test
    fun `reusing an already rotated refresh token revokes the whole family`() {
        val first = login()
        val rotated = refresh(first).getCookie("refreshToken")!!

        // 이미 회전된 토큰이 다시 쓰였다 — 사본이 존재한다는 뜻이므로 탈취로 본다.
        assertThat(refresh(first).status).isEqualTo(401)

        // 그 계정의 리프레시 토큰 계열 전체가 무효화된다.
        assertThat(refresh(rotated).status).isEqualTo(401)
    }

    @Test
    fun `unknown refresh token returns 401`() {
        login()
        assertThat(refresh(Cookie("refreshToken", "deadbeef.not-a-real-token")).status).isEqualTo(401)
        assertThat(refresh(Cookie("refreshToken", "no-separator")).status).isEqualTo(401)
    }
}
