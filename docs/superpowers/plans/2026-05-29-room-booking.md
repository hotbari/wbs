# Meeting Room Booking Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Add meeting room booking to the workforce platform: admins manage rooms, employees create bookings on a calendar (Day room-grid ↔ Week toggle), and time conflicts are prevented at the database layer via a PostgreSQL `EXCLUDE` constraint.

**Architecture:** New `domain/room/` (JPA entities) + `api/room/` (Spring controllers/services) on the backend, two new pages (`/bookings`, `/admin/rooms`) with a custom CSS-grid calendar on the frontend. The conflict invariant lives in DB; the service catches the constraint violation and translates it to a `ConflictException` → 409.

**Tech Stack:** Spring Boot 3.2 + Kotlin + JPA/Hibernate 6 + PostgreSQL 17 (with `btree_gist` extension), Next.js 16 (App Router) + TypeScript + React Query + Tailwind, Playwright for E2E.

**Spec:** [`docs/superpowers/specs/2026-05-29-room-booking-design.md`](../specs/2026-05-29-room-booking-design.md)

---

## File Structure

### Backend — new files
```
backend/src/main/resources/db/migration/
  V14__create_meeting_rooms.sql                          schema + EXCLUDE constraint + dev seed

backend/src/main/kotlin/com/company/workforce/
├── domain/room/
│   ├── MeetingRoom.kt                                   @Entity
│   ├── MeetingRoomRepository.kt                         JpaRepository + findByIsActive
│   ├── RoomBooking.kt                                   @Entity, @ManyToMany attendees (LAZY)
│   └── RoomBookingRepository.kt                         JpaRepository + range query
└── api/room/
    ├── RoomController.kt                                /api/rooms/* CRUD
    ├── RoomService.kt                                   room CRUD + soft delete
    ├── BookingController.kt                             /api/bookings/* CRUD + range
    ├── BookingService.kt                                booking CRUD + permission + conflict translation
    └── dto/
        ├── CreateRoomRequest.kt
        ├── UpdateRoomRequest.kt
        ├── RoomResponse.kt
        ├── CreateBookingRequest.kt
        ├── UpdateBookingRequest.kt
        └── BookingResponse.kt
```

### Backend — modify
```
backend/src/main/kotlin/com/company/workforce/api/common/
  GlobalExceptionHandler.kt                              add IllegalArgumentException → 400 handler
```

### Backend — tests
```
backend/src/test/kotlin/com/company/workforce/api/room/
  RoomControllerTest.kt                                  CRUD + permission matrix
  BookingControllerTest.kt                               CRUD + range query + permissions
  BookingConflictIntegrationTest.kt                      EXCLUDE constraint behaviour (core invariant)
  RoomBookingCascadeTest.kt                              attendees cascade-delete
```

### Frontend — new files
```
frontend/src/
├── lib/api/
│   ├── rooms.ts                                         room HTTP calls
│   └── bookings.ts                                      booking HTTP calls
├── lib/hooks/
│   ├── useRooms.ts                                      room queries + mutations
│   └── useBookings.ts                                   booking queries + mutations (range fetch)
├── lib/types/index.ts                                   (extend with Room, Booking types)
├── app/
│   ├── bookings/page.tsx                                main calendar
│   └── admin/rooms/page.tsx                             room master management
└── components/booking/
    ├── ViewToggle.tsx                                   Day | Week
    ├── DateNavigator.tsx                                ← Today → date picker
    ├── DayRoomGrid.tsx                                  time × room grid
    ├── WeekCalendar.tsx                                 time × weekday + room filter
    ├── BookingBlock.tsx                                 positioned via grid-row
    ├── BookingDetailModal.tsx                           view + edit/cancel buttons
    ├── BookingFormModal.tsx                             create/edit form
    ├── RoomFilterDropdown.tsx                           Week view room filter
    └── AttendeeMultiSelect.tsx                          employee search + multi-select
```

### Frontend — modify
```
frontend/src/components/layout/NavBar.tsx                add "회의실" and admin "회의실 관리" links
frontend/src/lib/types/index.ts                          add Room, Booking types
```

### Frontend — tests
```
frontend/e2e/bookings.spec.ts                            Playwright E2E
```

---

## Phase 1 — Database

### Task 1: Flyway V14 — `create_meeting_rooms`

**Files:**
- Create: `backend/src/main/resources/db/migration/V14__create_meeting_rooms.sql`

- [ ] **Step 1: Write the migration**

```sql
-- Enable EXCLUDE USING gist on tstzrange overlap
CREATE EXTENSION IF NOT EXISTS btree_gist;

CREATE TABLE meeting_rooms (
    id          UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    name        VARCHAR(100) NOT NULL UNIQUE,
    capacity    INT NOT NULL,
    location    VARCHAR(200),
    equipment   TEXT[] NOT NULL DEFAULT '{}',
    is_active   BOOLEAN NOT NULL DEFAULT TRUE,
    created_at  TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at  TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE TABLE room_bookings (
    id          UUID PRIMARY KEY DEFAULT gen_random_uuid(),
    room_id     UUID NOT NULL REFERENCES meeting_rooms(id),
    host_id     UUID NOT NULL REFERENCES employees(id),
    title       VARCHAR(200) NOT NULL,
    memo        TEXT,
    start_at    TIMESTAMPTZ NOT NULL,
    end_at      TIMESTAMPTZ NOT NULL,
    created_at  TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at  TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT room_bookings_end_after_start CHECK (end_at > start_at),
    CONSTRAINT room_bookings_no_overlap
        EXCLUDE USING gist (
            room_id WITH =,
            tstzrange(start_at, end_at, '[)') WITH &&
        )
);

CREATE INDEX idx_room_bookings_room_start ON room_bookings(room_id, start_at);
CREATE INDEX idx_room_bookings_host ON room_bookings(host_id);

CREATE TABLE room_booking_attendees (
    booking_id  UUID NOT NULL REFERENCES room_bookings(id) ON DELETE CASCADE,
    employee_id UUID NOT NULL REFERENCES employees(id),
    PRIMARY KEY (booking_id, employee_id)
);

CREATE INDEX idx_room_booking_attendees_employee ON room_booking_attendees(employee_id);

-- Dev seed rooms (matches V12/V13 convention; tests use independent setup)
INSERT INTO meeting_rooms (name, capacity, location, equipment) VALUES
    ('본관 301호', 8,  '본관 3층, 엘리베이터 옆',  ARRAY['프로젝터','화이트보드']),
    ('본관 302호', 4,  '본관 3층, 끝',           ARRAY['모니터']),
    ('별관 라운지', 20, '별관 1층',               ARRAY['프로젝터','마이크','화이트보드']);
```

- [ ] **Step 2: Verify migration runs**

Run from repo root:
```bash
docker compose down -v && docker compose up -d --build db backend
docker compose logs -f backend | grep -E "(Migrating schema|Successfully applied|ERROR)"
```
Expected: `Successfully applied 14 migrations to schema "public", now at version v14`.

- [ ] **Step 3: Verify constraint is enforced**

```bash
docker compose exec db psql -U workforce -d workforce -c "
INSERT INTO room_bookings (room_id, host_id, title, start_at, end_at)
SELECT mr.id, e.id, 'Test', '2026-06-01 14:00+09', '2026-06-01 15:00+09'
FROM meeting_rooms mr, employees e
WHERE mr.name='본관 301호' AND e.email='admin@test.com';

INSERT INTO room_bookings (room_id, host_id, title, start_at, end_at)
SELECT mr.id, e.id, 'Overlap', '2026-06-01 14:30+09', '2026-06-01 15:30+09'
FROM meeting_rooms mr, employees e
WHERE mr.name='본관 301호' AND e.email='admin@test.com';
"
```
Expected: first INSERT succeeds; second INSERT errors with `conflicting key value violates exclusion constraint "room_bookings_no_overlap"`.

Clean up: `docker compose exec db psql -U workforce -d workforce -c "DELETE FROM room_bookings WHERE title='Test';"`

- [ ] **Step 4: Commit**

```bash
git add backend/src/main/resources/db/migration/V14__create_meeting_rooms.sql
git commit -m "feat(db): add meeting_rooms, room_bookings, room_booking_attendees with EXCLUDE constraint"
```

---

## Phase 2 — Backend Domain Layer

### Task 2: `MeetingRoom` entity + repository

**Files:**
- Create: `backend/src/main/kotlin/com/company/workforce/domain/room/MeetingRoom.kt`
- Create: `backend/src/main/kotlin/com/company/workforce/domain/room/MeetingRoomRepository.kt`

- [ ] **Step 1: Write `MeetingRoom.kt`**

```kotlin
package com.company.workforce.domain.room

import jakarta.persistence.*
import org.hibernate.annotations.JdbcTypeCode
import org.hibernate.type.SqlTypes
import java.time.Instant
import java.util.UUID

@Entity
@Table(name = "meeting_rooms")
class MeetingRoom(
    @Id val id: UUID = UUID.randomUUID(),
    var name: String,
    var capacity: Int,
    var location: String? = null,
    @JdbcTypeCode(SqlTypes.ARRAY)
    @Column(columnDefinition = "text[]")
    var equipment: List<String> = emptyList(),
    var isActive: Boolean = true,
    val createdAt: Instant = Instant.now(),
    var updatedAt: Instant = Instant.now()
)
```

- [ ] **Step 2: Write `MeetingRoomRepository.kt`**

```kotlin
package com.company.workforce.domain.room

import org.springframework.data.jpa.repository.JpaRepository
import java.util.UUID

interface MeetingRoomRepository : JpaRepository<MeetingRoom, UUID> {
    fun findByIsActive(isActive: Boolean): List<MeetingRoom>
}
```

- [ ] **Step 3: Verify compile**

```bash
cd backend && ./gradlew compileKotlin
```
Expected: BUILD SUCCESSFUL.

- [ ] **Step 4: Commit**

```bash
git add backend/src/main/kotlin/com/company/workforce/domain/room/MeetingRoom.kt \
        backend/src/main/kotlin/com/company/workforce/domain/room/MeetingRoomRepository.kt
git commit -m "feat(domain): add MeetingRoom entity and repository"
```

---

### Task 3: `RoomBooking` entity + repository

**Files:**
- Create: `backend/src/main/kotlin/com/company/workforce/domain/room/RoomBooking.kt`
- Create: `backend/src/main/kotlin/com/company/workforce/domain/room/RoomBookingRepository.kt`

- [ ] **Step 1: Write `RoomBooking.kt`**

```kotlin
package com.company.workforce.domain.room

import com.company.workforce.domain.employee.Employee
import jakarta.persistence.*
import java.time.Instant
import java.util.UUID

@Entity
@Table(name = "room_bookings")
class RoomBooking(
    @Id val id: UUID = UUID.randomUUID(),

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "room_id", nullable = false)
    var room: MeetingRoom,

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "host_id", nullable = false)
    var host: Employee,

    var title: String,
    var memo: String? = null,
    var startAt: Instant,
    var endAt: Instant,

    @ManyToMany(fetch = FetchType.LAZY)
    @JoinTable(
        name = "room_booking_attendees",
        joinColumns = [JoinColumn(name = "booking_id")],
        inverseJoinColumns = [JoinColumn(name = "employee_id")]
    )
    var attendees: MutableSet<Employee> = mutableSetOf(),

    val createdAt: Instant = Instant.now(),
    var updatedAt: Instant = Instant.now()
)
```

