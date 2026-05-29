package com.company.workforce.api.room

import com.company.workforce.api.room.dto.CreateRoomRequest
import com.company.workforce.api.room.dto.UpdateRoomRequest
import jakarta.validation.Valid
import org.springframework.http.HttpStatus
import org.springframework.security.access.prepost.PreAuthorize
import org.springframework.web.bind.annotation.*
import java.util.UUID

@RestController
@RequestMapping("/api/rooms")
class RoomController(private val service: RoomService) {

    @GetMapping
    fun list(@RequestParam(defaultValue = "true") active: Boolean) = service.list(active)

    @GetMapping("/{id}")
    fun get(@PathVariable id: UUID) = service.get(id)

    @PostMapping
    @PreAuthorize("hasRole('ADMIN')")
    @ResponseStatus(HttpStatus.CREATED)
    fun create(@Valid @RequestBody req: CreateRoomRequest) = service.create(req)

    @PatchMapping("/{id}")
    @PreAuthorize("hasRole('ADMIN')")
    fun update(@PathVariable id: UUID, @Valid @RequestBody req: UpdateRoomRequest) = service.update(id, req)

    @DeleteMapping("/{id}")
    @PreAuthorize("hasRole('ADMIN')")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun delete(@PathVariable id: UUID) = service.delete(id)
}
