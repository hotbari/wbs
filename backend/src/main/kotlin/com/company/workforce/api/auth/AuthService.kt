package com.company.workforce.api.auth

import com.company.workforce.api.auth.dto.LoginRequest
import com.company.workforce.api.auth.dto.LoginResponse
import com.company.workforce.api.auth.dto.UserDto
import com.company.workforce.api.common.ForbiddenException
import com.company.workforce.api.common.UnauthorizedException
import com.company.workforce.config.JwtConfig
import com.company.workforce.domain.auth.RefreshToken
import com.company.workforce.domain.auth.RefreshTokenRepository
import com.company.workforce.domain.user.UserRepository
import com.company.workforce.security.JwtTokenProvider
import org.springframework.security.crypto.password.PasswordEncoder
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.security.SecureRandom
import java.time.Instant
import java.time.temporal.ChronoUnit
import java.util.UUID

@Service
@Transactional
class AuthService(
    private val userRepository: UserRepository,
    private val refreshTokenRepository: RefreshTokenRepository,
    private val passwordEncoder: PasswordEncoder,
    private val jwtTokenProvider: JwtTokenProvider,
    private val jwtConfig: JwtConfig
) {
    private val secureRandom = SecureRandom()

    fun login(request: LoginRequest): Pair<LoginResponse, String> {
        val user = userRepository.findByEmail(request.email)
            ?: throw UnauthorizedException("Invalid credentials")
        if (!user.isActive) throw ForbiddenException("Account deactivated")
        if (!passwordEncoder.matches(request.password, user.passwordHash))
            throw UnauthorizedException("Invalid credentials")

        val accessToken = jwtTokenProvider.generateToken(user.email, user.id)
        val rawRefresh = issueRefreshToken(user.id)

        return LoginResponse(accessToken, UserDto(user.id, user.email, user.role.name, user.employeeId)) to rawRefresh
    }

    /** 액세스 토큰과 **새 원본 리프레시 토큰**을 함께 돌려준다. 호출자가 쿠키를 갱신해야 한다. */
    @Transactional(noRollbackFor = [UnauthorizedException::class])
    fun refresh(rawToken: String): Pair<String, String> {
        val selector = rawToken.substringBefore('.', "")
        val secret = rawToken.substringAfter('.', "")
        if (selector.isEmpty() || secret.isEmpty()) throw UnauthorizedException("Invalid refresh token")

        // selector 로 한 행만 찾는다. 폐기된 행도 찾아야 재사용을 탐지할 수 있다.
        val stored = refreshTokenRepository.findBySelector(selector)
            ?: throw UnauthorizedException("Invalid refresh token")
        if (!passwordEncoder.matches(secret, stored.tokenHash)) {
            throw UnauthorizedException("Invalid refresh token")
        }

        // 이미 회전된 토큰이 다시 쓰였다 = 사본이 존재한다는 뜻이다.
        // 어느 쪽이 공격자인지 알 수 없으므로 그 계정의 토큰 계열 전체를 끊는다.
        // 이 UPDATE 가 아래 예외로 롤백되지 않도록 noRollbackFor 를 걸어 뒀다.
        if (stored.revoked) {
            refreshTokenRepository.revokeAllByUserId(stored.userId)
            throw UnauthorizedException("Refresh token reuse detected; all sessions revoked")
        }
        if (stored.expiresAt.isBefore(Instant.now())) {
            throw UnauthorizedException("Invalid or expired refresh token")
        }

        stored.revoked = true
        refreshTokenRepository.save(stored)

        val user = userRepository.findById(stored.userId).orElseThrow()
        return jwtTokenProvider.generateToken(user.email, user.id) to issueRefreshToken(user.id)
    }

    /**
     * 원본 토큰은 `"<selector>.<secret>"` 이다. selector 는 평문으로 저장해 조회에 쓰고,
     * secret 은 bcrypt 해시로만 저장한다. DB 가 유출돼도 secret 을 복원할 수 없다.
     */
    private fun issueRefreshToken(userId: UUID): String {
        val selector = randomHex(16)
        val secret = randomHex(32)
        refreshTokenRepository.save(RefreshToken(
            userId = userId,
            selector = selector,
            tokenHash = passwordEncoder.encode(secret),
            expiresAt = Instant.now().plus(jwtConfig.refreshTokenExpiryDays, ChronoUnit.DAYS)
        ))
        return "$selector.$secret"
    }

    private fun randomHex(byteCount: Int): String {
        val buf = ByteArray(byteCount)
        secureRandom.nextBytes(buf)
        return buf.joinToString("") { "%02x".format(it) }
    }

    fun logout(userId: UUID) {
        refreshTokenRepository.revokeAllByUserId(userId)
    }
}