- [ ] **Step 2: Write `RoomBookingRepository.kt`**

```kotlin
package com.company.workforce.domain.room

import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.query.Param
import java.time.Instant
import java.util.UUID

interface RoomBookingRepository : JpaRepository<RoomBooking, UUID> {

    @Query("""
        select distinct b from RoomBooking b
        join fetch b.room
        join fetch b.host
        left join fetch b.attendees
        where b.startAt < :end and b.endAt > :start
          and (:roomId is null or b.room.id = :roomId)
        order by b.startAt asc
    """)
    fun findOverlappingRange(
        @Param("start") start: Instant,
        @Param("end") end: Instant,
        @Param("roomId") roomId: UUID?
    ): List<RoomBooking>

    @Query("""
        select distinct b from RoomBooking b
        join fetch b.room
        join fetch b.host
        left join fetch b.attendees a
        where b.startAt < :end and b.endAt > :start
          and (b.host.id = :employeeId or a.id = :employeeId)
        order by b.startAt asc
    """)
    fun findMineInRange(
        @Param("employeeId") employeeId: UUID,
        @Param("start") start: Instant,
        @Param("end") end: Instant
    ): List<RoomBooking>
}
```

- [ ] **Step 3: Verify compile**

```bash
cd backend && ./gradlew compileKotlin
```
Expected: BUILD SUCCESSFUL.

- [ ] **Step 4: Commit**

```bash
git add backend/src/main/kotlin/com/company/workforce/domain/room/RoomBooking.kt \
        backend/src/main/kotlin/com/company/workforce/domain/room/RoomBookingRepository.kt
git commit -m "feat(domain): add RoomBooking entity with range query"
```

---

## Phase 3 — Backend Common: 400 Handler

### Task 4: Add `IllegalArgumentException` → 400 handler

The spec uses `IllegalArgumentException` for service-level semantic validation. The existing handler only maps `MethodArgumentNotValidException` (bean validation). Add one clause.

**Files:**
- Modify: `backend/src/main/kotlin/com/company/workforce/api/common/GlobalExceptionHandler.kt`

- [ ] **Step 1: Edit `GlobalExceptionHandler.kt`** — add the new handler at the end of the class:

```kotlin
    @ExceptionHandler(IllegalArgumentException::class)
    @ResponseStatus(HttpStatus.BAD_REQUEST)
    fun handleIllegalArgument(e: IllegalArgumentException) = mapOf("message" to (e.message ?: "Invalid request"))
```

- [ ] **Step 2: Verify compile**

```bash
cd backend && ./gradlew compileKotlin
```
Expected: BUILD SUCCESSFUL.

- [ ] **Step 3: Commit**

```bash
git add backend/src/main/kotlin/com/company/workforce/api/common/GlobalExceptionHandler.kt
git commit -m "feat(api): map IllegalArgumentException to 400"
```

---

## Phase 4 — Backend Room API

### Task 5: Room DTOs

**Files:**
- Create: `backend/src/main/kotlin/com/company/workforce/api/room/dto/CreateRoomRequest.kt`
- Create: `backend/src/main/kotlin/com/company/workforce/api/room/dto/UpdateRoomRequest.kt`
- Create: `backend/src/main/kotlin/com/company/workforce/api/room/dto/RoomResponse.kt`

- [ ] **Step 1: Write the DTOs** (one file each, copy verbatim)

`CreateRoomRequest.kt`:
```kotlin
package com.company.workforce.api.room.dto

import jakarta.validation.constraints.*

data class CreateRoomRequest(
    @field:NotBlank @field:Size(max = 100) val name: String,
    @field:Min(1) val capacity: Int,
    @field:Size(max = 200) val location: String? = null,
    val equipment: List<String> = emptyList()
)
```

`UpdateRoomRequest.kt`:
```kotlin
package com.company.workforce.api.room.dto

import jakarta.validation.constraints.*

data class UpdateRoomRequest(
    @field:Size(max = 100) val name: String? = null,
    @field:Min(1) val capacity: Int? = null,
    @field:Size(max = 200) val location: String? = null,
    val equipment: List<String>? = null,
    val isActive: Boolean? = null
)
```

`RoomResponse.kt`:
```kotlin
package com.company.workforce.api.room.dto

import com.company.workforce.domain.room.MeetingRoom
import java.util.UUID

data class RoomResponse(
    val id: UUID,
    val name: String,
    val capacity: Int,
    val location: String?,
    val equipment: List<String>,
    val isActive: Boolean
) {
    companion object {
        fun from(r: MeetingRoom) = RoomResponse(r.id, r.name, r.capacity, r.location, r.equipment, r.isActive)
    }
}
```

- [ ] **Step 2: Verify compile** — `cd backend && ./gradlew compileKotlin` → BUILD SUCCESSFUL.

- [ ] **Step 3: Commit**

```bash
git add backend/src/main/kotlin/com/company/workforce/api/room/dto/CreateRoomRequest.kt \
        backend/src/main/kotlin/com/company/workforce/api/room/dto/UpdateRoomRequest.kt \
        backend/src/main/kotlin/com/company/workforce/api/room/dto/RoomResponse.kt
git commit -m "feat(api): add room DTOs"
```

---

### Task 6: `RoomService` (failing test first)

**Files:**
- Create: `backend/src/main/kotlin/com/company/workforce/api/room/RoomService.kt`
- Test: `backend/src/test/kotlin/com/company/workforce/api/room/RoomServiceTest.kt`

- [ ] **Step 1: Write failing unit test `RoomServiceTest.kt`**

```kotlin
package com.company.workforce.api.room

import com.company.workforce.IntegrationTestBase
import com.company.workforce.api.common.NotFoundException
import com.company.workforce.api.room.dto.CreateRoomRequest
import com.company.workforce.api.room.dto.UpdateRoomRequest
import com.company.workforce.domain.room.MeetingRoomRepository
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.test.annotation.DirtiesContext

@DirtiesContext(classMode = DirtiesContext.ClassMode.BEFORE_EACH_TEST_METHOD)
class RoomServiceTest : IntegrationTestBase() {

    @Autowired lateinit var service: RoomService
    @Autowired lateinit var repo: MeetingRoomRepository

    @BeforeEach
    fun setup() { repo.deleteAll() }

    @Test
    fun `create returns a stored room`() {
        val resp = service.create(CreateRoomRequest("A", 4, "loc", listOf("프로젝터")))
        assertEquals("A", resp.name)
        assertEquals(1, repo.findAll().size)
    }

    @Test
    fun `listActive excludes is_active=false`() {
        val a = service.create(CreateRoomRequest("A", 4))
        val b = service.create(CreateRoomRequest("B", 4))
        service.delete(b.id)
        val list = service.list(activeOnly = true)
        assertEquals(1, list.size)
        assertEquals(a.id, list[0].id)
    }

    @Test
    fun `delete sets is_active false (soft)`() {
        val room = service.create(CreateRoomRequest("A", 4))
        service.delete(room.id)
        assertFalse(repo.findById(room.id).orElseThrow().isActive)
    }

    @Test
    fun `update unknown id throws NotFound`() {
        assertThrows<NotFoundException> {
            service.update(java.util.UUID.randomUUID(), UpdateRoomRequest(name = "X"))
        }
    }
}
```

- [ ] **Step 2: Run test to verify it fails (RoomService does not exist)**

```bash
cd backend && ./gradlew test --tests RoomServiceTest
```
Expected: COMPILATION FAILED — `Unresolved reference: RoomService`.

- [ ] **Step 3: Write `RoomService.kt`**

```kotlin
package com.company.workforce.api.room

import com.company.workforce.api.common.NotFoundException
import com.company.workforce.api.room.dto.*
import com.company.workforce.domain.room.MeetingRoom
import com.company.workforce.domain.room.MeetingRoomRepository
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Instant
import java.util.UUID

@Service
class RoomService(private val rooms: MeetingRoomRepository) {

    @Transactional(readOnly = true)
    fun list(activeOnly: Boolean = true): List<RoomResponse> =
        (if (activeOnly) rooms.findByIsActive(true) else rooms.findAll())
            .map(RoomResponse::from)

    @Transactional(readOnly = true)
    fun get(id: UUID): RoomResponse =
        RoomResponse.from(rooms.findById(id).orElseThrow { NotFoundException("Room not found") })

    @Transactional
    fun create(req: CreateRoomRequest): RoomResponse {
        val room = MeetingRoom(
            name = req.name, capacity = req.capacity,
            location = req.location, equipment = req.equipment
        )
        return RoomResponse.from(rooms.save(room))
    }

    @Transactional
    fun update(id: UUID, req: UpdateRoomRequest): RoomResponse {
        val room = rooms.findById(id).orElseThrow { NotFoundException("Room not found") }
        req.name?.let { room.name = it }
        req.capacity?.let { room.capacity = it }
        req.location?.let { room.location = it }
        req.equipment?.let { room.equipment = it }
        req.isActive?.let { room.isActive = it }
        room.updatedAt = Instant.now()
        return RoomResponse.from(rooms.save(room))
    }

    @Transactional
    fun delete(id: UUID) {
        val room = rooms.findById(id).orElseThrow { NotFoundException("Room not found") }
        room.isActive = false
        room.updatedAt = Instant.now()
        rooms.save(room)
    }
}
```

- [ ] **Step 4: Run test to verify pass**

```bash
cd backend && ./gradlew test --tests RoomServiceTest
```
Expected: BUILD SUCCESSFUL, 4 tests pass.

- [ ] **Step 5: Commit**

```bash
git add backend/src/main/kotlin/com/company/workforce/api/room/RoomService.kt \
        backend/src/test/kotlin/com/company/workforce/api/room/RoomServiceTest.kt
git commit -m "feat(api): RoomService with soft delete and unit tests"
```

---

### Task 7: `RoomController` + controller test

**Files:**
- Create: `backend/src/main/kotlin/com/company/workforce/api/room/RoomController.kt`
- Test: `backend/src/test/kotlin/com/company/workforce/api/room/RoomControllerTest.kt`

- [ ] **Step 1: Write failing test `RoomControllerTest.kt`**

```kotlin
package com.company.workforce.api.room

import com.company.workforce.IntegrationTestBase
import com.company.workforce.domain.auth.RefreshTokenRepository
import com.company.workforce.domain.employee.EmployeeRepository
import com.company.workforce.domain.room.MeetingRoomRepository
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

    lateinit var adminToken: String
    lateinit var employeeToken: String

    @BeforeEach
    fun setup() {
        refreshTokenRepo.deleteAll(); roomRepo.deleteAll(); userRepo.deleteAll(); employeeRepo.deleteAll()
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
```

