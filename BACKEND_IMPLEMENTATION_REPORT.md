# BACKEND IMPLEMENTATION REPORT — Smart Library (Phase 1)

> Ngày: 2026-12-02 · Phạm vi: Phase 0 (Audit) + Milestone 1–3. Milestone 4 **bị chặn** (xem mục G).
> Xác thực: **HTTP Basic, stateless** (theo Change Request; không có JWT).
>
> **Cập nhật:** trạng thái mới nhất (gồm CardGateway) nằm ở `BACKEND_IMPLEMENTATION_STATUS.md`; thiết kế tích hợp thẻ ở `CARD_GATEWAY_INTEGRATION_PLAN.md`. Mục G.1 "Milestone 4 bị chặn" dưới đây đã được thay bằng các tài liệu đó.

---

## A. Environment & Database Audit

### A.1 Môi trường
| Hạng mục | Giá trị thực tế |
|---|---|
| JDK chạy build/test | 25.0.5.1 (bytecode target `java.version=17`) |
| Spring Boot | **4.2.0** (Spring Framework 7, Spring Security 7, Hibernate ORM 7, Jackson 3) |
| Maven | Wrapper → **3.9.16** (đã đổi từ 3.10.2 vì Maven importer của IntelliJ không nạp được 3.10.2) |
| MySQL | **8.0.44**, local `localhost:3306` |
| Docker | Có cài Docker Desktop nhưng **daemon không chạy** → không dùng được Testcontainers |
| Git | Thư mục **không phải git repository** → không có `git status`/`git diff` để đối chiếu |

### A.2 Dependencies chính (pom.xml)
`spring-boot-starter-webmvc`, `-data-jpa`, `-validation`, `-security`, `mysql-connector-j` (runtime), `lombok`, `mapstruct 1.6.3` (+ `mapstruct-processor`, `lombok-mapstruct-binding`).
Test: `spring-boot-starter-webmvc-test`, `-data-jpa-test`, `-security-test` (JUnit 5, Mockito, AssertJ, Spring Security Test).

### A.3 Schema thực tế
Đã đối chiếu `SHOW CREATE TABLE` của DB `smart_library` với `src/main/resources/smart_library_full.sql` (v1.1): **khớp hoàn toàn**, 10 bảng, 0 dòng dữ liệu, không có cột lạ.

Điểm thiết kế quan trọng mà code dựa vào:
- `users`: `id BIGINT UNSIGNED`, `username` UNIQUE (`utf8mb4_0900_ai_ci` → **không phân biệt hoa thường**), `role ∈ {ADMIN, STUDENT}`, `status ∈ {ACTIVE, LOCKED, DISABLED}` (CHECK).
- `students`: `student_code VARCHAR(12)` UNIQUE, `user_id` NULL-able + UNIQUE + FK `ON DELETE SET NULL` → hồ sơ có thể tồn tại trước tài khoản; 1 tài khoản ↔ tối đa 1 hồ sơ.
- `cards`: `card_uid CHAR(16) ascii_bin` + CHECK `^[0-9A-F]{16}$`; generated column `current_student_id` + UNIQUE → **DB tự đảm bảo mỗi sinh viên chỉ có 1 thẻ hiện hành** (ACTIVE và PENDING/ISSUED/UNKNOWN), thẻ lịch sử không giới hạn.
- `card_operations`: `idempotency_key` UNIQUE; trạng thái có `UNKNOWN` và `RECONCILED` → schema đã sẵn cho mô hình "không retry mù".

### A.4 Vấn đề phát hiện ban đầu
1. **Bộ khung trước đó (copy từ OrderManagement) sai với schema**: `AbstractEntity` dùng UUID, `User` có first/last name/email/phone, role `LIBRARIAN/MEMBER`. → Đã thay toàn bộ.
2. **`ddl-auto: update`** (do mình thêm ở bước trước) vi phạm yêu cầu không sửa schema âm thầm. Đã kiểm tra: Hibernate **chưa** chạy với cấu hình đó (không có cột lạ trong `information_schema`). → Đổi sang `validate`.
3. **Mật khẩu DB hardcode** trong `application.yaml`. → Chuyển sang biến môi trường `DB_PASSWORD`.
4. Không tìm thấy Applet / APDU contract / JCIDE Simulator trên máy (đã quét `IdeaProjects`, `Documents`, `Desktop`).

---

## B. Implemented Features

