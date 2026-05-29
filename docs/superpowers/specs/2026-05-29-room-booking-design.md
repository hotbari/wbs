# Meeting Room Booking — Design Spec

**Date:** 2026-05-29
**Status:** Draft (pending review)
**Scope:** Sub-project A of a 3-part feature suite (A: room booking, B: natural-language scheduling assistant, C: in-app notification & task workflow). This spec covers **A only**. B and C are deferred and will get their own specs; A is implemented first because B/C either don't depend on it or only interact via UI surfaces that A introduces.

> **Conventions:** `?` after a field name means optional/nullable. JSON field names use camelCase. DB column names use snake_case. All times are stored as `timestamptz` and treated as `Asia/Seoul` at the UI layer (single-timezone assumption).

---

## 1. Overview

Add a meeting-room booking feature to the workforce platform. Employees see room availability on a calendar, create bookings (with title, memo, attendees), and view/edit/cancel their own bookings. Admins manage the room master (room metadata) and can override any booking. Time conflicts on the same room are prevented at the database layer via a PostgreSQL `EXCLUDE` constraint, so the invariant holds regardless of the API path that attempts the insert.

The feature is intentionally a **separate domain** from the in-progress `personal_calendar` feature (on `feature/personal-calendar`): personal calendar represents *individual schedule items*, room booking represents *shared resource reservations*. They may share UI surfaces later but the data models do not merge.

---

## 2. Tech Stack (delta vs. existing)

Same stack as the rest of the platform. New additions:

| Layer | Addition |
|---|---|
| Database | `btree_gist` PostgreSQL extension (enabled in Flyway migration) — required for the `EXCLUDE USING gist` constraint on `tstzrange` overlap |
| Backend | No new dependencies. Hibernate 6 `@JdbcTypeCode(SqlTypes.ARRAY)` used for `text[]` mapping (already in Hibernate core) |
| Frontend | `date-fns` (add if not already present) for date math and Asia/Seoul formatting. **No calendar library** — calendar grid is custom CSS Grid (decision recorded in §8) |

---

## 3. Architecture

The booking feature plugs into the existing Spring Boot ↔ Next.js architecture without new infrastructure.

```
Next.js (/bookings, /admin/rooms)
   │  REST + JWT
   ▼
Spring Boot REST API
   /api/rooms/*       (ADMIN: CRUD)
   /api/bookings/*    (authenticated: CRUD + range query)
   │  JPA / Hibernate
   ▼
PostgreSQL
   meeting_rooms, room_bookings, room_booking_attendees
   + btree_gist extension
   + EXCLUDE USING gist constraint on (room_id, tstzrange)
```

No realtime, no LLM, no external calendar sync. Conflict prevention lives in the database; the application catches the violation and translates it to a `409`.

---

## 4. Decisions Recorded

These decisions are settled and should not be revisited during implementation without going back to the design phase.

| # | Decision | Why |
|---|---|---|
| D1 | Separate domain from `personal_calendar`; no shared tables | Personal calendar = individual schedule items; room booking = shared resource reservations. Different lifecycle, different access patterns. |
| D2 | Conflict prevention via PostgreSQL `EXCLUDE USING gist` constraint, not application-level check | Invariant should be enforced by the DB so any insertion path (future endpoints, batch jobs, manual SQL) is protected. Eliminates need for advisory locks or `SERIALIZABLE` transactions. |
| D3 | Room soft delete (`is_active=false`), booking hard delete | Preserve historical booking records when a room is decommissioned; bookings themselves do not need audit trail in MVP. |
| D4 | Custom CSS-Grid calendar, no library | FullCalendar's resource view is paywalled; Schedule-X is too new to bet on; toast-ui Calendar conflicts stylistically with the existing Tailwind + primitives design system. The use case (24h × N columns) is simple enough to implement directly. |
| D5 | Day view (room-grid) + Week view, with toggle | Day view supports "find a free room right now"; week view supports "schedule next week's meeting". Both use cases are common; one alone is insufficient. |
| D6 | Asia/Seoul single-timezone assumption | Single-region company. Avoids timezone-aware UI complexity. |
| D7 | Notifications excluded from MVP; integrated when sub-project C lands | Booking creation, modification, and start-time reminders all depend on notification infrastructure (C). UI surfaces remain functional without notifications. |
| D8 | Standard permission model: ADMIN manages rooms, any authenticated user creates bookings, booking host + ADMIN can modify/cancel | ADMIN keeps an escape hatch for dispute resolution. Pure host-only would deadlock on a departing employee's bookings. |

---

## 5. Data Model

### 5.1 `meeting_rooms`