- [ ] **Step 2: Run to verify failure** — `cd backend && ./gradlew test --tests RoomControllerTest` → compile error (RoomController missing).

- [ ] **Step 3: Write `RoomController.kt`**

```kotlin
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
```

- [ ] **Step 4: Run test to verify pass** — `cd backend && ./gradlew test --tests RoomControllerTest` → all pass.

- [ ] **Step 5: Commit**

```bash
git add backend/src/main/kotlin/com/company/workforce/api/room/RoomController.kt \
        backend/src/test/kotlin/com/company/workforce/api/room/RoomControllerTest.kt
git commit -m "feat(api): RoomController with @PreAuthorize and full test coverage"
```

---

## Phase 5 — Backend Booking API

### Task 8: Booking DTOs

**Files:**
- Create: `backend/src/main/kotlin/com/company/workforce/api/room/dto/CreateBookingRequest.kt`
- Create: `backend/src/main/kotlin/com/company/workforce/api/room/dto/UpdateBookingRequest.kt`
- Create: `backend/src/main/kotlin/com/company/workforce/api/room/dto/BookingResponse.kt`

- [ ] **Step 1: Write DTOs**

`CreateBookingRequest.kt`:
```kotlin
package com.company.workforce.api.room.dto

import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.NotNull
import jakarta.validation.constraints.Size
import java.time.Instant
import java.util.UUID

data class CreateBookingRequest(
    @field:NotNull val roomId: UUID,
    @field:NotBlank @field:Size(max = 200) val title: String,
    val memo: String? = null,
    @field:NotNull val startAt: Instant,
    @field:NotNull val endAt: Instant,
    val attendeeIds: List<UUID> = emptyList()
)
```

`UpdateBookingRequest.kt`:
```kotlin
package com.company.workforce.api.room.dto

import jakarta.validation.constraints.Size
import java.time.Instant
import java.util.UUID

data class UpdateBookingRequest(
    val roomId: UUID? = null,
    @field:Size(max = 200) val title: String? = null,
    val memo: String? = null,
    val startAt: Instant? = null,
    val endAt: Instant? = null,
    val attendeeIds: List<UUID>? = null
)
```

`BookingResponse.kt`:
```kotlin
package com.company.workforce.api.room.dto

import com.company.workforce.domain.room.RoomBooking
import java.time.Instant
import java.util.UUID

data class BookingResponse(
    val id: UUID,
    val title: String,
    val memo: String?,
    val startAt: Instant,
    val endAt: Instant,
    val room: RoomBrief,
    val host: PersonBrief,
    val attendees: List<PersonBrief>
) {
    data class RoomBrief(val id: UUID, val name: String)
    data class PersonBrief(val id: UUID, val fullName: String)

    companion object {
        fun from(b: RoomBooking) = BookingResponse(
            id = b.id, title = b.title, memo = b.memo,
            startAt = b.startAt, endAt = b.endAt,
            room = RoomBrief(b.room.id, b.room.name),
            host = PersonBrief(b.host.id, b.host.fullName),
            attendees = b.attendees
                .sortedBy { it.fullName }
                .map { PersonBrief(it.id, it.fullName) }
        )
    }
}
```

- [ ] **Step 2: Compile** — `cd backend && ./gradlew compileKotlin` → BUILD SUCCESSFUL.

- [ ] **Step 3: Commit**

```bash
git add backend/src/main/kotlin/com/company/workforce/api/room/dto/CreateBookingRequest.kt \
        backend/src/main/kotlin/com/company/workforce/api/room/dto/UpdateBookingRequest.kt \
        backend/src/main/kotlin/com/company/workforce/api/room/dto/BookingResponse.kt
git commit -m "feat(api): add booking DTOs"
```

---

### Task 9: `BookingService` — create + conflict translation

**Files:**
- Create: `backend/src/main/kotlin/com/company/workforce/api/room/BookingService.kt`
- Test: `backend/src/test/kotlin/com/company/workforce/api/room/BookingConflictIntegrationTest.kt` (initial version covering create path)

- [ ] **Step 1: Write failing test `BookingConflictIntegrationTest.kt`** (start with create-path tests; we'll extend in Task 12)

```kotlin
package com.company.workforce.api.room

import com.company.workforce.IntegrationTestBase
import com.company.workforce.api.common.ConflictException
import com.company.workforce.api.room.dto.CreateBookingRequest
import com.company.workforce.api.room.dto.CreateRoomRequest
import com.company.workforce.domain.auth.RefreshTokenRepository
import com.company.workforce.domain.employee.EmployeeRepository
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

    lateinit var roomA: UUID
    lateinit var roomB: UUID
    lateinit var hostId: UUID

    @BeforeEach
    fun setup() {
        refreshTokenRepo.deleteAll(); bookingRepo.deleteAll(); roomRepo.deleteAll()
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
    fun `same room overlapping times — second create throws Conflict`() {
        bookings.create(req(roomA, "2026-06-01T05:00:00Z", "2026-06-01T06:00:00Z"), hostId)
        assertThrows<ConflictException> {
            bookings.create(req(roomA, "2026-06-01T05:30:00Z", "2026-06-01T06:30:00Z"), hostId)
        }
    }

    @Test
    fun `same room back-to-back — both succeed (half-open interval)`() {
        bookings.create(req(roomA, "2026-06-01T05:00:00Z", "2026-06-01T06:00:00Z"), hostId)
        bookings.create(req(roomA, "2026-06-01T06:00:00Z", "2026-06-01T07:00:00Z"), hostId)
        assertEquals(2, bookingRepo.count())
    }

    @Test
    fun `same room disjoint times — both succeed`() {
        bookings.create(req(roomA, "2026-06-01T05:00:00Z", "2026-06-01T06:00:00Z"), hostId)
        bookings.create(req(roomA, "2026-06-01T07:00:00Z", "2026-06-01T08:00:00Z"), hostId)
        assertEquals(2, bookingRepo.count())
    }

    @Test
    fun `different rooms same time — both succeed`() {
        bookings.create(req(roomA, "2026-06-01T05:00:00Z", "2026-06-01T06:00:00Z"), hostId)
        bookings.create(req(roomB, "2026-06-01T05:00:00Z", "2026-06-01T06:00:00Z"), hostId)
        assertEquals(2, bookingRepo.count())
    }

    @Test
    fun `end before start — IllegalArgumentException`() {
        assertThrows<IllegalArgumentException> {
            bookings.create(req(roomA, "2026-06-01T06:00:00Z", "2026-06-01T05:00:00Z"), hostId)
        }
    }

    @Test
    fun `inactive room — IllegalArgumentException`() {
        rooms.delete(roomA)
        assertThrows<IllegalArgumentException> {
            bookings.create(req(roomA, "2026-06-01T05:00:00Z", "2026-06-01T06:00:00Z"), hostId)
        }
    }

    @Test
    fun `unknown attendee — IllegalArgumentException`() {
        val req = req(roomA, "2026-06-01T05:00:00Z", "2026-06-01T06:00:00Z")
            .copy(attendeeIds = listOf(UUID.randomUUID()))
        assertThrows<IllegalArgumentException> { bookings.create(req, hostId) }
    }
}
```

- [ ] **Step 2: Run test to verify failure** — compile error: `BookingService` missing.

- [ ] **Step 3: Write `BookingService.kt`** — only the create path + range queries + delete. Update path comes in Task 10.

```kotlin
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
        if (cv?.constraintName == "room_bookings_no_overlap") {
            return ConflictException("해당 시간에 이미 다른 예약이 있어요")
        }
        return e
    }
}
```

- [ ] **Step 4: Run tests** — `cd backend && ./gradlew test --tests BookingConflictIntegrationTest` → all pass.

- [ ] **Step 5: Commit**

```bash
git add backend/src/main/kotlin/com/company/workforce/api/room/BookingService.kt \
        backend/src/test/kotlin/com/company/workforce/api/room/BookingConflictIntegrationTest.kt
git commit -m "feat(api): BookingService create with EXCLUDE conflict translation"
```

---

### Task 10: `BookingService.update` + permission check

**Files:**
- Modify: `backend/src/main/kotlin/com/company/workforce/api/room/BookingService.kt`
- Test: `backend/src/test/kotlin/com/company/workforce/api/room/BookingConflictIntegrationTest.kt` (extend)

- [ ] **Step 1: Add failing update tests to `BookingConflictIntegrationTest.kt`**

```kotlin
    @Test
    fun `update into a conflicting range — 409`() {
        val first = bookings.create(req(roomA, "2026-06-01T05:00:00Z", "2026-06-01T06:00:00Z"), hostId)
        bookings.create(req(roomA, "2026-06-01T07:00:00Z", "2026-06-01T08:00:00Z"), hostId)
        assertThrows<ConflictException> {
            bookings.update(
                UUID.fromString(first.id.toString()),
                UpdateBookingRequest(startAt = Instant.parse("2026-06-01T07:30:00Z"),
                                     endAt = Instant.parse("2026-06-01T08:30:00Z")),
                hostId, false
            )
        }
    }

    @Test
    fun `non-host non-admin cannot update`() {
        val first = bookings.create(req(roomA, "2026-06-01T05:00:00Z", "2026-06-01T06:00:00Z"), hostId)
        val other = createEmployee(employeeRepo, email = "other@test.com").id
        assertThrows<com.company.workforce.api.common.ForbiddenException> {
            bookings.update(first.id, UpdateBookingRequest(title = "x"), other, false)
        }
    }

    @Test
    fun `admin can update other people's booking`() {
        val first = bookings.create(req(roomA, "2026-06-01T05:00:00Z", "2026-06-01T06:00:00Z"), hostId)
        val other = createEmployee(employeeRepo, email = "admin2@test.com").id
        val updated = bookings.update(first.id, UpdateBookingRequest(title = "edited"), other, true)
        assertEquals("edited", updated.title)
    }
```

(Don't forget to add `import com.company.workforce.api.room.dto.UpdateBookingRequest` to the test file.)

- [ ] **Step 2: Run tests to verify failure** — `BookingService.update` does not exist yet.

- [ ] **Step 3: Add `update` to `BookingService.kt`** — append:

```kotlin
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
```

- [ ] **Step 4: Run tests to verify pass** — `cd backend && ./gradlew test --tests BookingConflictIntegrationTest`.

- [ ] **Step 5: Commit**

```bash
git add backend/src/main/kotlin/com/company/workforce/api/room/BookingService.kt \
        backend/src/test/kotlin/com/company/workforce/api/room/BookingConflictIntegrationTest.kt
git commit -m "feat(api): BookingService update with host-or-admin check"
```

---

### Task 11: `BookingController` + controller test

**Files:**
- Create: `backend/src/main/kotlin/com/company/workforce/api/room/BookingController.kt`
- Test: `backend/src/test/kotlin/com/company/workforce/api/room/BookingControllerTest.kt`

- [ ] **Step 1: Write failing test `BookingControllerTest.kt`** — covers the HTTP layer, permissions via JWT, range query, and 409 response.

```kotlin
package com.company.workforce.api.room