| Module | API | Controller | Service | Repository | Status |
|---|---|---|---|---|---|
| Auth | `GET /api/v1/auth/me` | `AuthController` | `AuthService` | `UserRepository` | ✅ Done + tested |
| User | `POST /api/v1/users` | `UserController` | `UserService` | `UserRepository`, (`StudentService`) | ✅ Done + tested |
| User | `PATCH /api/v1/users/{id}/status` | `UserController` | `UserService` | `UserRepository` | ✅ Done + tested |
| Student | `POST /api/v1/students` | `StudentController` | `StudentService` | `StudentRepository` | ✅ Done + tested |
| Student | `GET /api/v1/students` (search/page/sort) | `StudentController` | `StudentService` | `StudentRepository` + `StudentSpecifications` | ✅ Done + tested |
| Student | `GET /api/v1/students/{id}` | `StudentController` | `StudentService` | `StudentRepository` | ✅ Done + tested |
| Student | `PATCH /api/v1/students/{id}` | `StudentController` | `StudentService` | `StudentRepository` | ✅ Done + tested |
| Student | `GET /api/v1/students/me` | `StudentController` | `StudentService` | `StudentRepository` | ✅ Done + tested |
| Card | `GET /api/v1/cards` | `CardController` | `CardQueryService` | `CardRepository` + `CardSpecifications` | ✅ Done + tested |
| Card | `GET /api/v1/cards/{id}` | `CardController` | `CardQueryService` | `CardRepository` | ✅ Done + tested |
| Card | `GET /api/v1/students/{id}/cards` | `CardController` | `CardQueryService` | `CardRepository` | ✅ Done + tested |
| Card | `GET /api/v1/cards/{id}/operations` | `CardController` | `CardQueryService` | `CardOperationRepository` | ✅ Done + tested |
| Bootstrap | Tạo ADMIN đầu tiên từ biến môi trường | — | `AdminBootstrap` → `UserService` | — | ✅ Done, kiểm chứng thủ công (mục I) |
| CardGateway | SELECT / GET_STATUS / APDU | — | — | — | ⛔ Blocked (mục G) |

Không có API nào ghi vào `cards` / `card_operations`: **không có ISSUE_CARD giả lập bằng INSERT**.

---

## C. Architecture Review

### C.1 Package structure (Modular Monolith, theo feature)
```
org.example.smartlibrary
├── common/{api, paging, persistence, web}   ApiResponse/ApiError/PageMeta, SortWhitelist, BaseEntity, LikePatterns, RequestIdFilter
├── config/                                   ClockConfig
├── exception/                                ErrorCode, BusinessException, ErrorResponses, GlobalExceptionHandler
├── security/                                 SecurityConfig, AppUserPrincipal, AppUserDetailsService, CurrentUser,
│                                             RestAuthenticationEntryPoint, RestAccessDeniedHandler, SecurityErrorWriter
├── auth/{controller, dto, service}
├── user/{controller, dto, entity, mapper, repository, service, bootstrap}
├── student/{controller, dto, entity, mapper, repository, service}
└── card/{controller, dto, entity, mapper, repository, service}
```
Giữ base package `org.example.smartlibrary` (đã có sẵn, khớp `groupId`) thay vì `com.smartlibrary` để không phải đổi cấu trúc project.

### C.2 Design decisions
- **Service là class cụ thể, không tách Interface/Impl** như OrderManagement: mỗi service chỉ có 1 implementation; Mockito mock được class; interface chỉ thêm file mà không thêm lợi ích. Abstraction sẽ được thêm đúng chỗ cần nhiều implementation (vd. `CardTransport` ở Milestone 4).
- **Chỉ dùng MapStruct** (bỏ ModelMapper của OrderManagement, tránh 2 thư viện mapping cùng làm một việc). Không có `@Data` trên Entity; Entity có constructor `protected`, factory method và method nghiệp vụ (`User.changeStatus`, `Student.updateProfile`) thay vì setter tràn lan.
- **Quan hệ giữa các bảng map bằng cột id (`Long studentId`, `Long userId`)** thay vì `@ManyToOne` → không có lazy-loading, không có N+1, mỗi module tự sở hữu entity của mình.
- **`CurrentUser`** (record `userId + role`) được Controller truyền xuống Service → Service không đọc `SecurityContextHolder`, dễ unit test, kiểm tra ownership tường minh.
- **`ErrorCode` dạng enum chuỗi** (`STUDENT_NOT_FOUND`...) thay cho mã số `4040101` của OrderManagement: Android `switch` trên chuỗi ổn định, HTTP status gắn liền mỗi mã.
- **Response envelope**: thành công `{"data": ..., "page": ...}`, lỗi `{"error": {code, message, requestId, fieldErrors}}`; **HTTP status luôn phản ánh đúng kết quả** (không trả 200 cho lỗi).
- **Request ID**: `RequestIdFilter` chạy trước Spring Security, nhận `X-Request-Id` hợp lệ từ client (regex chống log injection) hoặc sinh UUID; có trong MDC log, header response và `error.requestId`.
- **Sort whitelist**: sort theo field không cho phép → 400 `INVALID_SORT` (OrderManagement âm thầm bỏ qua; ở đây báo lỗi rõ ràng và chặn sort theo field nội bộ). `max-page-size = 100`.

