# WBS — 인력 가동률·프로젝트·회의실 통합 관리 시스템

구성원의 프로젝트 투입률을 100% 상한 안에서 관리하고, 프로젝트 진행 상황과 회의실 예약을 같은 조직 데이터 위에서 다루는 사내 운영 시스템이다.

Kotlin + Spring Boot 백엔드와 Next.js 프런트엔드, PostgreSQL로 구성했다. **중복 예약과 가동률 초과처럼 "절대 깨지면 안 되는 규칙"을 어느 계층에서 지킬 것인가**를 규칙마다 따로 판단한 것이 이 프로젝트의 중심이다.

---

## 기간 / 인원 / 규모

| | |
|---|---|
| 기간 | 2026.03 ~ 2026.05 (약 2.5개월) |
| 인원 | 1인 (기획·설계·백엔드·프런트엔드·테스트 전 범위) |
| 커밋 | 102 |
| 도메인 엔티티 | 12개 |
| REST 엔드포인트 | 52개 (GET 20 / POST 13 / PATCH 9 / DELETE 10) |
| Flyway 마이그레이션 | V1~V15 |
| 테스트 케이스 | 백엔드 **71**개(17개 클래스) + E2E **25**개(6개 스펙) = **96개** · 전부 통과 |

배포 환경은 없다. 로컬에서 `docker compose up`으로 전 스택이 기동된다.

---

## 기술 스택

**백엔드** Kotlin 1.9.22 · Spring Boot 3.2.3 · Spring Security · Spring Data JPA(Hibernate 6) · Flyway · JJWT 0.12.5 · Java 17
**데이터** PostgreSQL 17 (`btree_gist` 확장)
**프런트엔드** Next.js 16 (App Router) · React 19 · TypeScript 5 · TanStack Query 5 · Tailwind CSS 4 · framer-motion
**테스트** JUnit 5 · Testcontainers 1.21.3 · Spring Security Test · Playwright 1.58
**인프라** Docker Compose (db / backend / frontend 3개 서비스)

---

## 도메인

7개 모듈로 나눴다.

| 모듈 | 하는 일 |
|---|---|
| `auth` | 로그인, JWT 발급, 리프레시 토큰 회전 |
| `employee` | 구성원 마스터, 부서·직급·고용형태 |
| `skill` | 스킬 마스터와 구성원별 숙련도, 스킬 기반 인력 검색 |
| `allocation` | 프로젝트 투입률 배정, **100% 상한 강제** |
| `project` | 프로젝트 / 단계(Phase) / 업무(Task) / 댓글, 진행률·지연 업무 집계 |
| `room` | 회의실 마스터, 예약, **동일 회의실 시간 중복 차단** |
| `admin` | 관리자 대시보드 — 평균 가동률, 여유 인력, 과배정 상위 |

---

## 핵심 설계 판단

### 1. 회의실 중복 예약은 DB 제약으로 막았다

애플리케이션에서 "겹치는 예약이 있는지 조회한 뒤 없으면 INSERT"하는 방식은 조회와 삽입 사이에 다른 트랜잭션이 끼어들면 뚫린다. 동시 요청 두 개가 같은 시간대를 동시에 통과할 수 있다.

그래서 PostgreSQL의 배제 제약(exclusion constraint)으로 옮겼다.

```sql
CREATE EXTENSION IF NOT EXISTS btree_gist;

CONSTRAINT room_bookings_no_overlap
    EXCLUDE USING gist (
        room_id WITH =,
        tstzrange(start_at, end_at, '[)') WITH &&
    )
```

같은 `room_id`이면서 시간 범위가 겹치는(`&&`) 행은 DB가 거부한다. 락이나 `SERIALIZABLE` 격리 없이도 불변식이 성립하고, **앞으로 어떤 경로로 INSERT가 들어오든**(새 엔드포인트, 배치 작업, 수동 SQL) 똑같이 보호된다.

범위를 반열림 구간 `[)`으로 잡은 덕분에 14:00–15:00 예약과 15:00–16:00 예약은 **겹치지 않는 것으로 판정된다.** 연달아 잡는 회의가 막히면 안 되기 때문이다. 이 동작은 테스트로 고정해 뒀다.

```kotlin
@Test
fun `same room back-to-back - both succeed (half-open interval)`() {
    bookings.create(req(roomA, "2026-06-01T05:00:00Z", "2026-06-01T06:00:00Z"), hostId)
    bookings.create(req(roomA, "2026-06-01T06:00:00Z", "2026-06-01T07:00:00Z"), hostId)
    assertEquals(2, bookingRepo.count())
}
```