import com.company.workforce.IntegrationTestBase
import com.company.workforce.domain.auth.RefreshTokenRepository
import com.company.workforce.domain.employee.EmployeeRepository
import com.company.workforce.domain.room.MeetingRoomRepository
import com.company.workforce.domain.room.RoomBookingRepository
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

    lateinit var adminToken: String
    lateinit var hostToken: String
    lateinit var otherToken: String
    lateinit var roomId: UUID
    lateinit var hostEmployeeId: UUID

    @BeforeEach
    fun setup() {
        refreshTokenRepo.deleteAll(); bookingRepo.deleteAll(); roomRepo.deleteAll()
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
```

- [ ] **Step 2: Verify failure** — `BookingController` does not exist.

- [ ] **Step 3: Write `BookingController.kt`**

```kotlin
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
```

- [ ] **Step 4: Run tests** — `cd backend && ./gradlew test --tests BookingControllerTest` → all pass.

- [ ] **Step 5: Commit**

```bash
git add backend/src/main/kotlin/com/company/workforce/api/room/BookingController.kt \
        backend/src/test/kotlin/com/company/workforce/api/room/BookingControllerTest.kt
git commit -m "feat(api): BookingController with permission-aware update/delete"
```

---

### Task 12: Cascade-delete test for attendees

**Files:**
- Test: `backend/src/test/kotlin/com/company/workforce/api/room/RoomBookingCascadeTest.kt`

- [ ] **Step 1: Write test**

```kotlin
package com.company.workforce.api.room

import com.company.workforce.IntegrationTestBase
import com.company.workforce.api.room.dto.CreateBookingRequest
import com.company.workforce.api.room.dto.CreateRoomRequest
import com.company.workforce.domain.auth.RefreshTokenRepository
import com.company.workforce.domain.employee.EmployeeRepository
import com.company.workforce.domain.room.MeetingRoomRepository
import com.company.workforce.domain.room.RoomBookingRepository
import com.company.workforce.domain.user.UserRepository
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.security.crypto.password.PasswordEncoder
import org.springframework.test.annotation.DirtiesContext
import java.time.Instant
import java.util.UUID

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

    @BeforeEach
    fun setup() {
        refreshTokenRepo.deleteAll(); bookingRepo.deleteAll(); roomRepo.deleteAll()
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

        assertEquals(2, jdbc.queryForObject(
            "select count(*) from room_booking_attendees where booking_id = ?",
            Long::class.java, booking.id))

        bookings.delete(booking.id, host.id, false)

        assertEquals(0L, jdbc.queryForObject(
            "select count(*) from room_booking_attendees where booking_id = ?",
            Long::class.java, booking.id))
    }
}
```

- [ ] **Step 2: Run** — `cd backend && ./gradlew test --tests RoomBookingCascadeTest` → pass.

- [ ] **Step 3: Commit**

```bash
git add backend/src/test/kotlin/com/company/workforce/api/room/RoomBookingCascadeTest.kt
git commit -m "test(api): verify attendees cascade-delete with booking"
```

---

### Task 13: Full backend test sweep

- [ ] **Step 1: Run full backend test suite**

```bash
cd backend && ./gradlew test
```
Expected: BUILD SUCCESSFUL, all tests pass (no regressions in existing tests).

- [ ] **Step 2: Boot the backend in dev and smoke-test**

```bash
docker compose down -v && docker compose up -d --build
docker compose logs -f backend | grep -E "(Started WorkforceApplication|ERROR)" | head -20
```
Expected: `Started WorkforceApplicationKt`. The 3 seed rooms should be present:
```bash
curl -s -X POST http://localhost:8080/api/auth/login \
  -H 'Content-Type: application/json' \
  -d '{"email":"admin@test.com","password":"password"}'
# extract accessToken, then:
curl -s http://localhost:8080/api/rooms -H "Authorization: Bearer $TOKEN" | jq
```
Expected: array of 3 seed rooms.

- [ ] **Step 3: No commit (verification only).**

---

## Phase 6 — Frontend API layer

### Task 14: Extend `lib/types/index.ts` with room/booking types

**Files:**
- Modify: `frontend/src/lib/types/index.ts`

> **Note:** types live in a `types/` directory (`frontend/src/lib/types/index.ts`), not a flat `types.ts`. Imports like `@/lib/types` resolve through the index. Append to the index file — do **not** create a new `types.ts` (it would collide with the directory).

- [ ] **Step 1: Read current file** to see existing types and the `PageResponse<T>` shape (specifically: it uses `data: T[]`, not `items`). Use the Read tool on `frontend/src/lib/types/index.ts`.

- [ ] **Step 2: Append:**

```ts
export interface Room {
  id: string
  name: string
  capacity: number
  location: string | null
  equipment: string[]
  isActive: boolean
}

export interface PersonBrief { id: string; fullName: string }
export interface RoomBrief { id: string; name: string }

export interface Booking {
  id: string
  title: string
  memo: string | null
  startAt: string   // ISO instant
  endAt: string
  room: RoomBrief
  host: PersonBrief
  attendees: PersonBrief[]
}
```

- [ ] **Step 3: Type-check** — `cd frontend && npx tsc --noEmit` → no errors.

- [ ] **Step 4: Commit**

```bash
git add frontend/src/lib/types/index.ts
git commit -m "feat(frontend): add Room and Booking types"
```

---

### Task 15: `lib/api/rooms.ts`

**Files:**
- Create: `frontend/src/lib/api/rooms.ts`

- [ ] **Step 1: Write the API module**

```ts
import { apiClient } from './client'
import { Room } from '../types'

export async function listRooms(activeOnly = true): Promise<Room[]> {
  const { data } = await apiClient.get<Room[]>('/api/rooms', { params: { active: activeOnly } })
  return data
}

export async function getRoom(id: string): Promise<Room> {
  const { data } = await apiClient.get<Room>(`/api/rooms/${id}`)
  return data
}

export async function createRoom(body: {
  name: string; capacity: number; location?: string; equipment?: string[]
}): Promise<Room> {
  const { data } = await apiClient.post<Room>('/api/rooms', body)
  return data
}

export async function updateRoom(id: string, body: Partial<{
  name: string; capacity: number; location: string; equipment: string[]; isActive: boolean
}>): Promise<Room> {
  const { data } = await apiClient.patch<Room>(`/api/rooms/${id}`, body)
  return data
}

export async function deleteRoom(id: string): Promise<void> {
  await apiClient.delete(`/api/rooms/${id}`)
}
```

- [ ] **Step 2: Type-check** — `cd frontend && npx tsc --noEmit`.

- [ ] **Step 3: Commit**

```bash
git add frontend/src/lib/api/rooms.ts
git commit -m "feat(frontend): add rooms API module"
```

---

### Task 16: `lib/api/bookings.ts`

**Files:**
- Create: `frontend/src/lib/api/bookings.ts`

- [ ] **Step 1: Write**

```ts
import { apiClient } from './client'
import { Booking } from '../types'

export async function listBookings(params: {
  start: string; end: string; roomId?: string
}): Promise<Booking[]> {
  const { data } = await apiClient.get<Booking[]>('/api/bookings', { params })
  return data
}

export async function listMyBookings(params: {
  start: string; end: string
}): Promise<Booking[]> {
  const { data } = await apiClient.get<Booking[]>('/api/bookings/me', { params })
  return data
}

export async function getBooking(id: string): Promise<Booking> {
  const { data } = await apiClient.get<Booking>(`/api/bookings/${id}`)
  return data
}

export async function createBooking(body: {
  roomId: string; title: string; memo?: string
  startAt: string; endAt: string; attendeeIds?: string[]
}): Promise<Booking> {
  const { data } = await apiClient.post<Booking>('/api/bookings', body)
  return data
}

export async function updateBooking(id: string, body: Partial<{
  roomId: string; title: string; memo: string
  startAt: string; endAt: string; attendeeIds: string[]
}>): Promise<Booking> {
  const { data } = await apiClient.patch<Booking>(`/api/bookings/${id}`, body)
  return data
}

export async function deleteBooking(id: string): Promise<void> {
  await apiClient.delete(`/api/bookings/${id}`)
}
```

- [ ] **Step 2: Type-check** — `cd frontend && npx tsc --noEmit`.

- [ ] **Step 3: Commit**

```bash
git add frontend/src/lib/api/bookings.ts
git commit -m "feat(frontend): add bookings API module"
```

---

### Task 17: `useRooms` hook

**Files:**
- Create: `frontend/src/lib/hooks/useRooms.ts`

- [ ] **Step 1: Write**

```ts
'use client'
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { listRooms, createRoom, updateRoom, deleteRoom } from '@/lib/api/rooms'

export function useRoomList(activeOnly = true) {
  return useQuery({
    queryKey: ['rooms', { activeOnly }],
    queryFn: () => listRooms(activeOnly),
  })
}

export function useCreateRoom() {
  const qc = useQueryClient()
  return useMutation({
    mutationFn: createRoom,
    onSuccess: () => qc.invalidateQueries({ queryKey: ['rooms'] }),
  })
}

export function useUpdateRoom(id: string) {
  const qc = useQueryClient()
  return useMutation({
    mutationFn: (body: Parameters<typeof updateRoom>[1]) => updateRoom(id, body),
    onSuccess: () => qc.invalidateQueries({ queryKey: ['rooms'] }),
  })
}

export function useDeleteRoom() {
  const qc = useQueryClient()
  return useMutation({
    mutationFn: deleteRoom,
    onSuccess: () => qc.invalidateQueries({ queryKey: ['rooms'] }),
  })
}
```

- [ ] **Step 2: Type-check** and **commit**

```bash
git add frontend/src/lib/hooks/useRooms.ts
git commit -m "feat(frontend): add useRooms hook"
```

---

### Task 18: `useBookings` hook

**Files:**
- Create: `frontend/src/lib/hooks/useBookings.ts`

- [ ] **Step 1: Write**

```ts
'use client'
import { useMutation, useQuery, useQueryClient } from '@tanstack/react-query'
import { listBookings, listMyBookings, createBooking, updateBooking, deleteBooking } from '@/lib/api/bookings'

export function useBookingsInRange(start: string, end: string, roomId?: string) {
  return useQuery({
    queryKey: ['bookings', { start, end, roomId }],
    queryFn: () => listBookings({ start, end, roomId }),
    enabled: !!start && !!end,
    staleTime: 60_000,
  })
}

export function useMyBookings(start: string, end: string) {
  return useQuery({
    queryKey: ['bookings', 'me', { start, end }],
    queryFn: () => listMyBookings({ start, end }),
    enabled: !!start && !!end,
    staleTime: 60_000,
  })
}

export function useCreateBooking() {
  const qc = useQueryClient()
  return useMutation({
    mutationFn: createBooking,
    onSuccess: () => qc.invalidateQueries({ queryKey: ['bookings'] }),
  })
}