### C.3 SOLID / SRP
- `UserService`: quản trị tài khoản. `AuthService`: thông tin người đang đăng nhập. `StudentService`: hồ sơ + liên kết tài khoản. `CardQueryService`: đọc metadata thẻ + ownership. Tầng security tách riêng entry point (401), access-denied handler (403), writer JSON dùng chung (DRY với `ErrorResponses`).
- Controller chỉ: nhận request → `@Valid` → gọi 1 method service → bọc `ApiResponse`.

### C.4 Transaction boundaries
| Method | Transaction | Lý do |
|---|---|---|
| `UserService.createUser` | `@Transactional` | Tạo user **và** liên kết hồ sơ là 1 đơn vị: liên kết thất bại → user bị rollback (đã test với transaction thật). |
| `UserService.updateStatus`, `StudentService.create/update` | `@Transactional` | Ghi đơn lẻ. |
| `AuthService.currentAccount` | `@Transactional` | 1 câu `UPDATE last_login_at`. |
| Mọi truy vấn đọc, `CardQueryService` | `readOnly = true` | |
- Không có I/O ngoài (APDU, HTTP) trong bất kỳ transaction nào ở phase này.

### C.5 Race conditions đã xử lý (và lý do cụ thể)
| Race | Cách xử lý | Test |
|---|---|---|
| 2 admin cùng tạo tài khoản cho **cùng một hồ sơ** | `UPDATE students SET user_id=? WHERE id=? AND user_id IS NULL` (conditional update, atomic). Request thứ 2 chờ row lock, cập nhật 0 dòng → 409 + rollback user. Không cần `SELECT ... FOR UPDATE`. | `concurrentLinksToSameProfile_exactlyOneWins` |
| 2 request cùng tạo **cùng username** | Pre-check cho thông báo rõ + UNIQUE `uq_users_username` là bảo đảm thật; `DataIntegrityViolationException` → 409. | `concurrentSameUsername_exactlyOneWins` |
| 2 request cùng tạo **cùng MSSV** | Tương tự với `uq_students_student_code`. | unit test |
| 2 admin PATCH các field khác nhau của cùng hồ sơ | `@DynamicUpdate` trên `Student` → chỉ UPDATE cột thay đổi, không ghi đè giá trị cũ lên cột kia. | — |
| Admin khoá tài khoản trong khi user đang dùng | Basic Auth xác thực lại **mỗi request** từ DB → hiệu lực ngay request kế tiếp. | `lockingAnAccount_takesEffectOnItsNextRequest` |
Không thêm optimistic/pessimistic lock nào khác vì không có race tương ứng.

### C.6 Security architecture
Xem mục F.

---

## D. Database Review

### D.1 Entity mapping
| Bảng | Entity | Ghi chú |
|---|---|---|
| users | `User` | Enum `@Enumerated(STRING)` + `@JdbcTypeCode(VARCHAR)` để khớp `VARCHAR(16)` (Hibernate 7 mặc định map enum sang kiểu `enum` của MySQL). |
| students | `Student` | `user_id` map **read-only**; chỉ ghi qua `StudentRepository.linkUser`. `student_code` `updatable=false`. `@DynamicUpdate`. |
| cards | `Card` | Read-only. `card_uid` `columnDefinition="char(16)"`, TINYINT `columnDefinition="tinyint unsigned"`. `current_student_id` (generated) map read-only → `isCurrent()`. |
| card_operations | `CardOperation` | Read-only. `idempotency_key` không trả ra API. |
| books, book_copies, loans, card_transactions, card_revocations, reconciliation_issues | — | **Chưa map** (ngoài phạm vi Milestone 1–3). |
- `BaseEntity`: `id` IDENTITY, `created_at`/`updated_at` set bởi ứng dụng (`Instant`, UTC).
- Múi giờ: `hibernate.jdbc.time_zone=UTC` + JDBC `connectionTimeZone=UTC&forceConnectionTimeZoneToSession=true` → cả giá trị app ghi lẫn `DEFAULT CURRENT_TIMESTAMP` của phiên app đều là UTC.
- **`ddl-auto: validate`** chạy mỗi lần khởi động: đã pass trên DB `smart_library` thật và `smart_library_test`.

### D.2 Foreign keys / Unique / Indexes được code dựa vào
- `uq_users_username`, `uq_students_student_code`, `uq_students_user_id`, `uq_cards_card_uid`, `uq_cards_current_student`, `fk_cards_student` → đều có test trong `SchemaConstraintsTest`.
- Truy vấn dùng index sẵn có: `students` theo `user_id`/`student_code` (unique index), `cards` theo `student_id` (`ix_cards_student`), `card_operations` theo `card_id` (`ix_operations_card_status`, prefix).
- Tìm kiếm `fullName LIKE '%x%'` không dùng được index — chấp nhận được với quy mô 1 trường; nếu dữ liệu lớn cân nhắc FULLTEXT.