| Column | Type | Notes |
|---|---|---|
| id | uuid PRIMARY KEY | default `gen_random_uuid()` |
| name | varchar(100) NOT NULL UNIQUE | e.g. "본관 301호" |
| capacity | int NOT NULL | seats |
| location | varchar(200) NULL | free text — building/floor/landmark |
| equipment | text[] NOT NULL DEFAULT '{}' | tag array, e.g. `{프로젝터,화이트보드}` |
| is_active | boolean NOT NULL DEFAULT true | soft delete flag |
| created_at | timestamptz NOT NULL DEFAULT now() | |
| updated_at | timestamptz NOT NULL DEFAULT now() | bumped on update |

### 5.2 `room_bookings`

| Column | Type | Notes |
|---|---|---|
| id | uuid PRIMARY KEY | |
| room_id | uuid NOT NULL REFERENCES meeting_rooms(id) | |
| host_id | uuid NOT NULL REFERENCES employees(id) | the reserver |
| title | varchar(200) NOT NULL | |
| memo | text NULL | |
| start_at | timestamptz NOT NULL | |
| end_at | timestamptz NOT NULL | |
| created_at, updated_at | timestamptz | |

Constraints:
- `CHECK (end_at > start_at)` (constraint name: `room_bookings_end_after_start`)
- `CONSTRAINT room_bookings_no_overlap EXCLUDE USING gist (room_id WITH =, tstzrange(start_at, end_at, '[)') WITH &&)` — **the core invariant**; the constraint name is referenced by `BookingService` (see §7.2) to distinguish booking conflicts from unrelated DB violations
- Indexes: `(room_id, start_at)`, `(host_id)`

Note: `[)` is the half-open range. Two bookings touching back-to-back (one ends at 15:00, next starts at 15:00) are allowed.

### 5.3 `room_booking_attendees` (join)

| Column | Type | Notes |
|---|---|---|
| booking_id | uuid NOT NULL REFERENCES room_bookings(id) ON DELETE CASCADE | |
| employee_id | uuid NOT NULL REFERENCES employees(id) | |
| PRIMARY KEY (booking_id, employee_id) | | |
| Index `(employee_id)` | | for "my bookings as attendee" query |

### 5.4 Flyway migration plan

`V14__create_meeting_rooms.sql`:
1. `CREATE EXTENSION IF NOT EXISTS btree_gist;`
2. Create the three tables above.
3. Insert 2–3 development-seed rooms (matching V12/V13 seed convention).

The migration is forward-only. `feature/personal-calendar` branch has its own V14 (`calendar_events`); the two branches will conflict — whichever merges first keeps V14, the other renumbers to V15. Coordinate at merge time.

---

## 6. API Surface

All endpoints are JWT-authenticated. Permissions noted per row.

### 6.1 Rooms

| Method | Path | Body / Query | Auth | Status codes |
|---|---|---|---|---|
| GET | `/api/rooms` | `?capacityGte=&equipment=&active=true` | authenticated | 200 |
| GET | `/api/rooms/{id}` | — | authenticated | 200, 404 |
| POST | `/api/rooms` | `CreateRoomRequest` | ADMIN | 201, 400, 403 |
| PATCH | `/api/rooms/{id}` | `UpdateRoomRequest` | ADMIN | 200, 400, 403, 404 |
| DELETE | `/api/rooms/{id}` | — | ADMIN | 204, 403, 404 |

`DELETE` sets `is_active=false`. Soft-deleted rooms are excluded from `GET /api/rooms` by default; `?active=false` lists deactivated ones for ADMIN review.

### 6.2 Bookings

| Method | Path | Body / Query | Auth | Status codes |
|---|---|---|---|---|
| GET | `/api/bookings` | `?start=ISO&end=ISO&roomId=` | authenticated | 200, 400 |
| GET | `/api/bookings/me` | `?start=ISO&end=ISO` | authenticated | 200, 400 |
| GET | `/api/bookings/{id}` | — | authenticated | 200, 404 |
| POST | `/api/bookings` | `CreateBookingRequest` | authenticated | 201, 400, 404, **409** |
| PATCH | `/api/bookings/{id}` | `UpdateBookingRequest` | host or ADMIN | 200, 400, 403, 404, **409** |
| DELETE | `/api/bookings/{id}` | — | host or ADMIN | 204, 403, 404 |

`GET /api/bookings` returns all bookings overlapping the `[start, end)` range (optionally filtered by room). `GET /api/bookings/me` returns bookings where the caller is host OR in `room_booking_attendees`.

### 6.3 Response shape (`BookingResponse`)

Embedded thinly to avoid N+1 client fetches:

```json
{
  "id": "uuid",
  "title": "Q2 OKR 리뷰",
  "memo": "...",
  "startAt": "2026-06-01T14:00:00+09:00",
  "endAt": "2026-06-01T15:00:00+09:00",
  "room":     { "id": "uuid", "name": "본관 301호" },
  "host":     { "id": "uuid", "fullName": "김민수" },
  "attendees":[{ "id": "uuid", "fullName": "이서연" }]
}
```

### 6.4 Explicitly omitted endpoints

- `/api/bookings/availability` preview — the calendar grid already shows empty time; the create call returning 409 is sufficient feedback.
- Bulk operations — out of MVP.

---

## 7. Backend Structure

Follows existing package conventions.

```
backend/src/main/kotlin/com/company/workforce/
├── domain/room/
│   ├── MeetingRoom.kt              @Entity, equipment as List<String> via @JdbcTypeCode(SqlTypes.ARRAY)
│   ├── MeetingRoomRepository.kt    JpaRepository<MeetingRoom, UUID> + findByIsActive(true)
│   ├── RoomBooking.kt              @Entity, @ManyToMany attendees (LAZY), references MeetingRoom and Employee
│   └── RoomBookingRepository.kt    JpaRepository + range query (see below)
└── api/room/
    ├── RoomController.kt           CRUD endpoints for /api/rooms
    ├── RoomService.kt              validation, soft delete
    ├── BookingController.kt        CRUD + range query for /api/bookings
    ├── BookingService.kt           validation, permission checks, conflict translation
    └── dto/
        ├── CreateRoomRequest.kt
        ├── UpdateRoomRequest.kt
        ├── RoomResponse.kt
        ├── CreateBookingRequest.kt  { roomId, title, memo?, startAt, endAt, attendeeIds: List<UUID> }
        ├── UpdateBookingRequest.kt
        └── BookingResponse.kt
```

### 7.1 Key Repository query

```kotlin
@Query("""
  select b from RoomBooking b
  join fetch b.room
  join fetch b.host
  left join fetch b.attendees
  where b.startAt < :end and b.endAt > :start
    and (:roomId is null or b.room.id = :roomId)
""")
fun findOverlappingRange(start: Instant, end: Instant, roomId: UUID?): List<RoomBooking>
```

`@EntityGraph` may be used instead of `join fetch` — either is acceptable. The point is to avoid N+1 on the embedded `room`/`host`/`attendees`.

### 7.2 Conflict translation

```
BookingService.create() / update()
  ↓ repository.save()
  ↓ PostgreSQL EXCLUDE constraint evaluates
  ↓ on violation: Hibernate throws ConstraintViolationException
                  (wrapped in DataIntegrityViolationException by Spring)
  ↓ BookingService catches, throws ConflictException("해당 시간에 이미 다른 예약이 있어요")
  ↓ existing GlobalExceptionHandler maps ConflictException → 409
```