export function useUpdateBooking(id: string) {
  const qc = useQueryClient()
  return useMutation({
    mutationFn: (body: Parameters<typeof updateBooking>[1]) => updateBooking(id, body),
    onSuccess: () => qc.invalidateQueries({ queryKey: ['bookings'] }),
  })
}

export function useDeleteBooking() {
  const qc = useQueryClient()
  return useMutation({
    mutationFn: deleteBooking,
    onSuccess: () => qc.invalidateQueries({ queryKey: ['bookings'] }),
  })
}
```

- [ ] **Step 2: Type-check** and **commit**

```bash
git add frontend/src/lib/hooks/useBookings.ts
git commit -m "feat(frontend): add useBookings hook"
```

---

## Phase 7 — Frontend NavBar Integration

### Task 19: Add `회의실` and `회의실 관리` links to `NavBar.tsx`

**Files:**
- Modify: `frontend/src/components/layout/NavBar.tsx`

- [ ] **Step 1: Open `NavBar.tsx` and locate the existing nav links block.** It currently contains `직원`, `프로젝트` in the always-visible group and `할당`/`스킬`/`대시보드` inside the `{isAdmin && (...)}` block.

- [ ] **Step 2: Add `회의실` to the always-visible group** — after `<NavLink href="/projects">프로젝트</NavLink>`:

```tsx
<NavLink href="/bookings">회의실</NavLink>
```

- [ ] **Step 3: Add `회의실 관리` inside the `{isAdmin && (<>...</>)}` block** — alongside `할당`, `스킬`, `대시보드`:

```tsx
<NavLink href="/admin/rooms">회의실 관리</NavLink>
```

- [ ] **Step 4: Type-check** — `cd frontend && npx tsc --noEmit`.

- [ ] **Step 5: Smoke-check in browser** — `docker compose up -d frontend` (already running from Task 13), open http://localhost:3000, login as admin, verify both links appear in the nav; logout, login as employee, verify only `회의실` appears.

- [ ] **Step 6: Commit**

```bash
git add frontend/src/components/layout/NavBar.tsx
git commit -m "feat(frontend): add 회의실 and 회의실 관리 links to NavBar"
```

---

## Phase 8 — Frontend Admin Rooms Page

### Task 20: `/admin/rooms` page

**Files:**
- Create: `frontend/src/app/admin/rooms/page.tsx`

This is a self-contained CRUD page. List rooms in a table, edit inline or via modal, create via "+ 새 회의실" button. Use existing primitives (`Card`, `Button`, `Input`, `Badge` if present) from `@/components/ui/primitives` — read that module first to see what's available.

- [ ] **Step 1: Read available primitives** — primitives live in the directory `frontend/src/components/ui/primitives/` (one file per primitive: `Button.tsx`, `Input.tsx`, `Card.tsx`, `Badge.tsx`, `Select.tsx`, etc.). List the directory and read whichever ones you'll use. Do NOT introduce new UI primitives.

- [ ] **Step 2: Write `page.tsx`** with this rough shape:

```tsx
'use client'
import { useState } from 'react'
import { useRoomList, useCreateRoom, useUpdateRoom, useDeleteRoom } from '@/lib/hooks/useRooms'
import { Room } from '@/lib/types'
// import whatever primitives exist (Card, Button, Input, etc.)

export default function AdminRoomsPage() {
  const [showInactive, setShowInactive] = useState(false)
  const { data: rooms = [], isLoading } = useRoomList(!showInactive)
  const [editing, setEditing] = useState<Room | null>(null)
  const [creating, setCreating] = useState(false)

  if (isLoading) return <p>로딩…</p>

  return (
    <div className="space-y-4">
      <header className="flex items-center justify-between">
        <h1 className="text-2xl font-semibold">회의실 관리</h1>
        <div className="flex items-center gap-3">
          <label className="text-sm flex items-center gap-2">
            <input type="checkbox" checked={showInactive} onChange={(e) => setShowInactive(e.target.checked)} />
            비활성 포함
          </label>
          <button onClick={() => setCreating(true)} className="rounded bg-accent text-white px-3 py-1.5 text-sm">+ 새 회의실</button>
        </div>
      </header>

      <table className="w-full text-sm">
        <thead className="text-left text-muted-foreground">
          <tr><th className="py-2">이름</th><th>수용</th><th>위치</th><th>장비</th><th>상태</th><th></th></tr>
        </thead>
        <tbody>
          {rooms.map(r => (
            <tr key={r.id} className="border-t border-border">
              <td className="py-2">{r.name}</td>
              <td>{r.capacity}</td>
              <td>{r.location ?? '—'}</td>
              <td>{r.equipment.join(', ')}</td>
              <td>{r.isActive ? '활성' : '비활성'}</td>
              <td>
                <button onClick={() => setEditing(r)} className="text-xs underline">수정</button>
                {r.isActive && <DeleteButton id={r.id} />}
              </td>
            </tr>
          ))}
        </tbody>
      </table>

      {creating && <RoomFormModal onClose={() => setCreating(false)} />}
      {editing && <RoomFormModal room={editing} onClose={() => setEditing(null)} />}
    </div>
  )
}

function DeleteButton({ id }: { id: string }) {
  const del = useDeleteRoom()
  return (
    <button
      onClick={() => { if (confirm('정말 비활성화하시겠어요?')) del.mutate(id) }}
      className="text-xs underline text-destructive ml-2"
    >비활성화</button>
  )
}

function RoomFormModal({ room, onClose }: { room?: Room; onClose: () => void }) {
  const isEdit = !!room
  const [name, setName] = useState(room?.name ?? '')
  const [capacity, setCapacity] = useState(room?.capacity ?? 4)
  const [location, setLocation] = useState(room?.location ?? '')
  const [equipment, setEquipment] = useState(room?.equipment.join(', ') ?? '')

  const create = useCreateRoom()
  const update = useUpdateRoom(room?.id ?? '')

  async function submit(e: React.FormEvent) {
    e.preventDefault()
    const body = {
      name, capacity, location: location || undefined,
      equipment: equipment.split(',').map(s => s.trim()).filter(Boolean),
    }
    if (isEdit) await update.mutateAsync(body)
    else await create.mutateAsync(body)
    onClose()
  }

  return (
    <div className="fixed inset-0 bg-black/40 flex items-center justify-center z-50">
      <form onSubmit={submit} className="bg-card rounded-lg p-6 w-[420px] space-y-3">
        <h2 className="text-lg font-semibold">{isEdit ? '회의실 수정' : '새 회의실'}</h2>
        <label className="block text-sm">이름
          <input value={name} onChange={e => setName(e.target.value)} required maxLength={100}
                 className="block w-full mt-1 border border-border rounded px-2 py-1" />
        </label>
        <label className="block text-sm">수용 인원
          <input type="number" value={capacity} min={1} onChange={e => setCapacity(parseInt(e.target.value, 10))}
                 className="block w-full mt-1 border border-border rounded px-2 py-1" />
        </label>
        <label className="block text-sm">위치
          <input value={location} onChange={e => setLocation(e.target.value)} maxLength={200}
                 className="block w-full mt-1 border border-border rounded px-2 py-1" />
        </label>
        <label className="block text-sm">장비 (쉼표 구분)
          <input value={equipment} onChange={e => setEquipment(e.target.value)}
                 className="block w-full mt-1 border border-border rounded px-2 py-1" />
        </label>
        <div className="flex justify-end gap-2 pt-2">
          <button type="button" onClick={onClose} className="text-sm">취소</button>
          <button type="submit" className="text-sm bg-accent text-white px-3 py-1.5 rounded">저장</button>
        </div>
      </form>
    </div>
  )
}
```

> **Note on styling:** match existing pages' visual style by referencing one existing admin page (e.g. `frontend/src/app/admin/skills/page.tsx` if it exists). Adjust class names accordingly. The exact classes here are illustrative; the goal is functional behaviour.

- [ ] **Step 3: Type-check** — `cd frontend && npx tsc --noEmit`.

- [ ] **Step 4: Smoke-test in browser** — login as admin, navigate to `/admin/rooms`, verify the 3 seed rooms appear, create a new one, edit it, deactivate it, toggle 비활성 포함 to see deactivated.

- [ ] **Step 5: Commit**

```bash
git add frontend/src/app/admin/rooms/page.tsx
git commit -m "feat(frontend): add /admin/rooms management page"
```

---

## Phase 9 — Booking Modals (used by calendar)

### Task 21: `AttendeeMultiSelect` component

**Files:**
- Create: `frontend/src/components/booking/AttendeeMultiSelect.tsx`

A simple typeahead-style picker reusing the existing employee API. Read `frontend/src/lib/api/employees.ts` to confirm `listEmployees({ search })` exists and accepts a search param (it does).

- [ ] **Step 1: Write**

```tsx
'use client'
import { useEffect, useState } from 'react'
import { listEmployees } from '@/lib/api/employees'
import { EmployeeSummary } from '@/lib/types'

export interface AttendeeMultiSelectProps {
  value: { id: string; fullName: string }[]
  onChange: (next: { id: string; fullName: string }[]) => void
}

export default function AttendeeMultiSelect({ value, onChange }: AttendeeMultiSelectProps) {
  const [query, setQuery] = useState('')
  const [results, setResults] = useState<EmployeeSummary[]>([])

  useEffect(() => {
    if (!query) { setResults([]); return }
    const handle = setTimeout(async () => {
      const page = await listEmployees({ search: query, pageSize: 8 })
      setResults(page.data)   // PageResponse<T> uses `data: T[]`, NOT `items`
    }, 200)
    return () => clearTimeout(handle)
  }, [query])

  function add(emp: EmployeeSummary) {
    if (value.some(v => v.id === emp.id)) return
    onChange([...value, { id: emp.id, fullName: emp.fullName }])
    setQuery('')
    setResults([])
  }

  return (
    <div className="space-y-2">
      <div className="flex flex-wrap gap-1">
        {value.map(v => (
          <span key={v.id} className="bg-muted text-xs rounded px-2 py-0.5 flex items-center gap-1">
            {v.fullName}
            <button type="button" onClick={() => onChange(value.filter(x => x.id !== v.id))}>×</button>
          </span>
        ))}
      </div>
      <input
        value={query}
        onChange={(e) => setQuery(e.target.value)}
        placeholder="이름/이메일로 검색"
        className="w-full border border-border rounded px-2 py-1 text-sm"
      />
      {results.length > 0 && (
        <ul className="border border-border rounded max-h-40 overflow-auto">
          {results.map(r => (
            <li key={r.id}>
              <button type="button" onClick={() => add(r)}
                className="w-full text-left px-2 py-1 text-sm hover:bg-muted">
                {r.fullName} <span className="text-muted-foreground">({r.department})</span>
              </button>
            </li>
          ))}
        </ul>
      )}
    </div>
  )
}
```

> **Note:** confirm `EmployeeSummary` has `id`, `fullName`, `department` fields (it does — see `frontend/src/lib/types/index.ts`). The `PageResponse<T>` wrapper uses `data: T[]` (NOT `items`) — already reflected above.

- [ ] **Step 2: Type-check** and **commit**

```bash
git add frontend/src/components/booking/AttendeeMultiSelect.tsx
git commit -m "feat(frontend): AttendeeMultiSelect using employee search"
```

---

### Task 22: `BookingFormModal` (create + edit)

**Files:**
- Create: `frontend/src/components/booking/BookingFormModal.tsx`

- [ ] **Step 1: Write**

```tsx
'use client'
import { useState } from 'react'
import { useRoomList } from '@/lib/hooks/useRooms'
import { useCreateBooking, useUpdateBooking } from '@/lib/hooks/useBookings'
import { Booking } from '@/lib/types'
import AttendeeMultiSelect from './AttendeeMultiSelect'

