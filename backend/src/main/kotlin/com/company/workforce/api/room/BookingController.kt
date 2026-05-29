package com.company.workforce.api.room

import com.company.workforce.api.room.dto.CreateBookingRequest
import com.company.workforce.api.room.dto.UpdateBookingRequest
import com.company.workforce.security.UserDetailsImpl
import jakarta.validation.Valid
import org.springframework.http.HttpStatus
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.web.bind.annotation.*
import java.time.Instant
import java.util.UUID

@RestController
@RequestMapping("/api/bookings")
class BookingController(private val service: BookingService) {

    @GetMapping
    fun list(
        @RequestParam start: Instant,
        @RequestParam end: Instant,
        @RequestParam(required = false) roomId: UUID?
    ) = service.listInRange(start, end, roomId)

    @GetMapping("/me")
    fun mine(
        @AuthenticationPrincipal user: UserDetailsImpl,
        @RequestParam start: Instant,
        @RequestParam end: Instant
    ) = service.listMine(user.employeeId, start, end)

    @GetMapping("/{id}")
    fun get(@PathVariable id: UUID) = service.get(id)

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    fun create(
        @Valid @RequestBody req: CreateBookingRequest,
        @AuthenticationPrincipal user: UserDetailsImpl
    ) = service.create(req, user.employeeId)

    @PatchMapping("/{id}")
    fun update(
        @PathVariable id: UUID,
        @Valid @RequestBody req: UpdateBookingRequest,
        @AuthenticationPrincipal user: UserDetailsImpl
    ): Any {
        val isAdmin = user.authorities.any { it.authority == "ROLE_ADMIN" }
        return service.update(id, req, user.employeeId, isAdmin)
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun delete(
        @PathVariable id: UUID,
        @AuthenticationPrincipal user: UserDetailsImpl
    ) {
        val isAdmin = user.authorities.any { it.authority == "ROLE_ADMIN" }
        service.delete(id, user.employeeId, isAdmin)
    }
}