### D.3 Migration / thay đổi schema
**Không có thay đổi schema nào.** Không có migration cần chạy. Không DROP/ALTER bất cứ thứ gì trên `smart_library`.
Test tạo thêm **database riêng `smart_library_test`** (từ chính `smart_library_full.sql`) — có guard từ chối khởi tạo nếu tên schema không kết thúc bằng `_test`.

---

## E. Testing Report

### E.1 Lệnh đã chạy
```
./mvnw -DskipTests clean compile         # BUILD SUCCESS
./mvnw test                              # BUILD SUCCESS — Tests run: 94, Failures: 0, Errors: 0, Skipped: 0
./mvnw -DskipTests package + java -jar   # khởi động thật trên smart_library (validate pass) và smart_library_test (mục I)
```
(Biến môi trường khi chạy test: `DB_PASSWORD`.)

### E.2 Kết quả
| Test class | Loại | Số test | Kết quả |
|---|---|---|---|
| `UserServiceTest` | Unit (Mockito, BCrypt thật) | 11 | ✅ |
| `StudentServiceTest` | Unit | 10 | ✅ |
| `CardQueryServiceTest` | Unit (ownership) | 8 | ✅ |
| `AppUserDetailsServiceTest` | Unit (security) | 6 | ✅ |
| `PagingAndLikeTest` | Unit | 2 | ✅ |
| `AuthSecurityIntegrationTest` | MockMvc + MySQL, full security chain | 16 | ✅ |
| `UserManagementIntegrationTest` | MockMvc + MySQL | 11 | ✅ |
| `StudentIntegrationTest` | MockMvc + MySQL | 10 | ✅ |
| `CardIntegrationTest` | MockMvc + MySQL | 7 | ✅ |
| `UserCreationTransactionTest` | Transaction thật + đồng thời (không rollback tự động) | 4 | ✅ |
| `SchemaConstraintsTest` | `@DataJpaTest` + MySQL constraints | 8 | ✅ |
| `SmartLibraryApplicationTests` | Context + schema validate | 1 | ✅ |
| **Tổng** | | **94** | **94 pass, 0 fail, 0 skip** |

### E.3 Đối chiếu test bắt buộc (Change Request §7)
| Yêu cầu | Test |
|---|---|
| Basic đúng → 200 | `correctCredentials_returnAccountRoleAndStudentId`, `adminLogin_hasNoStudentId` |
| Sai password → 401 | `wrongPassword_is401InvalidCredentials` |
| Username không tồn tại → 401 | `unknownUsername_isIndistinguishableFromWrongPassword` |
| Không có header → 401 | `missingAuthorizationHeader_is401WithBasicChallenge` |
| Header Basic không hợp lệ → 401 | `malformedBasicHeader_is401` |
| LOCKED → 401 | `lockedAccount_withCorrectPassword_is401AccountLocked` (+ `..._withWrongPassword_doesNotRevealLockStatus`) |
| DISABLED → 401 | `disabledAccount_is401AccountDisabled` |
| ADMIN gọi API ADMIN → OK | `adminCallingAdminApi_succeeds`, toàn bộ `UserManagement/Student/Card` IT |
| STUDENT gọi API ADMIN → 403 | `studentCallingAdminApi_is403`, `studentCannotListAllCards` |
| STUDENT chỉ xem dữ liệu của mình | `studentSeesOwnProfileOnly`, `studentReadsOwnCard_butNotAnotherStudentsCard`, `studentCardHistory_ownershipEnforced`, `operationJournal_pagedAndOwnershipEnforced` |
| BCrypt hashing & verify | `createStudentAccount_storesBcryptHash...` (unit), `createStudentAccount_linksProfile_storesBcryptHash_andCanLogIn` (IT) |
| Request sau không tự có quyền | `successfulLogin_grantsNothingToLaterRequestsWithoutCredentials` (+ kiểm tra không có `Set-Cookie`) |

### E.4 Ghi chú / giới hạn của test
- **Testcontainers không dùng được** (Docker daemon tắt) → integration test chạy trên MySQL local, schema `smart_library_test`. Cần MySQL đang chạy + `DB_PASSWORD`. Nếu bật Docker, có thể chuyển sang Testcontainers bằng cách thay datasource trong `application-test.yaml`.
- Test trong transaction tự rollback không chứng minh được rollback thật → đã viết riêng `UserCreationTransactionTest` (commit thật, dọn dữ liệu sau test).
- Phát hiện nhờ test: service ban đầu insert user **trước** khi kiểm tra hồ sơ tồn tại → đã sửa thứ tự (kiểm tra trước, không ghi thừa).
- `AdminBootstrap` chưa có test tự động; đã kiểm chứng thủ công (mục I).

---

## F. Security Review