export interface BookingFormModalProps {
  initial?: Partial<Booking> & { roomId?: string }
  editingId?: string
  onClose: () => void
}

// Convert ISO instant <-> "yyyy-MM-ddTHH:mm" for <input type="datetime-local">.
// The user inputs local time (Asia/Seoul). We assume the user is in KST; the
// input value is interpreted as local time then converted to UTC for the API.
function isoToLocal(iso?: string): string {
  if (!iso) return ''
  const d = new Date(iso)
  const pad = (n: number) => n.toString().padStart(2, '0')
  return `${d.getFullYear()}-${pad(d.getMonth() + 1)}-${pad(d.getDate())}T${pad(d.getHours())}:${pad(d.getMinutes())}`
}
function localToIso(local: string): string {
  return new Date(local).toISOString()
}

export default function BookingFormModal({ initial, editingId, onClose }: BookingFormModalProps) {
  const { data: rooms = [] } = useRoomList(true)
  const create = useCreateBooking()
  const update = useUpdateBooking(editingId ?? '')

  const [roomId, setRoomId] = useState(initial?.room?.id ?? initial?.roomId ?? '')
  const [title, setTitle] = useState(initial?.title ?? '')
  const [memo, setMemo] = useState(initial?.memo ?? '')
  const [startLocal, setStartLocal] = useState(isoToLocal(initial?.startAt))
  const [endLocal, setEndLocal] = useState(isoToLocal(initial?.endAt))
  const [attendees, setAttendees] = useState(initial?.attendees ?? [])
  const [error, setError] = useState<string | null>(null)

  async function submit(e: React.FormEvent) {
    e.preventDefault()
    setError(null)
    if (new Date(endLocal) <= new Date(startLocal)) {
      setError('종료 시간은 시작 시간보다 늦어야 합니다.')
      return
    }
    const body = {
      roomId, title, memo: memo || undefined,
      startAt: localToIso(startLocal), endAt: localToIso(endLocal),
      attendeeIds: attendees.map(a => a.id),
    }
    try {
      if (editingId) await update.mutateAsync(body)
      else await create.mutateAsync(body)
      onClose()
    } catch (e: any) {
      const status = e.response?.status
      const message = e.response?.data?.message ?? '알 수 없는 오류'
      if (status === 409) setError(message)
      else if (status === 400) setError(message)
      else if (status === 403) { setError('권한이 없습니다'); setTimeout(onClose, 1500) }
      else setError(message)
    }
  }

  return (
    <div className="fixed inset-0 bg-black/40 flex items-center justify-center z-50">
      <form onSubmit={submit} className="bg-card rounded-lg p-6 w-[480px] space-y-3">
        <h2 className="text-lg font-semibold">{editingId ? '예약 수정' : '새 예약'}</h2>
        {error && <p className="text-sm text-destructive">{error}</p>}
        <label className="block text-sm">회의실
          <select value={roomId} onChange={e => setRoomId(e.target.value)} required
                  className="block w-full mt-1 border border-border rounded px-2 py-1">
            <option value="">선택…</option>
            {rooms.map(r => <option key={r.id} value={r.id}>{r.name}</option>)}
          </select>
        </label>
        <label className="block text-sm">제목
          <input value={title} onChange={e => setTitle(e.target.value)} required maxLength={200}
                 className="block w-full mt-1 border border-border rounded px-2 py-1" />
        </label>
        <div className="grid grid-cols-2 gap-2">
          <label className="block text-sm">시작
            <input type="datetime-local" step={1800} value={startLocal} onChange={e => setStartLocal(e.target.value)} required
                   className="block w-full mt-1 border border-border rounded px-2 py-1" />
          </label>
          <label className="block text-sm">종료
            <input type="datetime-local" step={1800} value={endLocal} onChange={e => setEndLocal(e.target.value)} required
                   className="block w-full mt-1 border border-border rounded px-2 py-1" />
          </label>
        </div>
        <label className="block text-sm">메모
          <textarea value={memo} onChange={e => setMemo(e.target.value)} rows={3}
                    className="block w-full mt-1 border border-border rounded px-2 py-1" />
        </label>
        <div className="text-sm">
          <p className="mb-1">참석자</p>
          <AttendeeMultiSelect value={attendees} onChange={setAttendees} />
        </div>
        <div className="flex justify-end gap-2 pt-2">
          <button type="button" onClick={onClose} className="text-sm">취소</button>
          <button type="submit" className="text-sm bg-accent text-white px-3 py-1.5 rounded">저장</button>
        </div>
      </form>
    </div>
  )
}
```

- [ ] **Step 2: Type-check** and **commit**

```bash
git add frontend/src/components/booking/BookingFormModal.tsx
git commit -m "feat(frontend): BookingFormModal with conflict handling"
```

---

### Task 23: `BookingDetailModal`

**Files:**
- Create: `frontend/src/components/booking/BookingDetailModal.tsx`

- [ ] **Step 1: Write**

```tsx
'use client'
import { useState } from 'react'
import { Booking } from '@/lib/types'
import { useAuth } from '@/lib/hooks/useAuth'
import { useDeleteBooking } from '@/lib/hooks/useBookings'
import BookingFormModal from './BookingFormModal'

export default function BookingDetailModal({ booking, onClose }: { booking: Booking; onClose: () => void }) {
  const { user, isAdmin } = useAuth()
  const canEdit = isAdmin || user?.employeeId === booking.host.id
  const del = useDeleteBooking()
  const [editing, setEditing] = useState(false)

  if (editing) return <BookingFormModal initial={booking} editingId={booking.id} onClose={onClose} />

  async function cancel() {
    if (!confirm('정말 취소하시겠어요?')) return
    await del.mutateAsync(booking.id)
    onClose()
  }

  const fmt = (iso: string) => new Date(iso).toLocaleString('ko-KR', { timeZone: 'Asia/Seoul' })

  return (
    <div className="fixed inset-0 bg-black/40 flex items-center justify-center z-50">
      <div className="bg-card rounded-lg p-6 w-[440px] space-y-3">
        <h2 className="text-lg font-semibold">{booking.title}</h2>
        <dl className="text-sm space-y-1">
          <div><dt className="inline text-muted-foreground">회의실: </dt><dd className="inline">{booking.room.name}</dd></div>
          <div><dt className="inline text-muted-foreground">시간: </dt><dd className="inline">{fmt(booking.startAt)} – {fmt(booking.endAt)}</dd></div>
          <div><dt className="inline text-muted-foreground">예약자: </dt><dd className="inline">{booking.host.fullName}</dd></div>
          {booking.attendees.length > 0 && (
            <div><dt className="inline text-muted-foreground">참석자: </dt>
                 <dd className="inline">{booking.attendees.map(a => a.fullName).join(', ')}</dd></div>
          )}
          {booking.memo && (
            <div><dt className="inline text-muted-foreground">메모: </dt><dd className="inline whitespace-pre-wrap">{booking.memo}</dd></div>
          )}
        </dl>
        <div className="flex justify-end gap-2 pt-2">
          <button onClick={onClose} className="text-sm">닫기</button>
          {canEdit && <button onClick={() => setEditing(true)} className="text-sm">수정</button>}
          {canEdit && <button onClick={cancel} className="text-sm text-destructive">취소</button>}
        </div>
      </div>
    </div>
  )
}
```

- [ ] **Step 2: Verify `useAuth` exposes `employeeId`** — `cat frontend/src/lib/hooks/useAuth.ts` to confirm; adjust property name if different.

- [ ] **Step 3: Type-check** and **commit**

```bash
git add frontend/src/components/booking/BookingDetailModal.tsx
git commit -m "feat(frontend): BookingDetailModal with role-gated edit/cancel"
```

---

## Phase 10 — Calendar Views

### Task 24: `ViewToggle` + `DateNavigator`

**Files:**
- Create: `frontend/src/components/booking/ViewToggle.tsx`
- Create: `frontend/src/components/booking/DateNavigator.tsx`

- [ ] **Step 1: Write `ViewToggle.tsx`**

```tsx
'use client'
export type CalendarView = 'day' | 'week'

export default function ViewToggle({ value, onChange }: { value: CalendarView; onChange: (v: CalendarView) => void }) {
  return (
    <div className="inline-flex border border-border rounded overflow-hidden text-sm">
      {(['day', 'week'] as const).map(v => (
        <button key={v}
          className={`px-3 py-1 ${value === v ? 'bg-accent text-white' : 'bg-card text-foreground'}`}
          onClick={() => onChange(v)}>
          {v === 'day' ? '일' : '주'}
        </button>
      ))}
    </div>
  )
}
```

- [ ] **Step 2: Write `DateNavigator.tsx`**

```tsx
'use client'
import { CalendarView } from './ViewToggle'

export default function DateNavigator({ date, view, onChange }: {
  date: Date; view: CalendarView; onChange: (d: Date) => void
}) {
  function shift(direction: -1 | 1) {
    const next = new Date(date)
    if (view === 'day') next.setDate(next.getDate() + direction)
    else next.setDate(next.getDate() + 7 * direction)
    onChange(next)
  }
  const label = view === 'day'
    ? date.toLocaleDateString('ko-KR', { timeZone: 'Asia/Seoul', year: 'numeric', month: 'long', day: 'numeric', weekday: 'short' })
    : (() => {
        const monday = new Date(date); const dow = monday.getDay() || 7; monday.setDate(monday.getDate() - (dow - 1))
        const sunday = new Date(monday); sunday.setDate(sunday.getDate() + 6)
        const f = (d: Date) => d.toLocaleDateString('ko-KR', { timeZone: 'Asia/Seoul', month: 'short', day: 'numeric' })
        return `${f(monday)} – ${f(sunday)}`
      })()
  return (
    <div className="flex items-center gap-2 text-sm">
      <button onClick={() => shift(-1)} aria-label="이전" className="px-2 py-1 border border-border rounded">←</button>
      <button onClick={() => onChange(new Date())} className="px-2 py-1 border border-border rounded">오늘</button>
      <button onClick={() => shift(1)} aria-label="다음" className="px-2 py-1 border border-border rounded">→</button>
      <span className="ml-2 font-medium">{label}</span>
    </div>
  )
}
```

- [ ] **Step 3: Type-check** and **commit**

```bash
git add frontend/src/components/booking/ViewToggle.tsx \
        frontend/src/components/booking/DateNavigator.tsx