대신 제약 위반은 `DataIntegrityViolationException`으로 올라오기 때문에, 서비스 계층에서 **제약 이름을 보고** 예약 충돌만 골라내 409로 번역한다. 다른 무결성 위반까지 409로 뭉뚱그리면 원인을 잃는다.

```kotlin
private fun translateOrRethrow(e: DataIntegrityViolationException): RuntimeException {
    val cv = e.cause as? ConstraintViolationException
    val matches = cv?.constraintName == "room_bookings_no_overlap" || /* ... */
    if (matches) return ConflictException("해당 시간에 이미 다른 예약이 있어요")
    return e   // 그 외 위반은 그대로 올려보낸다
}
```

제약이 메서드 안에서 터지도록 `save`가 아니라 `saveAndFlush`를 쓴다. 그러지 않으면 트랜잭션 커밋 시점에 터져서 번역할 기회를 놓친다.

### 2. 가동률 100% 상한은 같은 방법으로 못 막는다 — 그래서 다르게 풀었다

중복 예약과 달리 "한 사람의 투입률 합계가 100%를 넘지 않는다"는 **여러 행에 걸친 집계 불변식**이다. 배제 제약은 행 하나하나를 비교하는 방식이라 합계 조건을 표현할 수 없다.

그래서 이 규칙만 애플리케이션 계층에서 지키되, 동시성을 두 겹으로 막았다.

```kotlin
@Transactional(isolation = Isolation.SERIALIZABLE)
fun create(request: CreateAllocationRequest): AllocationResponse {
    try {
        // 해당 구성원의 활성 배정 행에 쓰기 락을 건다
        assignmentRepository.findActiveForUpdateLock(request.employeeId)

        val currentTotal = assignmentRepository.sumCurrentAllocation(request.employeeId)
        if (currentTotal + request.allocationPercent > 100)
            throw ConflictException("Would exceed 100% allocation (current: $currentTotal%, ...)")
        // ...
    } catch (e: CannotSerializeTransactionException) {
        throw ConflictException("Concurrent allocation conflict — please retry")
    }
}
```

`SELECT ... FOR UPDATE`로 대상 행을 잠그고, `SERIALIZABLE` 격리로 직렬화 실패를 잡아 409로 돌려준다. 직렬화 실패는 장애가 아니라 **재시도하면 되는 상황**이므로 500이 아니라 409로 내보낸다.

같은 성격의 문제를 두 가지 다른 방법으로 푼 이유는 하나다 — 불변식을 선언적으로 표현할 수 있으면 DB에 맡기고, 표현할 수 없을 때만 애플리케이션이 락을 든다.

### 3. 테스트는 H2가 아니라 실제 PostgreSQL로 돌린다

배제 제약, `tstzrange`, `btree_gist`, `text[]` 모두 PostgreSQL 고유 기능이다. H2 같은 인메모리 DB로 테스트하면 **정작 핵심 불변식이 검증되지 않는다.**

그래서 Testcontainers로 테스트마다 실제 PostgreSQL 컨테이너를 띄우고, Flyway 마이그레이션을 그대로 적용한 스키마 위에서 검증한다.

```kotlin
@SpringBootTest(properties = ["spring.jpa.hibernate.ddl-auto=none"])
@Testcontainers
abstract class IntegrationTestBase {
    companion object {
        @Container @JvmStatic
        val postgres = PostgreSQLContainer<Nothing>("postgres:16")
            .apply { withDatabaseName("workforce_test") /* ... */ }
    }
}
```

운영 스키마는 Flyway가 단일 소스다. `ddl-auto`는 `validate`로 두어 **엔티티와 실제 스키마가 어긋나면 기동 자체가 실패**하게 했다.

다만 위 테스트 베이스는 `ddl-auto` 를 `none` 으로 덮는다. 테스트마다 검증을 돌릴 이유가 없기 때문인데, 그 탓에 **매핑이 어긋나도
통합 테스트는 전부 통과하고 실제 기동만 막히는 사각지대**가 생긴다. 실제로 그 사각지대에서 PostgreSQL 명명 enum 매핑이 어긋나
있었다 — `@JdbcType(PostgreSQLEnumJdbcType::class)` 를 쓰면서 타입 이름을 적어 두지 않으면 Hibernate 는 코틀린 enum 클래스
이름을 소문자로 바꾼 것을 DB 타입 이름으로 기대한다(`EmploymentType` → `employmenttype`). 마이그레이션이 지은 이름은
`employment_type` 이라 `validate` 가 기동을 막았다. 다섯 컬럼 전부 `@Column(columnDefinition = "...")` 으로 실제 타입 이름을
적고, `SchemaValidationTest` 하나만 `validate` 로 컨텍스트를 띄워 이 사각지대를 덮었다.