| Hạng mục | Triển khai |
|---|---|
| Cơ chế | Spring Security **HTTP Basic**, `SessionCreationPolicy.STATELESS`, tắt `formLogin`, `logout`, `requestCache`. Không có cookie/session/JWT. |
| CSRF | **Tắt có chủ đích**: CSRF lợi dụng credential mà *trình duyệt tự gắn* (cookie). API không phát cookie; Android gắn header `Authorization` tường minh. |
| Password | `BCryptPasswordEncoder` (strength 10). Chặn password > 72 byte UTF-8 (giới hạn của BCrypt) → 400. `CreateUserRequest.toString()` và `AppUserPrincipal.toString()` không chứa password/hash; `eraseCredentials()` xoá hash khỏi SecurityContext sau xác thực. |
| UserDetailsService | `AppUserDetailsService` đọc MySQL mỗi request; principal immutable, tạo mới mỗi request → không có state mutable dùng chung giữa các request đồng thời. |
| Trạng thái tài khoản | LOCKED → `isAccountNonLocked=false`, DISABLED → `isEnabled=false`. **Kiểm tra sau khi đúng mật khẩu** (`postAuthenticationChecks`) → không lộ "tài khoản tồn tại và bị khoá" cho người không biết mật khẩu. |
| Login failure | Sai mật khẩu và username không tồn tại trả **cùng** `401 INVALID_CREDENTIALS`. `DaoAuthenticationProvider` có sẵn chống timing attack cho user không tồn tại. |
| 401 vs 403 | 401: `AUTHENTICATION_REQUIRED` / `INVALID_CREDENTIALS` / `ACCOUNT_LOCKED` / `ACCOUNT_DISABLED` (+ `WWW-Authenticate: Basic realm="SmartLibrary"`). 403: `ACCESS_DENIED`. |
| Roles & URL rules | Khai báo tập trung trong `SecurityConfig`, kết thúc bằng **`anyRequest().denyAll()`** → endpoint mới bị đóng cho tới khi có rule (test `endpointWithoutAnExplicitRule_isDeniedByDefault`). |
| Ownership | Kiểm tra ở **Service** (`CardQueryService.requireOwnStudent`), không chỉ dựa vào role ở URL. `/students/me` lấy hồ sơ theo `userId` của principal, không nhận id từ client. |
| Admin | Không có đăng ký công khai; chỉ ADMIN tạo được tài khoản. Không có admin mặc định trong source: admin đầu tiên tạo qua `AdminBootstrap` từ biến môi trường, tự bỏ qua nếu đã có ADMIN. Admin không đổi được trạng thái của chính mình (422). |
| SQL injection | Chỉ dùng Spring Data derived query, JPQL có tham số, Criteria API; ký tự `%`/`_` trong keyword được escape (`LikePatterns`). Sort chỉ nhận field trong whitelist. |
| Dữ liệu nhạy cảm | Không trả `password_hash`, không trả `idempotency_key`. Không trả stacktrace/SQL/tên constraint (chỉ log). Hibernate SQL log không log tham số bind. |
| Phân biệt 3 cơ chế | (1) Mật khẩu Android = HTTP Basic (bảng `users`). (2) PIN Java Card = `VERIFY_PIN` trên chip. (3) PUK = quản trị Applet. Backend hiện **không lưu, không nhận, không log PIN/PUK**; `pin_tries_left`/`puk_tries_left` chỉ là số lần thử còn lại đã đồng bộ. |
| HTTPS | **Bắt buộc khi triển khai qua mạng**: Basic gửi credential ở mỗi request (chỉ base64). Hiện app chạy HTTP để dev → cần TLS (reverse proxy hoặc `server.ssl.*`) và Android không bật cleartext ngoài môi trường dev. |
| Android | Lưu credential bằng Android Keystore / EncryptedSharedPreferences (không plaintext SharedPreferences, không log). Logout = xoá credential + bỏ header; server không có API logout. |

---

## G. Known Issues & Remaining Work

### G.1 Blockers
1. **Milestone 4 — CardGateway: BỊ CHẶN.** Không có Java Card Simulator/JCIDE, `LibraryApplet`, APDU contract (17 lệnh) hay AID thực tế trên máy. Theo yêu cầu, **không** viết transport giả định (socket/PC/SC) và **không** tạo fake gateway rồi báo đã tích hợp. Cần từ nhóm: APDU contract, AID, cách simulator expose transport (PC/SC qua virtual reader? socket? jcardsim in-process?).
2. **Docker daemon tắt** → chưa dùng Testcontainers.

### G.2 Thiết kế đề xuất cho Milestone 4 (chưa code)
- `CardTransport` (gửi/nhận byte, 1 implementation theo transport đã xác minh) → `CardGateway` (API nghiệp vụ: `selectApplet`, `getStatus`) dùng `ApduCommandEncoder` / `ApduResponseDecoder` / `StatusWordMapper` (SW → `ErrorCode`). Phiên kết nối được giữ theo từng thẻ, có timeout, đóng trong `finally`.
- Lệnh ghi theo 3 bước, **không giữ transaction MySQL qua APDU**:
  (1) TX ngắn: INSERT `card_operations` (`PREPARED`, `idempotency_key` từ client) → commit;
  (2) đánh dấu `IN_FLIGHT` → gửi APDU (ngoài transaction);
  (3) TX ngắn: `SUCCEEDED`/`FAILED` theo SW; **mất kết nối/timeout sau khi gửi → `UNKNOWN`**, không retry; đối soát bằng `GET_STATUS` (counter) → `RECONCILED` / `reconciliation_issues`.
  Request lặp lại cùng `idempotency_key` trả kết quả của operation đã có.
