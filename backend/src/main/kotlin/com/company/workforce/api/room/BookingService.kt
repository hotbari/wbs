package com.company.workforce.api.room

import com.company.workforce.api.common.ConflictException
import com.company.workforce.api.common.ForbiddenException
import com.company.workforce.api.common.NotFoundException
import com.company.workforce.api.room.dto.*
import com.company.workforce.domain.employee.EmployeeRepository
import com.company.workforce.domain.room.MeetingRoomRepository
import com.company.workforce.domain.room.RoomBooking
import com.company.workforce.domain.room.RoomBookingRepository
import org.hibernate.exception.ConstraintViolationException
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Instant
import java.util.UUID

@Service
class BookingService(
    private val bookings: RoomBookingRepository,
    private val rooms: MeetingRoomRepository,
    private val employees: EmployeeRepository
) {

    @Transactional(readOnly = true)
    fun listInRange(start: Instant, end: Instant, roomId: UUID?): List<BookingResponse> {
        require(end > start) { "end must be after start" }
        return bookings.findOverlappingRange(start, end, roomId).map(BookingResponse::from)
    }

    @Transactional(readOnly = true)
    fun listMine(employeeId: UUID, start: Instant, end: Instant): List<BookingResponse> {
        require(end > start) { "end must be after start" }
        return bookings.findMineInRange(employeeId, start, end).map(BookingResponse::from)
    }

    @Transactional(readOnly = true)
    fun get(id: UUID): BookingResponse =
        BookingResponse.from(bookings.findById(id).orElseThrow { NotFoundException("Booking not found") })

    @Transactional
    fun create(req: CreateBookingRequest, hostEmployeeId: UUID): BookingResponse {
        validateRange(req.startAt, req.endAt)
        val room = rooms.findById(req.roomId).orElseThrow { NotFoundException("Room not found") }
        require(room.isActive) { "비활성 회의실은 예약할 수 없습니다" }
        val host = employees.findById(hostEmployeeId).orElseThrow { NotFoundException("Host not found") }
        val attendees = resolveAttendees(req.attendeeIds)

        val booking = RoomBooking(
            room = room, host = host, title = req.title, memo = req.memo,
            startAt = req.startAt, endAt = req.endAt,
            attendees = attendees.toMutableSet()
        )
        return try {
            BookingResponse.from(bookings.saveAndFlush(booking))
        } catch (e: DataIntegrityViolationException) {
            throw translateOrRethrow(e)
        }
    }

    @Transactional
    fun delete(id: UUID, callerEmployeeId: UUID, isAdmin: Boolean) {
        val b = bookings.findById(id).orElseThrow { NotFoundException("Booking not found") }
        authorize(b, callerEmployeeId, isAdmin)
        bookings.delete(b)
    }

    private fun validateRange(start: Instant, end: Instant) {
        require(end > start) { "end_at must be after start_at" }
    }

    private fun resolveAttendees(ids: List<UUID>) =
        if (ids.isEmpty()) emptyList() else {
            val found = employees.findAllById(ids)
            val foundIds = found.map { it.id }.toSet()
            val missing = ids.filterNot { it in foundIds }
            require(missing.isEmpty()) { "Unknown attendee ids: $missing" }
            found
        }

    private fun authorize(b: RoomBooking, callerEmployeeId: UUID, isAdmin: Boolean) {
        if (!isAdmin && b.host.id != callerEmployeeId) throw ForbiddenException("권한이 없습니다")
    }

    private fun translateOrRethrow(e: DataIntegrityViolationException): RuntimeException {
        val cv = e.cause as? ConstraintViolationException
        val matches = cv?.constraintName == "room_bookings_no_overlap" ||
            cv?.message?.contains("room_bookings_no_overlap") == true ||
            e.mostSpecificCause.message?.contains("room_bookings_no_overlap") == true
        if (matches) {
            return ConflictException("해당 시간에 이미 다른 예약이 있어요")
        }
        return e
    }

    @Transactional
    fun update(id: UUID, req: UpdateBookingRequest, callerEmployeeId: UUID, isAdmin: Boolean): BookingResponse {
        val b = bookings.findById(id).orElseThrow { NotFoundException("Booking not found") }
        authorize(b, callerEmployeeId, isAdmin)

        req.roomId?.let {
            val room = rooms.findById(it).orElseThrow { NotFoundException("Room not found") }
            require(room.isActive) { "비활성 회의실은 예약할 수 없습니다" }
            b.room = room
        }
        req.title?.let { b.title = it }
        req.memo?.let { b.memo = it }
        req.startAt?.let { b.startAt = it }
        req.endAt?.let { b.endAt = it }
        validateRange(b.startAt, b.endAt)
        req.attendeeIds?.let {
            b.attendees.clear()
            b.attendees.addAll(resolveAttendees(it))
        }
        b.updatedAt = Instant.now()
        return try {
            BookingResponse.from(bookings.saveAndFlush(b))
        } catch (e: DataIntegrityViolationException) {
            throw translateOrRethrow(e)
        }
    }
}