### 4. 리프레시 토큰은 회전시키고, 재사용을 탈취 신호로 본다

- 액세스 토큰 15분, 리프레시 토큰 7일
- 리프레시 토큰은 `httpOnly` 쿠키로 내려가고, 경로를 `/api/auth/refresh`로 제한해 다른 요청에는 실려 가지 않는다
- 재발급 때마다 기존 토큰을 폐기하고 새 토큰을 발급해 쿠키로 돌려준다(rotation)
- **이미 회전된 토큰이 다시 들어오면 그 계정의 리프레시 토큰 계열 전체를 무효화한다**

정상 사용자는 같은 토큰을 두 번 쓸 일이 없다. 두 번 쓰였다는 건 사본이 존재한다는 뜻인데, 들어온 쪽이 사용자인지 공격자인지 구분할 방법이 없다. 그래서 그 계정의 세션 계열 전체를 끊고 재로그인을 요구하는 쪽을 택했다.

#### 조회용 selector 를 따로 둔 이유

bcrypt 해시는 같은 입력이라도 매번 결과가 달라서 **해시로는 행을 찾을 수 없다.** 그래서 원본 토큰을 `"<selector>.<secret>"` 으로 나눈다.

| 부분 | 저장 형태 | 역할 |
|---|---|---|
| `selector` | 평문 (UNIQUE 인덱스) | 행 하나를 찾는다 |
| `secret` | bcrypt 해시 | 검증한다. DB가 유출돼도 복원 불가 |

이 구조가 두 가지를 동시에 해결한다.

- **조회가 상수 시간이 된다.** selector 로 한 행만 찾아 bcrypt 비교를 1회만 한다.
- **재사용 탐지가 가능해진다.** 폐기된 행도 selector 로 찾을 수 있다. 활성 토큰만 훑는 방식으로는 폐기된 토큰이 조회 대상에서 빠져 "모르는 토큰"과 "이미 쓴 토큰"을 구분할 수 없다.

계열 무효화는 `UPDATE` 한 번으로 처리하고, 직후에 던지는 `UnauthorizedException` 이 그 `UPDATE` 를 되돌리지 않도록 `noRollbackFor` 를 건다. 이것을 빠뜨리면 무효화가 롤백돼 탐지가 무력화된다.

```kotlin
@Transactional(noRollbackFor = [UnauthorizedException::class])
fun refresh(rawToken: String): Pair<String, String> { /* ... */ }
```

### 5. 캘린더는 라이브러리 없이 직접 구현했다

검토 결과를 설계 문서(`docs/superpowers/specs/2026-05-29-room-booking-design.md` §4, 결정 D4)에 남겨 뒀다.

- FullCalendar — 리소스(회의실별 열) 뷰가 유료
- Schedule-X — 당시 기준 신생 라이브러리라 의존하기 이름
- toast-ui Calendar — 기존 Tailwind 기반 프리미티브와 스타일이 충돌

필요한 형태가 "24시간 × 회의실 N개" 격자뿐이라 CSS Grid로 직접 만들었다. 일간 뷰(지금 빈 회의실 찾기)와 주간 뷰(다음 주 일정 잡기)를 토글로 전환한다.

---

## 테스트

```
backend/src/test/kotlin/   71 케이스 / 17 클래스
├─ BookingConflictIntegrationTest     10   중복·연속·분리 구간, 권한, 비활성 회의실
├─ BookingControllerTest               7
├─ RoomControllerTest                  6
├─ ProjectControllerTest               6
├─ CommentControllerTest               5
├─ SkillControllerTest                 5
├─ EmployeeControllerTest / RoomServiceTest / TaskControllerTest   각 4
├─ AllocationControllerTest / PhaseControllerTest / SidebarControllerTest   각 3
├─ AuthControllerTest                  5   로그인, 토큰 회전, 재사용 탐지
├─ AdminControllerTest / JwtTokenProviderTest   각 2
├─ RoomBookingCascadeTest              1   예약 삭제 시 참석자 연쇄 삭제
└─ SchemaValidationTest                1   엔티티 매핑 ↔ 마이그레이션 스키마 대조

frontend/e2e/              25 케이스 / 6 스펙
└─ projects 7 · auth 5 · employees 5 · admin 4 · navigation 3 · bookings 1
```