- Chỉ đặt `cards.issuance_status = ISSUED` khi ISSUE_CARD trả SW `9000` hợp lệ.

### G.3 Technical debt / hạn chế đã biết
- **Không có chống brute-force** cho Basic Auth (không giới hạn số lần sai mật khẩu). Cần rate limit (theo IP/username) trước khi đưa ra mạng thật.
- **Chi phí BCrypt mỗi request** (~50–100 ms CPU/request, strength 10) do Basic xác thực lại mọi request. Chấp nhận được với tải đồ án; nếu cần giảm tải phải cân nhắc giữa giảm strength và cache xác thực (cache sẽ làm việc khoá tài khoản không còn hiệu lực ngay).
- `GET /auth/me` có ghi `last_login_at` (GET có side effect, có chủ đích vì đây là "login call" của Android).
- PATCH student: `null` = giữ nguyên → **không xoá được** một field tuỳ chọn (vd. xoá avatar). Mã SV không sửa được qua API.
- Bảo vệ "admin cuối cùng" chỉ ở mức chặn tự khoá chính mình.
- Response tạo mới trả `createdAt` với độ chính xác micro-giây, DB lưu `DATETIME(3)` (mili-giây) → lần đọc sau có thể lệch < 1 ms.
- Dữ liệu chèn **bằng script/CLI** phải chạy `SET time_zone = '+00:00'` trước, vì `DEFAULT CURRENT_TIMESTAMP` dùng múi giờ phiên (đã quan sát lệch +7h khi insert bằng mysql CLI giờ +07:00).
- `smart_library_full.sql` nằm trong `src/main/resources` nên bị đóng gói vào JAR; nên chuyển sang thư mục `db/` (cần sửa đường dẫn trong `TestSchemaInitializer`).
- Chưa có: list/search users, đổi/đặt lại mật khẩu, books/copies/loans, revocation, reconciliation.
- Project chưa có git → nên `git init` để theo dõi thay đổi.

### G.4 Cần System Architect phê duyệt
1. Quy ước **tài khoản STUDENT bắt buộc gắn với hồ sơ có sẵn** lúc tạo (luồng: tạo hồ sơ → tạo tài khoản). Hồ sơ không tài khoản thì được phép.
2. Định dạng MSSV `^[A-Za-z0-9]{4,12}$`, lưu chữ HOA; username `^[A-Za-z0-9._-]{3,80}$`, lưu chữ thường.
3. STUDENT xem thẻ/hồ sơ người khác → **403** (thay vì 404 để che sự tồn tại).
4. Phương án rate limiting và TLS cho môi trường triển khai.
5. Transport và AID cho Milestone 4.

---

## H. Files Changed

**Đã sửa**
| File | Lý do |
|---|---|
| `pom.xml` | Thêm validation, security, MapStruct 1.6.3, security-test; cấu hình annotation processors (Lombok + MapStruct). |
| `src/main/resources/application.yaml` | `ddl-auto: validate`, credential từ env, UTC, `open-in-view: false`, `max-page-size`, cấu hình bootstrap admin, requestId trong log. |
| `.mvn/wrapper/maven-wrapper.properties` | Maven 3.10.2 → 3.9.16 (sửa lỗi IntelliJ không resolve symbol). |
| `src/test/java/.../SmartLibraryApplicationTests.java` | Chạy với profile test + khởi tạo schema test. |

**Đã xoá** (bộ khung tạm copy từ OrderManagement ở bước trước, sai schema): `common/*`, `config/*`, `exception/MH*`, `entity/AbstractEntity`, `entity/User`, `repository/UserRepo`, `utils/*`.

**Mới — main** (`src/main/java/org/example/smartlibrary/`)
- `common/api/` ApiResponse, ApiError, FieldViolation, PageMeta — envelope response.
- `common/paging/SortWhitelist`, `common/persistence/{BaseEntity, LikePatterns}`, `common/web/RequestIdFilter`, `config/ClockConfig`.
- `exception/` ErrorCode, BusinessException, ErrorResponses, GlobalExceptionHandler.
- `security/` SecurityConfig, AppUserPrincipal, AppUserDetailsService, CurrentUser, RestAuthenticationEntryPoint, RestAccessDeniedHandler, SecurityErrorWriter.
- `auth/` AuthController, AuthService, CurrentAccountResponse.
- `user/` User, UserRole, UserStatus, UserRepository, CreateUserRequest, UpdateUserStatusRequest, UserResponse, UserMapper, UserService, UserController, bootstrap/{AdminBootstrap, BootstrapAdminProperties}.
- `student/` Student, StudentRepository, StudentSpecifications, StudentSearchCriteria, CreateStudentRequest, UpdateStudentRequest, StudentResponse, StudentMapper, StudentService, StudentController.
- `card/` Card, CardOperation, CardIssuanceStatus, CardManagementStatus, CardOperationType, CardOperationStatus, CardRepository, CardOperationRepository, CardSpecifications, CardSearchCriteria, CardResponse, CardOperationResponse, CardMapper, CardQueryService, CardController.