git commit -m "feat(frontend): ViewToggle and DateNavigator components"
```

---

### Task 25: `BookingBlock` shared component

**Files:**
- Create: `frontend/src/components/booking/BookingBlock.tsx`

- [ ] **Step 1: Write**

```tsx
'use client'
import { Booking } from '@/lib/types'

// Calendar grid uses 24 rows of 1 hour each, but the row span is computed in 30-minute units
// so we get 30-min resolution while keeping major hour rows.
// Row index 1 = 00:00–00:30, 2 = 00:30–01:00, ..., 48 = 23:30–24:00. (CSS grid-row is 1-indexed.)
function rowStart(iso: string): number {
  const d = new Date(iso)
  const hkst = d.toLocaleString('en-US', { timeZone: 'Asia/Seoul', hour: '2-digit', minute: '2-digit', hour12: false })
  const [h, m] = hkst.split(':').map(Number)
  return Math.floor((h * 60 + m) / 30) + 1
}

export default function BookingBlock({
  booking, columnStart, onClick,
}: {
  booking: Booking
  columnStart: number   // 1-indexed grid column
  onClick: () => void
}) {
  const start = rowStart(booking.startAt)
  const end = rowStart(booking.endAt)
  const span = Math.max(1, end - start)
  return (
    <button
      onClick={onClick}
      role="button"
      aria-label={`${booking.title}, ${new Date(booking.startAt).toLocaleString('ko-KR', { timeZone: 'Asia/Seoul' })}`}
      style={{ gridRow: `${start} / span ${span}`, gridColumn: columnStart }}
      className="m-0.5 rounded bg-accent/80 text-white text-xs px-2 py-1 text-left overflow-hidden hover:bg-accent"
    >
      <div className="font-medium truncate">{booking.title}</div>
      <div className="opacity-80 truncate">{booking.host.fullName}</div>
    </button>
  )
}
```

- [ ] **Step 2: Type-check** and **commit**

```bash
git add frontend/src/components/booking/BookingBlock.tsx
git commit -m "feat(frontend): BookingBlock with grid-row positioning"
```

---

### Task 26: `DayRoomGrid` view

**Files:**
- Create: `frontend/src/components/booking/DayRoomGrid.tsx`

- [ ] **Step 1: Write**

```tsx
'use client'
import { Room, Booking } from '@/lib/types'
import BookingBlock from './BookingBlock'

const HOURS = Array.from({ length: 24 }, (_, i) => i)

export default function DayRoomGrid({
  date, rooms, bookings, onCellClick, onBookingClick,
}: {
  date: Date
  rooms: Room[]
  bookings: Booking[]
  onCellClick: (roomId: string, hour: number) => void
  onBookingClick: (b: Booking) => void
}) {
  // Group bookings by roomId for fast lookup
  const byRoom = new Map<string, Booking[]>()
  bookings.forEach(b => {
    const list = byRoom.get(b.room.id) ?? []
    list.push(b)
    byRoom.set(b.room.id, list)
  })

  return (
    <div className="border border-border rounded overflow-auto" role="grid"
         aria-label={`${date.toLocaleDateString('ko-KR')} 회의실 캘린더`}>
      <div className="grid" style={{ gridTemplateColumns: `60px repeat(${rooms.length}, minmax(140px, 1fr))` }}>
        {/* Header row */}
        <div className="sticky top-0 bg-card border-b border-border h-8" />
        {rooms.map(r => (
          <div key={r.id} className="sticky top-0 bg-card border-b border-border px-2 py-1 text-sm font-medium">
            {r.name}
          </div>
        ))}
        {/* Time column + room columns: each hour = 2 grid rows of 30 min */}
        <div className="grid"
             style={{ gridTemplateRows: `repeat(48, 1.2rem)`, gridColumn: '1 / -1', gridTemplateColumns: `60px repeat(${rooms.length}, minmax(140px, 1fr))` }}>
          {HOURS.map(h => (
            <div key={h} className="text-xs text-muted-foreground text-right pr-2"
                 style={{ gridRow: `${h * 2 + 1} / span 2`, gridColumn: 1 }}>
              {h.toString().padStart(2, '0')}:00
            </div>
          ))}
          {rooms.map((room, idx) => (
            <RoomColumn key={room.id} room={room} columnStart={idx + 2}
                        bookings={byRoom.get(room.id) ?? []}
                        onCellClick={(hour) => onCellClick(room.id, hour)}
                        onBookingClick={onBookingClick} />
          ))}
        </div>
      </div>
    </div>
  )
}

function RoomColumn({ room, columnStart, bookings, onCellClick, onBookingClick }: {
  room: Room; columnStart: number; bookings: Booking[]
  onCellClick: (hour: number) => void; onBookingClick: (b: Booking) => void
}) {
  return (
    <>
      {HOURS.map(h => (
        <button key={h} onClick={() => onCellClick(h)}
                role="gridcell" aria-label={`${room.name} ${h}:00`}
                className="border-t border-l border-border hover:bg-muted/40 text-left"
                style={{ gridRow: `${h * 2 + 1} / span 2`, gridColumn: columnStart }}>
        </button>
      ))}
      {bookings.map(b => (
        <BookingBlock key={b.id} booking={b} columnStart={columnStart} onClick={() => onBookingClick(b)} />
      ))}
    </>
  )
}
```

- [ ] **Step 2: Type-check** and **commit**

```bash
git add frontend/src/components/booking/DayRoomGrid.tsx
git commit -m "feat(frontend): DayRoomGrid time×room CSS grid"
```

---

### Task 27: `WeekCalendar` + `RoomFilterDropdown`

**Files:**
- Create: `frontend/src/components/booking/WeekCalendar.tsx`
- Create: `frontend/src/components/booking/RoomFilterDropdown.tsx`

- [ ] **Step 1: Write `RoomFilterDropdown.tsx`**

```tsx
'use client'
import { Room } from '@/lib/types'

export default function RoomFilterDropdown({
  rooms, value, onChange,
}: { rooms: Room[]; value: string; onChange: (id: string) => void }) {
  return (
    <select value={value} onChange={e => onChange(e.target.value)}
            className="text-sm border border-border rounded px-2 py-1">
      <option value="">전체 회의실</option>
      {rooms.map(r => <option key={r.id} value={r.id}>{r.name}</option>)}
    </select>
  )
}
```

- [ ] **Step 2: Write `WeekCalendar.tsx`** — similar grid logic but columns are weekdays. Builds 7 day columns; click a cell to open the form with that time + the room currently selected by the filter.

```tsx
'use client'
import { Fragment } from 'react'
import { Booking } from '@/lib/types'
import BookingBlock from './BookingBlock'

const HOURS = Array.from({ length: 24 }, (_, i) => i)
const WEEKDAY_LABELS = ['월', '화', '수', '목', '금', '토', '일']

function startOfWeek(d: Date): Date {
  const monday = new Date(d)
  const dow = monday.getDay() || 7
  monday.setDate(monday.getDate() - (dow - 1))
  monday.setHours(0, 0, 0, 0)
  return monday
}

export default function WeekCalendar({
  date, bookings, onCellClick, onBookingClick,
}: {
  date: Date
  bookings: Booking[]
  onCellClick: (day: Date, hour: number) => void
  onBookingClick: (b: Booking) => void
}) {
  const monday = startOfWeek(date)
  const days = Array.from({ length: 7 }, (_, i) => {
    const d = new Date(monday); d.setDate(d.getDate() + i); return d
  })

  // Group bookings by yyyy-mm-dd (KST)
  const byDate = new Map<string, Booking[]>()
  bookings.forEach(b => {
    const key = new Date(b.startAt).toLocaleDateString('en-CA', { timeZone: 'Asia/Seoul' })
    const list = byDate.get(key) ?? []
    list.push(b); byDate.set(key, list)
  })

  return (
    <div className="border border-border rounded overflow-auto" role="grid">
      <div className="grid" style={{ gridTemplateColumns: `60px repeat(7, minmax(120px, 1fr))` }}>
        <div className="sticky top-0 bg-card border-b border-border h-8" />
        {days.map((d, i) => (
          <div key={i} className="sticky top-0 bg-card border-b border-border px-2 py-1 text-sm font-medium">
            {WEEKDAY_LABELS[i]} {d.getDate()}
          </div>
        ))}
        <div className="grid"
             style={{ gridTemplateRows: `repeat(48, 1.2rem)`, gridColumn: '1 / -1', gridTemplateColumns: `60px repeat(7, minmax(120px, 1fr))` }}>
          {HOURS.map(h => (
            <div key={h} className="text-xs text-muted-foreground text-right pr-2"
                 style={{ gridRow: `${h * 2 + 1} / span 2`, gridColumn: 1 }}>
              {h.toString().padStart(2, '0')}:00
            </div>
          ))}
          {days.map((d, di) => {
            const key = d.toLocaleDateString('en-CA', { timeZone: 'Asia/Seoul' })
            const dayBookings = byDate.get(key) ?? []
            // Use React.Fragment with a key to silence the missing-key warning
            // (raw <> fragments cannot take a key). Task 28 Step 5 gates on no console errors.
            return (
              <Fragment key={`col-${di}`}>
                {HOURS.map(h => (
                  <button key={`${di}-${h}`} onClick={() => onCellClick(d, h)}
                          role="gridcell"
                          className="border-t border-l border-border hover:bg-muted/40 text-left"
                          style={{ gridRow: `${h * 2 + 1} / span 2`, gridColumn: di + 2 }} />
                ))}
                {dayBookings.map(b => (
                  <BookingBlock key={b.id} booking={b} columnStart={di + 2}
                                onClick={() => onBookingClick(b)} />
                ))}
              </Fragment>
            )
          })}
        </div>
      </div>
    </div>
  )
}
```

- [ ] **Step 3: Type-check** and **commit**

```bash
git add frontend/src/components/booking/WeekCalendar.tsx \
        frontend/src/components/booking/RoomFilterDropdown.tsx
git commit -m "feat(frontend): WeekCalendar and RoomFilterDropdown"
```

---

## Phase 11 — Main `/bookings` Page (orchestration)

### Task 28: `/bookings` page

**Files:**
- Create: `frontend/src/app/bookings/page.tsx`

- [ ] **Step 1: Write**

```tsx
'use client'
import { useMemo, useState } from 'react'
import { Booking, Room } from '@/lib/types'
import { useRoomList } from '@/lib/hooks/useRooms'
import { useBookingsInRange } from '@/lib/hooks/useBookings'
import ViewToggle, { CalendarView } from '@/components/booking/ViewToggle'
import DateNavigator from '@/components/booking/DateNavigator'
import DayRoomGrid from '@/components/booking/DayRoomGrid'
import WeekCalendar from '@/components/booking/WeekCalendar'
import RoomFilterDropdown from '@/components/booking/RoomFilterDropdown'
import BookingFormModal from '@/components/booking/BookingFormModal'
import BookingDetailModal from '@/components/booking/BookingDetailModal'