E2E 는 로그인 상태를 `auth.setup.ts` 가 한 번 만들어 파일로 저장하고, 나머지 스펙이 그 상태를 재사용한다. 매 테스트마다
로그인 화면을 거치지 않아도 된다. 로그인 자체를 검사하는 `auth.spec.ts` 만 저장된 상태를 버리고 빈 세션으로 돈다.

시드 계정은 `e2e/accounts.ts` 한 곳에 둔다. 마이그레이션이 시드를 갈아엎을 때 스펙 다섯 개를 따라 고치지 않아도 되게 하기
위해서다.

실행:

```bash
cd backend && ./gradlew test      # Docker 필요 (Testcontainers)
cd frontend && npx playwright test   # 앱이 :3000 에 떠 있어야 한다
```

---

## 실행 방법

### Docker Compose (전체 스택)

```bash
docker compose up -d
# frontend  http://localhost:3000
# backend   http://localhost:8080
# db        localhost:5432
```

Flyway가 기동 시 V1~V15를 적용한다. V13이 한국어 샘플 데이터(구성원 20명, 프로젝트·업무·스킬)를, V14가 샘플 회의실 3개를 넣는다.

### 로컬 개발

```bash
docker compose up -d db                    # DB만 띄우고

cd backend && ./gradlew bootRun            # :8080
cd frontend && npm install && npm run dev  # :3000
```

### 환경 변수

| 변수 | 기본값 | 비고 |
|---|---|---|
| `DB_URL` | `jdbc:postgresql://localhost:5432/workforce` | |
| `DB_USER` / `DB_PASS` | `workforce` / `workforce` | 로컬 전용 |
| `JWT_SECRET` | `change-me-in-production-...` | **운영 전 반드시 교체** |
| `CORS_ALLOWED_ORIGIN` | `http://localhost:3000` | |

### 샘플 계정

V13 시드로 생성되는 **로컬 개발용** 계정이다. 실제 사용자 정보가 아니며 `@company.com`은 예약된 예시 도메인이다.

| 역할 | 이메일 | 비밀번호 |
|---|---|---|
| ADMIN | `dohyun.kim@company.com` | `password` |
| EMPLOYEE | `yujin.choi@company.com` | `password` |

---

## 데이터 모델

```
users ──1:1── employees ──┬── employee_skills ──── skills
  │                       │
  └── refresh_tokens      ├── project_assignments ──── projects
                          │                              │
                          ├── room_bookings              ├── phases
                          │     │                        │     │
                          │     └── room_booking_attendees    └── project_tasks
                          │                                        │
                          └── meeting_rooms                        └── task_comments
```

설계 원칙 세 가지를 지켰다.

- **소프트 삭제와 하드 삭제를 구분한다.** 회의실과 투입 배정은 `is_active=false`로 비활성화해 과거 기록을 남기고, 예약 자체는 하드 삭제한다. 폐기된 회의실의 지난 예약 이력이 사라지면 안 되기 때문이다.
- **조회 패턴에 맞춰 인덱스를 건다.** `room_bookings(room_id, start_at)`은 캘린더의 기간 조회용, `room_booking_attendees(employee_id)`는 "내가 참석자인 예약" 조회용이다.
- **지연 로딩이 뷰 계층까지 새지 않게 한다.** `open-in-view: false`로 두어 영속성 컨텍스트가 렌더링 시점까지 열려 있지 않도록 했다.

---

## API

52개 엔드포인트. `@PreAuthorize`로 메서드 단위 권한을 건다.