**Mới — test** (`src/test/`)
- `resources/application-test.yaml`; `support/{TestSchemaInitializer, IntegrationTest, TestData, Entities}`.
- 11 test class liệt kê ở mục E.2.
- `BACKEND_IMPLEMENTATION_REPORT.md` (file này).

---

## I. API Examples

Lấy từ lần chạy thật (`java -jar`, DB `smart_library_test`, dữ liệu đã xoá sau đó). Mọi request đều có header `Authorization: Basic base64(username:password)`; mọi response có header `X-Request-Id`.

**Khởi tạo admin đầu tiên (một lần):**
```
SMARTLIB_BOOTSTRAP_ADMIN=true SMARTLIB_ADMIN_USERNAME=demo-admin SMARTLIB_ADMIN_PASSWORD=*** DB_PASSWORD=*** java -jar SmartLibrary.jar
→ WARN AdminBootstrap: Bootstrap ADMIN 'demo-admin' created. Disable SMARTLIB_BOOTSTRAP_ADMIN ...
```

**GET /api/v1/auth/me** (admin) → 200
```json
{"data":{"id":274,"username":"demo-admin","role":"ADMIN","status":"ACTIVE","studentId":null}}
```

**POST /api/v1/students** (ADMIN) → 201
```json
// request
{"studentCode":"b21dccn001","fullName":"Nguyen Van An","dateOfBirth":"2003-04-05","classDepartment":"D21CQAT01","avatarUrl":"https://cdn.example.org/avatars/b21dccn001.png"}
// response
{"data":{"id":146,"studentCode":"B21DCCN001","fullName":"Nguyen Van An","dateOfBirth":"2003-04-05","classDepartment":"D21CQAT01","avatarUrl":"https://cdn.example.org/avatars/b21dccn001.png","userId":null,"createdAt":"2026-12-02T09:02:17.753140Z","updatedAt":"2026-12-02T09:02:17.753140Z"}}
```
MSSV trùng → 409
```json
{"error":{"code":"STUDENT_CODE_ALREADY_EXISTS","message":"Student code already exists","requestId":"105c2bb1-d051-43c8-b319-c7cfb8a1973e"}}
```
Dữ liệu không hợp lệ `{"studentCode":"x","fullName":"","dateOfBirth":"2999-01-01"}` → 400
```json
{"error":{"code":"VALIDATION_FAILED","message":"Request validation failed","requestId":"9467f675-...","fieldErrors":[{"field":"dateOfBirth","message":"must be a past date"},{"field":"fullName","message":"must not be blank"},{"field":"studentCode","message":"must be 4-12 letters or digits"}]}}
```

**POST /api/v1/users** (ADMIN) → 201
```json
// request
{"username":"student001","password":"<mật khẩu>","role":"STUDENT","studentId":146}
// response
{"data":{"id":275,"username":"student001","role":"STUDENT","status":"ACTIVE","studentId":146,"lastLoginAt":null,"createdAt":"2026-12-02T09:02:19.479082Z"}}
```

**GET /api/v1/auth/me** (student) → 200
```json
{"data":{"id":275,"username":"student001","role":"STUDENT","status":"ACTIVE","studentId":146}}
```

**GET /api/v1/students/me** (STUDENT) → 200
```json
{"data":{"id":146,"studentCode":"B21DCCN001","fullName":"Nguyen Van An","dateOfBirth":"2003-04-05","classDepartment":"D21CQAT01","avatarUrl":"https://cdn.example.org/avatars/b21dccn001.png","userId":275,"createdAt":"2026-12-02T09:02:17.753Z","updatedAt":"2026-12-02T09:02:19.493Z"}}
```

**GET /api/v1/students?keyword=nguyen&hasAccount=true&sort=fullName,asc&page=0&size=10** (ADMIN) → 200
```json
{"data":[{"id":146,"studentCode":"B21DCCN001","fullName":"Nguyen Van An", "...": "..."}],"page":{"number":0,"size":10,"totalElements":1,"totalPages":1}}
```
Sort field không cho phép (`sort=userId,desc`) → 400 `INVALID_SORT`. Sort được phép: `studentCode, fullName, classDepartment, createdAt`.