**Reuse the existing `ConflictException` in `api/common/Exceptions.kt`** — `GlobalExceptionHandler` already maps it to 409. No new exception type or handler clause is needed. (The handler chain to inspect is: `DataAccessException` cause → `ConstraintViolationException` → check `constraintName == "no_overlap"` or message contains `"room_bookings"` — be explicit so unrelated constraint violations don't get masked as booking conflicts.)

### 7.3 Permission checks

The codebase enforces admin-only routes via **`@PreAuthorize("hasRole('ADMIN')")` on controller methods** (see existing `TaskController`, `AdminController`, `SkillController`). `SecurityConfig.kt` only does `permitAll` vs `authenticated`. Follow this convention:

- `RoomController.create()`, `update()`, `delete()` → annotate with `@PreAuthorize("hasRole('ADMIN')")`. `RoomController` read endpoints (`GET`) remain plain `authenticated`.
- `BookingService.update()` / `delete()` — host-or-admin check:
  ```kotlin
  // user is the resolved UserDetailsImpl from SecurityContext
  // booking.host.id is an EMPLOYEE id (employees.id), not a user id
  if (user.employeeId != booking.host.id && !isAdmin) {
      throw ForbiddenException("권한이 없습니다")
  }
  ```
  **Critical:** compare `user.employeeId` (NOT `user.id`). `User` and `Employee` are separate tables with distinct UUIDs (V12 seed: user `...0010` → employee `...0001`). `TaskController.update` already shows this pattern: `taskService.update(id, request, user.employeeId, isAdmin)`. Following the same shape in `BookingController` keeps the codebase uniform.

### 7.4 Service-level pre-validation

Before reaching the DB:
- `end_at > start_at` — throw `IllegalArgumentException` (see below for handler).
- `room.is_active == true` — throw `IllegalArgumentException` if inactive.
- All `attendeeIds` exist in `employees` — throw `IllegalArgumentException` with list of missing IDs.
- Allow a host to have overlapping bookings in *different* rooms (no check) — represents back-to-back meetings, double-booked humans, etc. The room is the constrained resource, not the person.

**400 handler addition:** `GlobalExceptionHandler` currently only handles `MethodArgumentNotValidException` (bean-validation on `@Valid` DTOs) for 400 responses. Service-level semantic validation has no existing path. Add one `@ExceptionHandler(IllegalArgumentException::class)` clause that returns 400 with `{ "message": e.message }`. Bean-validation on DTOs (`@NotBlank`, `@NotNull`, etc.) continues to be used wherever applicable; service-level checks above use `IllegalArgumentException`.

---

## 8. Frontend Structure

```
frontend/src/
├── app/
│   ├── bookings/page.tsx               Main calendar (Day/Week toggle)
│   └── admin/rooms/page.tsx            Room master management
└── components/booking/
    ├── ViewToggle.tsx                  Day | Week segmented control
    ├── DateNavigator.tsx               ← Today → and date picker
    ├── DayRoomGrid.tsx                 CSS Grid: time rows × room columns
    ├── WeekCalendar.tsx                CSS Grid: time rows × weekday columns + room filter
    ├── BookingBlock.tsx                Positioned via grid-row start/span
    ├── BookingDetailModal.tsx          View + Edit/Cancel buttons (role-gated)
    ├── BookingFormModal.tsx            Create/Edit form
    ├── RoomFilterDropdown.tsx          Single-select room filter (Week view)
    └── AttendeeMultiSelect.tsx         Employee search + multi-select
```

NavBar additions (in `frontend/src/components/layout/NavBar.tsx`):
- `회의실` link → `/bookings`. Place it in the always-visible link group alongside `직원` and `프로젝트`.
- For ADMIN, `회의실 관리` → `/admin/rooms`. Add it inside the existing `{isAdmin && (<>...</>)}` block alongside `할당`, `스킬`, `대시보드`. Do NOT introduce a new admin-only section — match the existing inline pattern.

### 8.1 Calendar grid implementation notes

- Time granularity: **1-hour major rows**, 30-minute minor lines as styled grid-line.
- Booking blocks are absolutely positioned via `grid-row: start / span N` where N is computed from `(endAt - startAt) / 30min`.
- Empty grid cell click → opens `BookingFormModal` prefilled with that time + (Day view) that room.
- Booking block click → opens `BookingDetailModal`. The modal's Edit/Cancel buttons are visible only if `currentUser.id === host.id || currentUser.role === 'ADMIN'`.
- ARIA: each grid cell has `role="gridcell"` with `aria-label="6월 1일 14:00, 본관 301호"`. Booking blocks use `role="button"`.

### 8.2 Hooks

```
lib/hooks/
├── useRooms.ts          list/get/create/update/delete
├── useBookings.ts       useBookings(start, end, roomId?) — range fetch for calendar
└── useMyBookings.ts     useMyBookings(start, end)        — for /me view (currently unused on calendar, available for future "내 예약" page)
```

React Query defaults: `staleTime: 60_000`. On mutation success, invalidate `useBookings` queries that overlap the affected range (use queryKey shape `['bookings', start, end, roomId]`).

### 8.3 UX details

- 409 from create/update: toast "해당 시간에 이미 다른 예약이 있어요" + **keep modal open** so user can adjust time.
- 403: toast + close modal, return to calendar.
- 400 validation: inline field errors in the form.
- Time picker: HTML5 `datetime-local` with 30-min step. Client-side check `endAt > startAt` before submit.

### 8.4 Deferred to library / future

- Drag-and-drop to move/resize a booking — modal-only editing in MVP.
- Keyboard arrow navigation through the grid — not in MVP.
- Virtual scrolling — unnecessary at 24 rows × N columns.

---

## 9. Error Handling

| Trigger | Exception (backend) | HTTP | Frontend handling |
|---|---|---|---|
| EXCLUDE constraint violation | `ConflictException` (existing) | **409** | Toast, modal stays open |
| Non-host non-admin modifies/deletes | `ForbiddenException` (existing) | 403 | Toast, modal closes |
| `end_at <= start_at` | `IllegalArgumentException` (new handler in `GlobalExceptionHandler`) | 400 | Inline form error |
| Attendee employee_id missing | `IllegalArgumentException` | 400 | Inline form error, list missing IDs |
| Booking inactive room | `IllegalArgumentException` | 400 | Inline form error |
| DTO bean-validation (e.g. `@NotBlank title`) | `MethodArgumentNotValidException` (existing) | 400 | Inline form error per field |
| Unknown booking/room id | `NotFoundException` (existing) | 404 | Toast, navigate back |
| Missing/expired JWT | (existing) | 401 | Existing axios interceptor → login |

Concerns explicitly **not** treated as errors:
- A host having overlapping bookings in *different* rooms (allowed).
- An attendee already attending another meeting at the same time (no warning — accommodates "nominal attendee" patterns).
- Daylight Saving Time transitions (Asia/Seoul has no DST).
- Cross-midnight bookings (`tstzrange` handles them naturally).

---

## 10. Testing Strategy

### 10.1 Backend tests (`backend/src/test/.../api/room/`)

**`RoomControllerTest`**
- ADMIN-only matrix on POST/PATCH/DELETE (200/201/204 vs 403).
- `GET /api/rooms` excludes `is_active=false` by default; `?active=false` lists deactivated.
- Soft delete preserves the row.

**`BookingControllerTest`**
- Golden path: create → range query → update → delete.
- Permission matrix on update/delete: host (200), ADMIN (200), other authenticated user (403).
- Range query embedding: room/host/attendees populated; no N+1 (verified by query counter or `@DataJpaTest` hibernate stats).
- `GET /api/bookings/me` returns bookings where caller is host OR attendee.
- Validation: `end_at <= start_at` (400), inactive room (400), unknown attendee (400), unknown room/booking id (404).

**`BookingConflictIntegrationTest`** — the most important suite
- Same room, overlapping times: second insert → 409.
- Same room, touching back-to-back (`end == start`): both succeed (half-open interval).
- Same room, disjoint times: both succeed.
- Different rooms, same time: both succeed.
- Concurrent inserts (two threads same room/time): exactly one succeeds, the other gets 409 — verifies EXCLUDE handles race conditions without app-level locking.
- Update an existing booking into a conflicting range → 409.

**`RoomBookingCascadeTest`**
- Deleting a booking removes its `room_booking_attendees` rows.

### 10.2 Frontend tests (`frontend/e2e/bookings.spec.ts`)

New Playwright spec:
- ADMIN logs in → creates a room → it appears in `/bookings` Day-view column.
- Employee logs in → clicks empty grid cell → form prefilled with time + room → submit → block appears.
- Day ↔ Week toggle: same booking rendered in both views at the right time.
- Own booking → click → modal shows Edit/Cancel; others' booking → modal is read-only.
- Conflict path: two employees attempt same room+time → second sees "이미 다른 예약이 있어요" toast and the form stays open.

### 10.3 Test data
`IntegrationTestBase`'s `@BeforeEach` seeds fresh rooms/bookings per test, independent of V12/V13. The V14 migration's dev-seed rooms are present in dev environments only.

---

## 11. Out of Scope (deferred / next sub-projects)

These are explicitly **not** part of this spec:

- External calendar sync (Google / Outlook / iCal) — large separate effort.
- Recurring bookings (weekly standups etc.) — exception handling and series-edit semantics are non-trivial; revisit after MVP usage data.
- Booking notifications (create/modify/cancel emails or in-app pings) — depends on sub-project C.
- Start-time reminders (10 min before, etc.) — depends on C.
- Attendee accept/decline workflow — depends on C.
- Natural-language booking ("내일 2시에 회의실 잡아줘") — sub-project B; B's tool layer will call the API defined here.
- Room photos / floor plan images — start with text metadata; add later if needed.
- Time-of-day booking restrictions (business hours only) — no policy in MVP; bookings allowed 24/7.
- Per-room booking quota / duration cap — handled socially, not enforced.

---

## 12. Future Integration Points

When sub-project C (notifications) lands, the following integration points are pre-identified:

- `BookingService.create()` → emit `BookingCreated` event → notify attendees.
- `BookingService.update()` → emit `BookingUpdated` event with changed fields → notify attendees of time changes.
- `BookingService.delete()` → emit `BookingCancelled` event → notify attendees.
- Scheduled job: 10 minutes before `start_at`, emit `BookingReminder` event → notify host and attendees.

These hooks should be designed as no-op event publishers in the booking service from day one (Spring `ApplicationEventPublisher`) so that C can subscribe without modifying booking code. **However, the actual events are not emitted in MVP** — only the publisher seams are present.

When sub-project B (NL assistant) lands, the room and booking APIs serve as the tool surface that the LLM tool-use layer invokes. No additional booking-side work is needed.

---

## 13. Open Questions

None outstanding at spec time. Surface any new questions during implementation by amending this document.