```
인증
POST   /api/auth/login | /refresh | /logout

구성원 — 스킬·여유 가동률로 투입 가능 인력을 찾는 것이 핵심 조회다
GET    /api/employees?search=&department=&employmentType=
                     &skillIds=&maxAllocationPercent=&page=&pageSize=
GET    /api/employees/available?minAvailablePercent=&fromDate=&toDate=
GET    /api/employees/{id}
GET    /api/employees/{id}/tasks · /{id}/allocations
POST   /api/employees                                  ADMIN
PATCH  /api/employees/{id}                             인증 사용자
DELETE /api/employees/{id}                             ADMIN, 소프트 삭제

스킬
GET    /api/skills · /api/skills/{id}
POST   /api/skills · PATCH /api/skills/{id} · DELETE   ADMIN
GET    /api/employees/{id}/skills
POST   /api/employees/{id}/skills                      숙련도 부여
PATCH  /api/employees/{empId}/skills/{skillId}
DELETE /api/employees/{empId}/skills/{skillId}

투입률 — 전 구간 ADMIN
GET    /api/allocations
POST   /api/allocations                                409: 100% 초과
PATCH  /api/allocations/{id}                           409: 100% 초과
DELETE /api/allocations/{id}                           소프트 삭제

프로젝트 / 단계 / 업무 / 댓글
GET    /api/projects?status=&page=&pageSize=
GET    /api/projects/{id}
POST   /api/projects · PATCH /{id} · DELETE /{id}      ADMIN (DELETE는 아카이브)
POST   /api/projects/{projectId}/phases                ADMIN
PATCH  /api/phases/{id} · DELETE /api/phases/{id}      ADMIN
POST   /api/phases/{phaseId}/tasks                     ADMIN
PATCH  /api/tasks/{id} · DELETE /api/tasks/{id}
GET    /api/tasks/{taskId}/comments
POST   /api/tasks/{taskId}/comments
DELETE /api/comments/{id}

내 업무 / 프로젝트 현황
GET    /api/me/tasks                                   사이드바 패널
GET    /api/admin/projects/health                      ADMIN, 진행률·지연 업무 집계

회의실 / 예약
GET    /api/rooms · /api/rooms/{id}
POST   /api/rooms · PATCH /{id} · DELETE /{id}         ADMIN, DELETE는 소프트 삭제
GET    /api/bookings?start=&end=&roomId=               기간 조회
GET    /api/bookings/me?start=&end=
GET    /api/bookings/{id}
POST   /api/bookings                                   409: 시간 중복
PATCH  /api/bookings/{id}                              호스트 또는 ADMIN
DELETE /api/bookings/{id}                              호스트 또는 ADMIN

관리자
GET    /api/admin/dashboard                            ADMIN, 평균 가동률·여유 인력·과배정 상위
```

예외는 `GlobalExceptionHandler`가 일괄 처리하고, 페이징 목록은 `PageResponse<T>`로 감싼다.

---

## 알려진 제약

구현하면서 확인했지만 아직 해결하지 않은 것들이다. 설계 문서에 적어 둔 내용과 실제 구현이 어긋나는 지점도 함께 적는다.

### 인증

- **리프레시 토큰은 회전되므로 클라이언트가 항상 최신 쿠키를 들고 있어야 한다.** 재발급 응답의 `Set-Cookie` 를 무시하는 클라이언트는 다음 재발급에서 401을 받는다.
- **V15 적용 시 기존 리프레시 토큰이 전부 삭제된다.** bcrypt 해시에서 selector 를 복원할 수 없어 기존 행을 이전할 수 없다. 배포 후 전 사용자가 한 번 재로그인해야 한다. 액세스 토큰은 15분 뒤 만료되므로 그 외 영향은 없다.
- 재사용 탐지가 걸리면 해당 계정의 **모든 기기** 세션이 끊긴다. 기기별로 끊고 싶다면 토큰 계열(family) 식별자를 따로 두어야 한다.

### 그 외

- **배포 환경이 없다.** 로컬 Docker Compose 기동만 지원한다.
- **단일 타임존 가정.** 모든 시각을 `timestamptz`로 저장하되 UI는 `Asia/Seoul` 고정이다(설계 결정 D6). 다지역 운영 시 재설계가 필요하다.
- **알림 없음.** 예약 생성·변경·시작 알림은 별도 하위 과제로 분리했고 구현하지 않았다(설계 결정 D7).
- **테스트 컨테이너는 PostgreSQL 16, Compose는 17이다.** 사용 중인 기능 범위에서는 차이가 없으나 버전을 맞추는 편이 낫다.

---

## 문서

설계는 구현 전에 문서로 먼저 확정했다. 결정 사항에는 이유를 함께 적었고, 구현 중에 뒤집지 않는 것을 원칙으로 삼았다.

| 문서 | 내용 |
|---|---|
| [`docs/superpowers/specs/2026-03-20-workforce-allocation-design.md`](docs/superpowers/specs/2026-03-20-workforce-allocation-design.md) | 인증·구성원·스킬·투입률 설계. 가동률 상한 강제 방식, 리프레시 토큰 회전·재사용 탐지, 입력 검증 규칙, API 계약 |
| [`docs/superpowers/specs/2026-05-29-room-booking-design.md`](docs/superpowers/specs/2026-05-29-room-booking-design.md) | 회의실 예약 설계. 결정 8건(D1~D8)과 각각의 근거, 데이터 모델, 캘린더 라이브러리 검토 결과 |
| [`docs/superpowers/plans/`](docs/superpowers/plans/) | 위 두 설계의 단계별 구현 계획 |