**PATCH /api/v1/students/146** (ADMIN) `{"classDepartment":"D21CQAT02"}` → 200, chỉ field được gửi thay đổi.

**GET /api/v1/students/999999** → 404
```json
{"error":{"code":"STUDENT_NOT_FOUND","message":"Student not found","requestId":"8bc7c6d4-85e0-4bcf-8381-56e7704ec74f"}}
```

**GET /api/v1/cards?managementStatus=ACTIVE** (ADMIN) → 200 (lọc thêm: `studentId`, `cardUid`, `issuanceStatus`)
```json
{"data":[{"id":76,"cardUid":"0A1B2C3D4E5F6071","studentId":146,"issuanceStatus":"ISSUED","managementStatus":"ACTIVE","current":true,"expiresOn":"2030-06-30","issuedAt":"2026-11-20T02:00:00Z","synced":{"appletState":1,"pinTriesLeft":3,"pukTriesLeft":5,"counter":12,"balanceVnd":150000,"debtVnd":0,"at":"2026-12-01T08:30:00Z"},"createdAt":"...","updatedAt":"..."}],"page":{"number":0,"size":10,"totalElements":1,"totalPages":1}}
```
`synced.*` = giá trị đọc từ chip tại thời điểm `synced.at`, **không phải** trạng thái hiện tại của Applet.

**GET /api/v1/cards/76** (STUDENT sở hữu) → 200 (cùng dạng như trên). Thẻ của người khác → 403 `ACCESS_DENIED`.

**GET /api/v1/students/146/cards** (STUDENT sở hữu hoặc ADMIN) → 200, danh sách thẻ (kể cả thẻ lịch sử), mới nhất trước.

**GET /api/v1/cards/76/operations** → 200
```json
{"data":[{"id":47,"cardId":76,"actorUserId":274,"operationType":"ISSUE_CARD","status":"SUCCEEDED","swHex":"9000","bookCopyCode":null,"amountVnd":null,"failureReason":null,"startedAt":"2026-11-20T01:59:58Z","completedAt":"2026-11-20T02:00:00Z","createdAt":"..."}],"page":{"number":0,"size":10,"totalElements":1,"totalPages":1}}
```
(Dữ liệu thẻ/operation trong ví dụ được chèn bằng SQL để minh hoạ, vì chưa có luồng ISSUE thật.)

**GET /api/v1/students** bởi STUDENT → 403
```json
{"error":{"code":"ACCESS_DENIED","message":"You do not have permission to access this resource","requestId":"24863573-..."}}
```

**PATCH /api/v1/users/275/status** (ADMIN) `{"status":"LOCKED"}` → 200
```json
{"data":{"id":275,"username":"student001","role":"STUDENT","status":"LOCKED","studentId":146,"lastLoginAt":"2026-12-02T09:02:20.066Z","createdAt":"2026-12-02T09:02:19.479Z"}}
```
Ngay request kế tiếp của student001 → 401
```json
{"error":{"code":"ACCOUNT_LOCKED","message":"Account is locked","requestId":"786ca602-cf3d-4918-8d49-bd6911600112"}}
```

**Lỗi xác thực**
| Tình huống | HTTP | `error.code` |
|---|---|---|
| Không có header Authorization | 401 (+ `WWW-Authenticate: Basic realm="SmartLibrary"`) | `AUTHENTICATION_REQUIRED` |
| Sai mật khẩu / username không tồn tại / header Basic hỏng | 401 | `INVALID_CREDENTIALS` |
| Đúng mật khẩu, tài khoản LOCKED / DISABLED | 401 | `ACCOUNT_LOCKED` / `ACCOUNT_DISABLED` |
| Đúng tài khoản nhưng không đủ quyền | 403 | `ACCESS_DENIED` |

---

## Final Quality Gate

| Tiêu chí | Kết quả |
|---|---|
| Controller không chứa nghiệp vụ | ✅ |
| Không expose JPA Entity | ✅ (chỉ record DTO) |
| Không hardcode password/secret | ✅ (DB password, admin password đều từ env) |
| Không thiếu authorization | ✅ URL rules + `denyAll` mặc định + ownership ở service |
| Không SQL injection | ✅ |
| Không N+1 | ✅ (đã xem SQL log: số query mỗi request là hằng số, không có association lazy) |
| Không transaction kéo dài qua APDU I/O | ✅ (chưa có APDU; thiết kế M4 tách transaction) |
| Exception handling nhất quán | ✅ |
| Không log thông tin nhạy cảm | ✅ |
| Không phá schema MySQL | ✅ (`validate`, không DDL, DB thật vẫn 0 dòng) |
| Compile thành công | ✅ |
| Tests chạy thật, báo trung thực | ✅ 94/94 — giới hạn ghi ở E.4 |
| Không ghi đè thay đổi có sẵn | ✅ — lưu ý: không có git nên không đối chiếu được bằng `git diff`; các file bị xoá là bộ khung tạm tạo ở phiên trước |