function startOfDayKST(d: Date): Date {
  const x = new Date(d)
  x.setHours(0, 0, 0, 0)
  return x
}
function startOfWeekKST(d: Date): Date {
  const monday = startOfDayKST(d)
  const dow = monday.getDay() || 7
  monday.setDate(monday.getDate() - (dow - 1))
  return monday
}

export default function BookingsPage() {
  const [view, setView] = useState<CalendarView>('day')
  const [date, setDate] = useState(() => new Date())
  const [filterRoomId, setFilterRoomId] = useState('')
  const [formInitial, setFormInitial] = useState<{ roomId?: string; startAt?: string; endAt?: string } | null>(null)
  const [detail, setDetail] = useState<Booking | null>(null)

  const { data: rooms = [] } = useRoomList(true)

  const { start, end } = useMemo(() => {
    if (view === 'day') {
      const s = startOfDayKST(date); const e = new Date(s); e.setDate(e.getDate() + 1)
      return { start: s.toISOString(), end: e.toISOString() }
    } else {
      const s = startOfWeekKST(date); const e = new Date(s); e.setDate(e.getDate() + 7)
      return { start: s.toISOString(), end: e.toISOString() }
    }
  }, [date, view])

  const { data: bookings = [] } = useBookingsInRange(start, end, view === 'week' ? (filterRoomId || undefined) : undefined)

  function handleCellClickDay(roomId: string, hour: number) {
    const s = startOfDayKST(date); s.setHours(hour, 0, 0, 0)
    const e = new Date(s); e.setHours(hour + 1, 0, 0, 0)
    setFormInitial({ roomId, startAt: s.toISOString(), endAt: e.toISOString() })
  }
  function handleCellClickWeek(day: Date, hour: number) {
    const s = new Date(day); s.setHours(hour, 0, 0, 0)
    const e = new Date(s); e.setHours(hour + 1, 0, 0, 0)
    setFormInitial({ roomId: filterRoomId || undefined, startAt: s.toISOString(), endAt: e.toISOString() })
  }

  return (
    <div className="space-y-4">
      <header className="flex flex-wrap items-center justify-between gap-3">
        <h1 className="text-2xl font-semibold">회의실 예약</h1>
        <div className="flex items-center gap-3">
          <DateNavigator date={date} view={view} onChange={setDate} />
          <ViewToggle value={view} onChange={setView} />
          {view === 'week' && <RoomFilterDropdown rooms={rooms} value={filterRoomId} onChange={setFilterRoomId} />}
          <button onClick={() => setFormInitial({})}
                  className="rounded bg-accent text-white px-3 py-1.5 text-sm">+ 예약하기</button>
        </div>
      </header>

      {view === 'day'
        ? <DayRoomGrid date={date} rooms={rooms} bookings={bookings}
                       onCellClick={handleCellClickDay} onBookingClick={setDetail} />
        : <WeekCalendar date={date} bookings={bookings}
                        onCellClick={handleCellClickWeek} onBookingClick={setDetail} />}

      {formInitial && (
        <BookingFormModal
          initial={{ roomId: formInitial.roomId, startAt: formInitial.startAt, endAt: formInitial.endAt }}
          onClose={() => setFormInitial(null)}
        />
      )}
      {detail && <BookingDetailModal booking={detail} onClose={() => setDetail(null)} />}
    </div>
  )
}
```

- [ ] **Step 2: Type-check** — `cd frontend && npx tsc --noEmit`.

- [ ] **Step 3: Smoke-test in browser** (Manual verification — critical step)

Start everything: `docker compose up -d`.

  - Login as `admin@test.com` / `password`.
  - Navigate to `/bookings`. Verify Day view shows 3 seed rooms as columns, 24 time rows.
  - Click an empty 14:00 cell under "본관 301호" → form modal pre-filled with room + 14:00–15:00. Add title "Test" + memo. Save. Block appears on the grid.
  - Toggle to Week view → same booking visible at the right day + hour.
  - In Week view, use room filter dropdown to filter; verify only that room's bookings show.
  - Click the booking block → detail modal. Click "수정" → form pre-filled. Change end time to 16:00. Save. Block now spans 14:00–16:00.
  - Open detail again → "취소" → confirm → block disappears.
  - Create a booking from 14:00–15:00. Logout, login as `employee@test.com`. Try to create another booking 14:30–15:30 in the same room → form should show 409 toast "해당 시간에 이미 다른 예약이 있어요" and modal stays open.

If any of the above fails, fix before committing.

- [ ] **Step 4: Commit**

```bash
git add frontend/src/app/bookings/page.tsx
git commit -m "feat(frontend): main /bookings calendar page"
```

---

## Phase 12 — E2E Test

### Task 29: Playwright spec `bookings.spec.ts`

**Files:**
- Create: `frontend/e2e/bookings.spec.ts`

- [ ] **Step 1: Look at one existing spec to confirm helpers** — read `frontend/e2e/admin.spec.ts` to see how login is done; replicate that pattern.

- [ ] **Step 2: Write the spec** — adjust selectors to whatever the rendered DOM actually exposes (Tailwind class selectors aren't stable; prefer text content or roles).

```ts
import { test, expect } from '@playwright/test'

test.describe('Meeting room booking', () => {
  test('admin creates room, employee books it, conflict is blocked', async ({ page, context }) => {
    // Login as admin
    await page.goto('/login')
    await page.getByLabel(/이메일/i).fill('admin@test.com')
    await page.getByLabel(/비밀번호/i).fill('password')
    await page.getByRole('button', { name: /로그인/ }).click()
    await page.waitForURL(/employees|projects/)

    // Create a room via admin page
    await page.getByRole('link', { name: '회의실 관리' }).click()
    await page.getByRole('button', { name: '+ 새 회의실' }).click()
    await page.getByLabel('이름').fill('E2E Room')
    await page.getByLabel('수용 인원').fill('5')
    await page.getByRole('button', { name: '저장' }).click()
    await expect(page.getByText('E2E Room')).toBeVisible()

    // Go to /bookings as admin, create a booking on E2E Room
    await page.getByRole('link', { name: '회의실' }).click()
    // pick a cell; the exact selector depends on rendered DOM. Use aria-label set in DayRoomGrid:
    await page.getByRole('gridcell', { name: /E2E Room 14:00/ }).click()
    await page.getByLabel('제목').fill('E2E Meeting')
    await page.getByRole('button', { name: '저장' }).click()
    await expect(page.getByText('E2E Meeting')).toBeVisible()

    // Toggle to week view; same booking visible
    await page.getByRole('button', { name: '주' }).click()
    await expect(page.getByText('E2E Meeting')).toBeVisible()

    // Back to day; logout and login as employee
    await page.getByRole('button', { name: '일' }).click()
    await page.context().clearCookies()
    await page.evaluate(() => localStorage.clear())
    await page.goto('/login')
    await page.getByLabel(/이메일/i).fill('employee@test.com')
    await page.getByLabel(/비밀번호/i).fill('password')
    await page.getByRole('button', { name: /로그인/ }).click()
    await page.waitForURL(/employees|projects/)

    // Employee attempts a conflicting booking — should see 409 message
    await page.getByRole('link', { name: '회의실' }).click()
    await page.getByRole('gridcell', { name: /E2E Room 14:00/ }).click()
    await page.getByLabel('제목').fill('Conflict Attempt')
    await page.getByRole('button', { name: '저장' }).click()
    await expect(page.getByText('해당 시간에 이미 다른 예약이 있어요')).toBeVisible()
  })
})
```

> **Note:** the rendered date in the booking is "today" by default, so the test relies on no other bookings existing on the room at 14:00. Use `beforeAll`/`beforeEach` to clean up via DB or admin APIs if needed — for first pass, a clean dev DB (`docker compose down -v && up -d`) suffices.

- [ ] **Step 3: Run the e2e**

```bash
cd frontend && npx playwright test bookings.spec.ts --reporter=list
```
Expected: PASS. If selectors don't match, adjust based on the actual DOM (use `npx playwright test --debug`).

- [ ] **Step 4: Commit**

```bash
git add frontend/e2e/bookings.spec.ts
git commit -m "test(e2e): room booking golden path with conflict"
```

---

## Phase 13 — Final Verification

### Task 30: Full sweep + cleanup

- [ ] **Step 1: Run full backend tests** — `cd backend && ./gradlew test` → all pass.
- [ ] **Step 2: Run full frontend type check** — `cd frontend && npx tsc --noEmit` → no errors.
- [ ] **Step 3: Run full frontend e2e suite** — `cd frontend && npx playwright test --reporter=list` → all pass.
- [ ] **Step 4: Run the app in a clean state** — `docker compose down -v && docker compose up -d --build`. Login as admin, walk through:
  - `/admin/rooms` — list, create, edit, soft-delete
  - `/bookings` — Day view, Week view, create, edit, cancel, conflict, view toggle
- [ ] **Step 5: Confirm no console errors** in browser DevTools during the smoke test.
- [ ] **Step 6: Check `git log --oneline` since branch start** — every commit should be focused and follow the `feat(scope): ...` / `test(scope): ...` convention.

If anything is broken: fix and amend the relevant commit (or add a follow-up commit). Do NOT mark this task complete with known regressions.

---

## Notes for Implementer

- **Don't skip the failing-test step.** This plan is TDD — write the test, confirm it fails for the right reason, then implement. Skipping the failure check has caused real bugs where tests passed accidentally.
- **The EXCLUDE constraint is the core of the system.** If `BookingConflictIntegrationTest` ever passes without `room_bookings_no_overlap` actually being created in the DB, the whole feature is unsafe. Verify the constraint exists with `\d+ room_bookings` in psql when in doubt.
- **employeeId, not user.id.** The single most likely silent bug is comparing the wrong UUID for the host-or-admin check. Read `TaskService.update` if you forget the pattern.
- **PostgreSQL `text[]` and Hibernate.** First use in this codebase. If you see weird mapping errors, the most common fix is making sure `@JdbcTypeCode(SqlTypes.ARRAY)` + `@Column(columnDefinition = "text[]")` are both present on the field.
- **Frontend timezone.** All UI assumes Asia/Seoul. ISO timestamps go to the API in UTC; display always converts back to KST.
- **V14 migration collision.** If `feature/personal-calendar` lands first, renumber this migration to V15 — keep the constraint name `room_bookings_no_overlap` unchanged (referenced in service code).
- **Two different test passwords (intentional).** The V12 seed users (`admin@test.com`, `employee@test.com`) have the bcrypt hash for `"password"` — used by the dev smoke-test `curl` in Task 13 and by the Playwright e2e in Task 29. The fresh users created in `RoomControllerTest`/`BookingControllerTest`/etc. via `IntegrationTestBase.createUser(...)` use the default `"Password1"`. Both are correct in context — do not "normalize" one to the other.
