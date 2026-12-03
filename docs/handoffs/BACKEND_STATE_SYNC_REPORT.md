# SMART LIBRARY — BACKEND STATE SYNC REPORT

> **Ngày lập:** 2026-12-03 · **Người lập:** Backend Agent (Spring Boot) · **Loại:** audit, đồng bộ tiến độ, đối chiếu contract. **Không code feature mới** trong lượt này.
> **Phương pháp:** đọc lại toàn bộ source `src/main`, `src/test`, schema `smart_library_full.sql`; đối chiếu với `BACKEND_IMPLEMENTATION_REPORT.md`, `BACKEND_IMPLEMENTATION_STATUS.md`, `CARD_GATEWAY_INTEGRATION_PLAN.md`; Master Spec `SL-SPEC-001 v1.0` (repo Android); APDU Contract v1.0 (`C:\Users\Acer\Downloads\APDU_CONTRACT_SmartLibrary_v1.0.md`); tài liệu Android (`docs/ANDROID_*`, cập nhật 03/12 09:52–09:56) và Applet (`docs/APPLET_*`, cập nhật 02/12 19:41).
> **Quy ước nhãn:** **PASS** = có bằng chứng chạy thật được dẫn nguồn · **UNVERIFIED** = chưa kiểm chứng được trong lượt audit này · **Fake** = chỉ test với `FakeApduTransport`.
> Không có REST API Contract riêng ngoài Master Spec §4–6 (catalog **mục tiêu**, không phải inventory code). Báo cáo này **không** coi Master Spec là code đã triển khai.

---

## 1. Executive Summary

| Hạng mục | Trạng thái thực tế (03/12) | Bằng chứng |
|---|---|---|
| REST API đã code | **16 endpoint** (auth 1, users 2, students 5, cards 4, virtual-readers 1, card-sessions 3) | `grep @*Mapping` trên 5 controller |
| Test | Lần chạy đầy đủ gần nhất: **155 test, 147 pass, 0 fail, 8 skip** (8 skip = test Simulator opt-in) | `target/surefire-reports` 03/12 10:11 |
| Test Simulator thật | **8/8 PASS** (`CardSessionSimulatorRestTest` 6, `CardSessionNoCardSimulatorRestTest` 1, `PcscSimulatorPocTest` 1) | log chạy 03/12 10:10, mục 9 |
| CardGateway tích hợp thật | **SELECT + GET_STATUS** qua **Spring Boot REST → PC/SC → JCIDE/JAVACOS → Applet**: PASS. Mọi lệnh khác: chưa | mục 7 |
| REST Card Session thật | **PASS**: POST/GET status/DELETE, reader busy, idle timeout, CARD_NOT_PRESENT, 401/403 | mục 7 |
| ISSUE_CARD / VERIFY_PIN / GET_INFO | **Chưa triển khai endpoint.** Codec có; đề xuất ISSUE_CARD đã viết (plan §4) | mục 5–6 |
| Bảng MySQL có code | 4/10 bảng có entity (users, students, cards, card_operations); 6 bảng nghiệp vụ chưa có code | mục 5 |
| Git | **Không phải git repository** → không có commit/version history | `git status` → `fatal: not a git repository` |

**Blocker chính cho ISSUE_CARD:** O-1 (ngày sinh rỗng: ngữ nghĩa), O-2 (131 byte trên JCIDE, chưa kiểm), O-4 (rủi ro PUK hiển thị một lần), OD-01 (nhiều thẻ ảo).

---

## 2. Environment & Source Version

| Hạng mục | Giá trị | Nguồn kiểm chứng |
|---|---|---|
| JDK chạy | Oracle **Java 25.0.5.1** LTS | `java -version` |
| Java target | **17** (`<java.version>17`) | `pom.xml` |
| Build | Maven Wrapper → Apache Maven **3.9.16** | `./mvnw -v` |
| Spring Boot | **4.2.0** (Spring Security 7, Hibernate 7, Jackson 3 `tools.jackson`) | `pom.xml` |
| Thư viện khác | MapStruct 1.6.3, Lombok, mysql-connector-j, Bean Validation | `pom.xml` |
| MySQL | **8.0.44** Community, service `MySQL80` đang RUNNING | `mysqld --version`, `sc query` |
| Database app | `smart_library` (`ddl-auto=validate`, không auto-DDL) | `application.yaml` |
| Database test | `smart_library_test` (tạo từ `smart_library_full.sql` lần đầu) | `application-test.yaml`, `TestSchemaInitializer` |
| Số bảng | **10** (users, students, cards, card_operations, books, book_copies, loans, card_transactions, card_revocations, reconciliation_issues) | `smart_library_full.sql` |
| Secret | `DB_PASSWORD` lấy từ biến môi trường (`${DB_PASSWORD}`, cả app và test); không có trong source | `application*.yaml` (đã kiểm tra không có giá trị literal) |
| Simulator | JCIDE 7.3 + JAVACOS, reader `JAVACOS Virtual Contact Reader 0`, ATR `3BD01100C0FFB1209F1F07E8`, **T=1**, AID `F04C49420001` | ATR/T=1 theo Applet Agent; reader + AID do Backend chạy thật |
| Git / version | **Không có git**. Version Maven `0.0.1-SNAPSHOT`. Không thể truy vết thay đổi bằng commit | `git status` |

**Thay đổi sau ngày 02/12/2026** (theo mtime; toàn bộ source được tạo ngày 02/12):

| File | Thay đổi 03/12 |
|---|---|
| `src/test/.../integration/CardSessionSimulatorRestTest.java` | **Mới**: REST thật → PC/SC thật (6 test) |
| `src/test/.../integration/CardSessionNoCardSimulatorRestTest.java` | **Mới**: CARD_NOT_PRESENT trên reader thật trống |
| `src/test/.../support/SimulatorRestSupport.java` | **Mới**: HTTP client thật, tài khoản `SecureRandom`, dọn dữ liệu |
| `src/test/.../support/TracingApduTransport.java` | **Mới**: ghi hex APDU (che lệnh nhạy cảm) |
| `src/test/.../cardgateway/PcscSimulatorPocTest.java` | Sửa: in C-APDU/R-APDU |
| `src/main/resources/application.yaml` | Người dùng sửa tạm (ghi mật khẩu) rồi **trả về `${DB_PASSWORD}`**; hiện không có secret |
| `src/main/java/**` | **Không đổi** sau 02/12 |

---

## 3. Architecture

### 3.1 Package (modular monolith theo Spec §2.2)

```
org.example.smartlibrary
├── auth/          AuthController, AuthService, CurrentAccountResponse            (GET /auth/me)
├── user/          User entity, UserRepository, UserService, UserController, AdminBootstrap
├── student/       Student entity, Specifications, StudentService, StudentController, MapStruct mapper
├── card/          Card, CardOperation entity + enums, repositories, CardQueryService, CardController (read-only)
├── cardgateway/
│   ├── apdu/      CommandApdu, ResponseApdu, StatusWords, StatusWordMapper, CardCommandException
│   ├── codec/     LibraryApdus, ProfileCodec, BinaryFields, ChipStatus/ChipState, CardSecret, IssuePolicy
│   ├── transport/ ApduTransport, ApduSession, PcscApduTransport, DisabledApduTransport, CardTransportException
│   ├── session/   CardSessionManager ("VirtualCardManager"), CardSession, properties
│   ├── service/   CardGateway, CardSessionService, CardErrors
│   └── controller/dto  CardSessionController, DTOs
├── security/      SecurityConfig, AppUserDetailsService, entry point / access denied (JSON)
├── common/        ApiResponse/ApiError/PageMeta, RequestIdFilter, SortWhitelist, LikePatterns, BaseEntity
├── exception/     ErrorCode (34 mã), BusinessException, GlobalExceptionHandler
└── config/        ClockConfig
```
Tổng: **95 file main**, **27 file test**.

### 3.2 Entity / Repository / Service / Controller

| Module | Entity | Repository | Service | Controller |
|---|---|---|---|---|
| auth | — (dùng User) | — | `AuthService` | `AuthController` |
| user | `User` (+`UserRole`, `UserStatus`) | `UserRepository` | `UserService` | `UserController` |
| student | `Student` | `StudentRepository` + `StudentSpecifications` | `StudentService` | `StudentController` |
| card | `Card`, `CardOperation` (+4 enum) | `CardRepository`, `CardOperationRepository`, `CardSpecifications` | `CardQueryService` (chỉ đọc) | `CardController` |
| cardgateway | — | — | `CardGateway`, `CardSessionService`, `CardSessionManager` | `CardSessionController` |

### 3.3 Security architecture

- Spring Security **HTTP Basic**, `SessionCreationPolicy.STATELESS`, BCrypt, CSRF tắt (không cookie/session). Khớp Spec §4.1 [CHỐT].
- `AppUserDetailsService` đọc MySQL mỗi request → LOCK/DISABLE có hiệu lực ngay request kế tiếp (có test).
- Lỗi xác thực trả JSON qua `RestAuthenticationEntryPoint` (401 `AUTHENTICATION_REQUIRED` / `INVALID_CREDENTIALS` / `ACCOUNT_LOCKED` / `ACCOUNT_DISABLED`, header `WWW-Authenticate: Basic`), 403 `ACCESS_DENIED`.
- Phân quyền theo URL trong `SecurityConfig`, `anyRequest().denyAll()` (có test "endpoint không có rule bị chặn").
- Admin đầu tiên: `AdminBootstrap` chạy một lần qua env `SMARTLIB_BOOTSTRAP_ADMIN/USERNAME/PASSWORD` (không hardcode).
- `RequestIdFilter`: `X-Request-Id` → MDC → `error.requestId`.

### 3.4 CardGateway & PC/SC

```
CardSessionController ──► CardSessionService (không @Transactional; dịch lỗi thẻ → ErrorCode; tra MySQL sau I/O)
                            └► CardSessionManager (sessionId UUID, khoá mỗi phiên, idle sweep, huỷ khi lỗi transport)
                                 └► CardGateway (selectApplet, readStatus: encode → yêu cầu 9000 → decode)
                                      └► ApduTransport/ApduSession
                                           ├ PcscApduTransport  (javax.smartcardio, 1 thread I/O mỗi phiên, Semaphore reader)
                                           ├ DisabledApduTransport (mặc định khi SMARTLIB_PCSC_ENABLED=false)
                                           └ FakeApduTransport (chỉ test)
```
Không có endpoint gửi raw APDU. `CommandApdu.toString()` chỉ in header + độ dài, đánh dấu `sensitive`; log chỉ ở mức đó.

---

## 4. API Inventory

Chú thích: **Unit** = có unit test của service tương ứng · **Integration** = MockMvc + Spring context + MySQL `smart_library_test` · **Real External** = chạy với hệ thống ngoài thật (PC/SC/JCIDE/Applet). Android chưa gọi được Backend thật (theo `ANDROID_PHASE1_IMPLEMENTATION_REPORT.md` §8).

| Method | Endpoint | Role | Controller | Service | Implemented | Unit Tested | Integration Tested | Real External Integration |
|---|---|---|---|---|---|---|---|---|
| GET | `/api/v1/auth/me` | ADMIN, STUDENT | AuthController | AuthService | ✅ | ❌ (AppUserDetailsServiceTest cho lớp dưới) | ✅ AuthSecurityIntegrationTest (16) | — (Android chưa chạy thật) |
| POST | `/api/v1/users` | ADMIN | UserController | UserService | ✅ | ✅ UserServiceTest | ✅ UserManagement, UserCreationTransaction | — |
| PATCH | `/api/v1/users/{id}/status` | ADMIN | UserController | UserService | ✅ | ✅ | ✅ UserManagementIntegrationTest | — |
| POST | `/api/v1/students` | ADMIN | StudentController | StudentService | ✅ | ✅ StudentServiceTest | ✅ StudentIntegrationTest | — |
| GET | `/api/v1/students` | ADMIN | StudentController | StudentService | ✅ | ✅ | ✅ (keyword, hasAccount, sort, `%` escape) | — |
| GET | `/api/v1/students/{id}` | ADMIN | StudentController | StudentService | ✅ | ✅ | ⚠️ Partial: 404, id sai kiểu, STUDENT 403. Ca ADMIN 200 không có test riêng | — |
| PATCH | `/api/v1/students/{id}` | ADMIN | StudentController | StudentService | ✅ | ✅ | ✅ | — |
| GET | `/api/v1/students/me` | STUDENT | StudentController | StudentService | ✅ | ✅ | ✅ | — |
| GET | `/api/v1/cards` | ADMIN | CardController | CardQueryService | ✅ | ✅ CardQueryServiceTest | ✅ CardIntegrationTest | — |
| GET | `/api/v1/cards/{id}` | ADMIN, STUDENT chủ thẻ | CardController | CardQueryService | ✅ | ✅ | ✅ | — |
| GET | `/api/v1/students/{studentId}/cards` | ADMIN, STUDENT chính mình | CardController | CardQueryService | ✅ | ✅ | ✅ | — |
| GET | `/api/v1/cards/{id}/operations` | ADMIN, STUDENT chủ thẻ | CardController | CardQueryService | ✅ | ✅ | ✅ | — |
| GET | `/api/v1/virtual-readers` | ADMIN | CardSessionController | CardSessionService | ✅ | — | ✅ Fake + ✅ **REST thật** | ✅ **PC/SC thật** (liệt kê 2 reader JAVACOS) |
| POST | `/api/v1/card-sessions` | ADMIN | CardSessionController | CardSessionService → Manager → Gateway | ✅ | ✅ Manager/Gateway (lớp dưới) | ✅ Fake (10 ca) + ✅ **REST thật** | ✅ **JCIDE Applet**: SELECT + GET_STATUS |
| GET | `/api/v1/card-sessions/{id}/status` | ADMIN | CardSessionController | như trên | ✅ | ✅ (lớp dưới) | ✅ Fake + ✅ **REST thật** | ✅ **JCIDE Applet**: GET_STATUS |
| DELETE | `/api/v1/card-sessions/{id}` | ADMIN | CardSessionController | như trên | ✅ | ✅ (lớp dưới) | ✅ Fake + ✅ **REST thật** | ✅ PC/SC thật (reset + giải phóng reader) |
| POST | `/api/v1/card-sessions/{id}/verify-pin` | ADMIN | — | — | ❌ | codec ✅ | — | — |
| GET | `/api/v1/card-sessions/{id}/profile` | ADMIN | — | — | ❌ | codec ✅ | — | — |
| POST | `/api/v1/cards/issue` | ADMIN | — | — | ❌ (đề xuất plan §4) | codec ✅ | — | — |
| — | Các API còn lại của Spec §5 (photo, change-pin, unblock, set-info, renew, revoke, books, copies, loans, wallet, transactions, reconciliation, user list/reset password…) | — | — | — | ❌ | — | — | — |

**Số lượng:**

| Chỉ số | Số | Ghi chú |
|---|---|---|
| API đã code | **16** | |
| API có integration test | **16** | 1 endpoint (`GET /students/{id}`) thiếu ca ADMIN 200 riêng |
| API đã chạy với MySQL thật | **16** trên `smart_library_test` (MySQL 8.0.44) | DB app `smart_library`: **UNVERIFIED** trong lượt này |
| API đã chạy với PC/SC thật | **4** (virtual-readers, POST/GET status/DELETE card-sessions) | |
| API dùng fake transport | **4** (cùng 4 endpoint trên, thêm `CardSessionIntegrationTest`) | Fake **không** tính là tích hợp Applet |
| API chưa triển khai | verify-pin, profile, cards/issue + toàn bộ catalog còn lại của Spec §5 | |

---

## 5. Database Implementation Matrix

| Table | Entity | Repository | Service | API | Tested | Missing |
|---|---|---|---|---|---|---|
| `users` | ✅ `User` | ✅ | ✅ UserService (create, status) | POST /users, PATCH status, /auth/me | ✅ unit + integration + `SchemaConstraintsTest` | list/get user, đổi/reset mật khẩu |
| `students` | ✅ `Student` | ✅ + Specifications | ✅ StudentService | 5 endpoint | ✅ | xoá/archive; **PATCH không xoá được giá trị** (null/"" = giữ nguyên) |
| `cards` | ✅ `Card` | ✅ + Specifications, `findByCardUid` | ⚠️ chỉ đọc (CardQueryService) | 3 endpoint đọc | ✅ (dữ liệu chèn bằng SQL trong test) | **ghi**: issue, revoke, replace, cập nhật snapshot |
| `card_operations` | ✅ `CardOperation` | ✅ | ⚠️ chỉ đọc | GET /cards/{id}/operations | ✅ | journal ghi PREPARED→IN_FLIGHT→SUCCEEDED/FAILED/UNKNOWN→RECONCILED |
| `books` | ❌ | ❌ | ❌ | ❌ | ❌ (`SchemaConstraintsTest` chỉ phủ users/students/cards) | toàn bộ |
| `book_copies` | ❌ | ❌ | ❌ | ❌ | — | toàn bộ |
| `loans` | ❌ | ❌ | ❌ | ❌ | — | toàn bộ; phụ thuộc Applet BORROW/RETURN |
| `card_transactions` | ❌ | ❌ | ❌ | ❌ | — | toàn bộ; phụ thuộc receipt 37B + counter |
| `card_revocations` | ❌ | ❌ | ❌ | ❌ | — | toàn bộ |
| `reconciliation_issues` | ❌ | ❌ | ❌ | ❌ | — | toàn bộ; cần cho UNKNOWN của ISSUE_CARD |

**Khả năng Borrow/Return/Wallet:** Applet INS 40/42/44/46/50/52/54 đều **Planned** (chưa có handler). Backend có thể làm **trước**: Books/BookCopies CRUD (thuần MySQL, không phụ thuộc thẻ). Borrow/Return/Wallet **không nên** code trước khi Applet chốt layout receipt/counter và SW thực tế, vì sẽ phải đoán contract.

---

## 6. CardGateway Implementation Matrix

| Thành phần | Implemented | Codec unit test | Fake integration | Raw PC/SC PoC | Real REST → PC/SC → Applet |
|---|---|---|---|---|---|
| SELECT `00A4040006F04C49420001` | ✅ | ✅ | ✅ | ✅ PASS | ✅ **PASS** |
| GET_STATUS `800400000B` (11B) | ✅ | ✅ (+4 vector Oracle thật) | ✅ | ✅ PASS | ✅ **PASS** (BLANK) |
| VERIFY_PIN (INS 20) encoder | ✅ codec | ✅ | ❌ | ❌ | ❌ |
| GET_INFO (INS 30) + ProfileCodec 100B | ✅ codec | ✅ | ❌ | ❌ | ❌ |
| ISSUE_CARD (INS 01) 131B encoder | ✅ codec | ✅ layout | ❌ | ❌ | ❌ |
| StatusWordMapper (9000, 63Cx, 6700, 6982, 6983, 6985, 6A80, 6A82…) | ✅ | ✅ 22 test | ✅ một phần | — | Chỉ 9000 quan sát thật |
| `PcscApduTransport` | ✅ | — | — | ✅ | ✅ |
| `CardSessionManager` | ✅ | ✅ 5 test | ✅ | — | ✅ (busy, idle sweep, close) |
| Journal ghi `card_operations` + UNKNOWN + đối soát | ❌ (thiết kế plan §3–4) | — | — | — | — |
| `CardGateway.verifyPin/getInfo/issue` | ❌ | — | — | — | — |

---

## 7. Real Simulator Integration

### 7.1 Bốn mức kiểm chứng (phân biệt rõ)

| Mức | Test | Phạm vi | Kết quả |
|---|---|---|---|
| Codec unit test | `LibraryApdusTest` (13), `StatusWordMapperTest` (22), `CardGatewayTest` (3) | byte layout, SW, decode | PASS (không có thẻ) |
| Fake transport integration | `CardSessionIntegrationTest` (10), `CardSessionManagerTest` (5) | REST + security + DB + quản lý phiên, thẻ giả | PASS, **không phải tích hợp Applet** |
| Raw PC/SC PoC | `PcscSimulatorPocTest` (1) | `PcscApduTransport` + `CardGateway` trực tiếp, chéo thread | **PASS** với JCIDE thật |
| **Real Spring Boot REST → PC/SC → Applet** | `CardSessionSimulatorRestTest` (6), `CardSessionNoCardSimulatorRestTest` (1) | server HTTP thật, Basic thật, MySQL test, PC/SC thật | **7/7 PASS** |

### 7.2 Trả lời 10 câu hỏi

1. **Đã chạy qua Controller với JCIDE thật chưa?** **Rồi, PASS** ngày 03/12 lúc 10:10 (log: 8 test, 0 fail, 0 skip khi `SMARTLIB_PCSC_IT=true`).
2. **Thiếu điều kiện gì?** Không thiếu cho SELECT/GET_STATUS. Để chạy lại cần JCIDE đang Run với *Enable PCSC Interface*, MySQL chạy, `DB_PASSWORD` trong env, `SMARTLIB_PCSC_IT=true`.
3. **CardSessionManager hoạt động ra sao?** `open()` gọi `transport.openSession()` (connect + exclusive) và lưu `CardSession{id UUID, apdu, openedBy, ReentrantLock, cardUid, lastUsedAt}` trong `ConcurrentHashMap`. `use(id, work)` lấy khoá phiên (`tryLock(reader-lock-timeout)`, quá hạn → `CARD_READER_BUSY`), chạy work, cập nhật `lastUsedAt`. `CardTransportException` → huỷ phiên và ném lại. `close`/`closeAll` (`@PreDestroy`).
4. **Session timeout?** Idle 2 phút (`app.card.session.idle-timeout`), quét mỗi 30s (`@Scheduled`); phiên đang bận không bị quét (`tryLock`). Kiểm thật với idle 4s: phiên mất (404) và reader được giải phóng. **Command timeout 10s chưa kiểm được với thẻ thật** (Simulator luôn trả lời ngay); chỉ test bằng Fake.
5. **Exclusive reader?** `Semaphore(1)` trên reader + `Card.beginExclusive()`. Mọi lời gọi PC/SC của một phiên chạy trên **một thread `pcsc-io` riêng** vì SunPCSC gắn exclusive với thread gọi `beginExclusive` (xác minh bằng `javap`: `CardImpl.exclusiveThread`). Thật: POST thứ hai khi phiên đầu mở → 409 `CARD_READER_BUSY`; sau DELETE mở lại được.
6. **RESET/deselect?** Đóng phiên = `endExclusive()` + `disconnect(true)` (**reset thẻ**) trên thread I/O, chờ có giới hạn, rồi `shutdownNow` và trả Semaphore. Reset xoá phiên PIN của Applet (Oracle #73, #81). Backend **không** tự gửi SELECT lại giữa các request của cùng phiên (thật: GET status chỉ gửi GET_STATUS). Lỗi transport → phiên bị huỷ (= reset).
7. **PIN session qua nhiều HTTP request?** Không lưu PIN/token ở Backend. Kết nối PC/SC (và do đó trạng thái PIN đã xác thực trên Applet) được **giữ mở** giữa các request bằng `sessionId`; request sau dùng lại cùng card handle. Hết hạn/đóng/lỗi → reset → phải VERIFY lại. *VERIFY_PIN chưa triển khai, nên cơ chế này mới được chứng minh cho GET_STATUS.*
8. **Nhiều Admin cùng lúc?** Một reader = một phiên. Admin thứ hai mở phiên → chờ tối đa 5s → 409 `CARD_READER_BUSY`. **Lỗ hổng:** phiên **không gắn chủ sở hữu** — `openedBy` chỉ được log; ADMIN khác biết `sessionId` có thể đọc/đóng phiên đó (mục 12, BUG-02).
9. **Nhiều thẻ ảo độc lập?** **Không.** Backend cấu hình một reader (`app.card.pcsc.reader-name`); JCIDE xuất một thẻ trên Contact Reader 0, Contactless Reader 1 trống. OD-01/§10 chưa có PoC.
10. **Lỗi thực tế đã quan sát:**
    - `SCARD_W_REMOVED_CARD` / `isCardPresent=false` khi JCIDE chưa bật PC/SC (02/12) → Backend trả 409 `CARD_NOT_PRESENT` đúng.
    - Applet Agent: sau khi bật PC/SC, thẻ xuất hiện có độ trễ, nguyên nhân chưa rõ.
    - Bug thread-exclusive của bản đầu (phát hiện bằng phân tích, sửa trước khi chạy thật; PoC chéo thread chứng minh bản sửa).
    - Thật 03/12: chưa quan sát lỗi nào ngoài các ca chủ động (BUSY, NOT_PRESENT, 404, 401/403).

### 7.3 APDU thật (không có PIN/PUK)

| Lệnh | C-APDU | R-APDU data | SW |
|---|---|---|---|
| SELECT | `00A4040006F04C49420001` | — | `9000` |
| GET_STATUS | `800400000B` | `00 03 05 0000000000000000` (BLANK, PIN 3, PUK 5, CardID 0) | `9000` |

HTTP mẫu (log thật 03/12, header Authorization không ghi):
```
POST /api/v1/card-sessions                       → 201
{"data":{"sessionId":"5b9acce8-4fe7-4f34-b45a-141605d6404e","readerName":"JAVACOS Virtual Contact Reader 0",
 "connectionStatus":"CONNECTED","idleExpiresAt":"2026-12-03T03:10:23.149655500Z",
 "status":{"cardUid":"0000000000000000","appletState":"BLANK","pinTriesLeft":3,"pukTriesLeft":5,
           "readAt":"2026-12-03T03:10:19.149655500Z","cardId":null,"studentId":null}}}
GET /api/v1/card-sessions/{id}/status            → 200 {"data":{...BLANK...}}
DELETE /api/v1/card-sessions/{id}                → 204
GET (sau DELETE / sau idle)                      → 404 {"error":{"code":"CARD_SESSION_NOT_FOUND",...}}
POST khi phiên khác mở                           → 409 {"error":{"code":"CARD_READER_BUSY",...}}
POST trên reader trống                           → 409 {"error":{"code":"CARD_NOT_PRESENT",...}}
Không credentials / sai mật khẩu / STUDENT       → 401 AUTHENTICATION_REQUIRED / 401 INVALID_CREDENTIALS / 403 ACCESS_DENIED
```

---

## 8. Security

| Hạng mục | Trạng thái |
|---|---|
| Xác thực | HTTP Basic stateless + BCrypt; mật khẩu > 72 byte UTF-8 bị từ chối (`PASSWORD_TOO_LONG`) |
| Không lộ trạng thái tài khoản khi sai mật khẩu | ✅ có test (locked + sai mật khẩu → `INVALID_CREDENTIALS`) |
| Phân quyền | Theo URL, deny-by-default; STUDENT chỉ xem dữ liệu của mình (có test) |
| Secret | `DB_PASSWORD` qua env; không literal trong source (đã kiểm tra lại 03/12) |
| PIN/PUK/APDU | `CardSecret` là `byte[]` có `wipe()`; `CommandApdu` đánh dấu `sensitive`, `toString` không in data; `CardProfile.toString` che dữ liệu cá nhân |
| Raw APDU endpoint | Không có |
| Test account | Test Simulator dùng username/mật khẩu `SecureRandom`, xoá sau mỗi test (đếm lại: 0 còn sót). Test MockMvc dùng `TestData.PASSWORD` cố định nhưng trong transaction **rollback** (không tồn tại sau test) |
| **Rủi ro** | (S-1) Không có rate limiting/lockout cho Basic Auth → brute-force; (S-2) chưa TLS — Basic gửi mật khẩu mỗi request, bắt buộc HTTPS trước khi ra mạng; (S-3) card-session không gắn chủ sở hữu (BUG-02); (S-4) CSRF tắt là hợp lý vì stateless + Android client, nhưng nếu có client trình duyệt dùng Basic thì cần xem lại; (S-5) không có audit log cho thao tác ADMIN ngoài log ứng dụng |

**Đánh giá giữ exclusive trên một I/O thread riêng:** đúng và bắt buộc với SunPCSC (exclusive gắn thread). Ưu điểm: HTTP thread không bao giờ chạm handle; timeout được áp bằng `Future.get`. Rủi ro còn lại: nếu lời gọi native bị treo, `shutdownNow` không ngắt được native call; Semaphore vẫn được trả nhưng thread daemon có thể treo. Chưa quan sát thực tế (UNVERIFIED với thẻ treo thật). Mỗi phiên tạo 1 thread → chấp nhận được vì tối đa 1 phiên/reader.

---

## 9. Tests & Evidence

| Lệnh | Thời điểm | Kết quả |
|---|---|---|
| `./mvnw test` (env `DB_PASSWORD`) | 03/12 10:11 | **155 chạy, 147 pass, 0 fail, 8 skip** |
| `SMARTLIB_PCSC_IT=true ./mvnw test -Dtest='CardSession*SimulatorRestTest,PcscSimulatorPocTest'` | 03/12 10:10 | **8 chạy, 8 pass**, BUILD SUCCESS |
| `SMARTLIB_PCSC_IT=true ./mvnw test -Dtest=PcscSimulatorPocTest` | 03/12 (2 lần) | PASS |

> Lượt audit này **không chạy lại test**: nhiệm vụ cấm đọc `DB_PASSWORD`, và không có biến này trong môi trường. Số liệu trên lấy từ `target/surefire-reports/*.xml` và log của lần chạy 03/12. `TEST-...CardReaderIntegrationTest.xml` trong `target` là **báo cáo cũ** của class đã xoá ngày 02/12, không tính.

| Nhóm | Test class (số test) | Tổng |
|---|---|---|
| Unit service/security | UserServiceTest 11, StudentServiceTest 10, CardQueryServiceTest 8, AppUserDetailsServiceTest 6, PagingAndLikeTest 2 | 37 |
| Codec / CardGateway / Session (không thẻ) | StatusWordMapperTest 22, LibraryApdusTest 13, CardGatewayTest 3, CardSessionManagerTest 5 | 43 |
| MySQL integration (MockMvc) | AuthSecurity 16, UserManagement 11, UserCreationTransaction 4, Student 10, Card 7, SchemaConstraints 8, SmartLibraryApplicationTests 1 | 57 |
| Security (trong số trên) | AuthSecurityIntegrationTest 16 + các ca 401/403 trong Student/Card/CardSession | — |
| Fake transport REST | CardSessionIntegrationTest 10 | 10 |
| Real PC/SC (opt-in) | PcscSimulatorPocTest 1, CardSessionSimulatorRestTest 6, CardSessionNoCardSimulatorRestTest 1 | 8 |
| **Tổng** | | **155** |

**Test chưa thể chạy / chưa có:** command timeout với thẻ thật; nhiều thẻ ảo; VERIFY_PIN/GET_INFO/ISSUE thật; Testcontainers (Docker tắt, dùng MySQL local); test với DB `smart_library` thật; Android → Backend thật (Android báo Backend không chạy khi họ kiểm).

---

## 10. Contract Conflicts (Backend ↔ Android ↔ Spec)

Nguồn Android: `ANDROID_API_INVENTORY.md` §CC (03/12 09:53), `ANDROID_PHASE1_IMPLEMENTATION_REPORT.md`. Backend **không** tự sửa để chiều mock Android.

| Conflict | Backend Actual | Android Expected | Proposed Resolution | Owner | Decision Needed |
|---|---|---|---|---|---|
| CC-01 Base path | `/api/v1` | Auth/Student đã chuyển `/api/v1`; Book/Card/Loan/Wallet còn `api/...` | Android chuyển dần khi Backend có endpoint | Android | Không |
| CC-02 Login | `GET /auth/me` + Basic | **Đã theo Backend** (Phase 1) | Đóng | — | Không |
| CC-03 Role | server trả `ADMIN`/`STUDENT` | **Đã theo** (`Role.fromBackend`) | Đóng | — | Không |
| CC-04 Envelope | `{data,page}` / `{error:{code,message,requestId,fieldErrors[{field,message}]}}` | **Đã theo** (`ApiEnvelope`) | Đóng. *Ghi chú: tài liệu Backend cũ ghi `fields?` là sai; source dùng `fieldErrors`* | — | Không |
| OD-04 ErrorCode | 34 mã (`INVALID_CREDENTIALS`, `CARD_NOT_PRESENT`…) | Android đọc code Backend thật | Giữ tên Backend hiện tại làm chuẩn v1 (Android đã dùng), cập nhật Spec §4.3 | Project Lead | **Có** |
| CC-05 PIN | (chưa có endpoint) mô hình card-session | `cards/{id}/verify-pin` → pinToken | Theo Spec: `card-sessions/{id}/verify-pin` → `{verified}`; không pinToken | Android | Không (Spec đã chọn) |
| CC-06 Card session | `POST/GET status/DELETE /card-sessions` **đã chạy thật** | state reader ở client | Android thêm `sessionId` vào state | Android | Không |
| — Body `POST /card-sessions` | `{readerName?, cardId?}` | — | Spec ghi `{cardId, readerKey}` → đề nghị Spec theo Backend (`readerName` = tên reader PC/SC trả từ `/virtual-readers`) | Project Lead | **Có** |
| CC-07 GET_STATUS DTO | `{cardUid, appletState, pinTriesLeft, pukTriesLeft, readAt, cardId, studentId}` | nhận `SmartCard` đầy đủ | Android tạo DTO riêng; tên/MSSV lấy qua `studentId` → `/students/{id}` | Android | Không |
| CC-08 Dữ liệu bảo vệ | chưa có | 1 call `readProtected` | Endpoint riêng (profile/photo/…); endpoint gộp để sau | Android + Backend | Nhẹ |
| CC-09 Borrow | chưa có | `circulation/borrow {cardId,copyId,pinToken}` | Theo Spec `/loans/borrow` | — | Chờ Applet |
| CC-10 Wallet | chưa có | `wallet/top-up`… | Theo Spec | — | Chờ Applet |
| CC-11 Renew | chưa có | `renew(cardId,puk,expiry)` | `POST /card-sessions/{id}/renew` (APDU cần phiên) | Project Lead | **Có** (Spec tự mâu thuẫn) |
| CC-12 Unblock | chưa có | 2 bước | 1 lệnh UNBLOCK(PUK + PIN mới) | Android | Không |
| CC-13 Photo | chưa có | URI + size | `PUT .../photo` bytes ≤ 3072B; multipart hay base64 | Project Lead | **Có** |
| CC-14 ID | PK số; `cardUid` 16 hex | String | Android đổi model | Android | Không |
| CC-15 Trạng thái thẻ | 3 trường `issuanceStatus`, `managementStatus`, `appletState` (+`expiresOn`) | 1 enum `CardStatus` | Tách model | Android | Không |
| CC-16 Loại giao dịch | `operation_type` ≠ `transaction_type` (schema) | `TxType` gộp | Tách operation/transaction | Android | Không |
| CC-17 ISSUE_CARD | chưa có; đề xuất `{studentId, sessionId, initialPin, expiresOn, idempotencyKey}` → trả `puk` một lần | `issue(cardId, readerId, pin, puk, years, photoUri)`; PUK sinh trên Android | Backend sinh CardID + PUK (định hướng của người dùng 03/12); ảnh tách sang SET_PHOTO | Project Lead | **Có** (OD-07, PUK) |
| CC-18 Đối soát | chưa có | theo issueId | check theo cardId, resolve theo issueId | Project Lead | Nhẹ |
| CC-19 Idempotency | chưa có lệnh ghi thẻ; schema có `uq_operations_idempotency` | không có | Body `idempotencyKey` (hoặc header `X-Idempotency-Key`): chọn **một** | Project Lead | **Có** |
| CC-20 Hồ sơ thẻ | ProfileCodec: name 48B, dob, class 32B | name, faculty, cohort | Theo Spec/Contract | Android | Không |
| PATCH vs POST | PATCH cho students/users status; null = giữ nguyên, `""` → null → **giữ nguyên** | Hỏi cách xoá giá trị | Cần quy ước (ví dụ JSON Merge Patch với `null` = xoá) — thay đổi API, chưa làm | Project Lead | **Có** |
| CardReader API | `/virtual-readers` + `/card-sessions` (bỏ `/card-reader/status`) | `ReaderDeviceViewModel` cục bộ | Theo Backend | Android | Không |
| Card status/ownership | STUDENT xem `/students/{id}/cards`, `/cards/{id}`, `/operations` của chính mình | Cần cho MyCard | Spec ghi ADMIN-only → đề nghị Spec cho STUDENT chủ sở hữu | Project Lead | **Có** |

**Trả lời câu hỏi Android (Phase 1 §10), theo source:**
1. 16 mapping là danh sách chính thức hiện tại.
2. PATCH: `""` bị trim thành null nên được **giữ nguyên**, không xoá được (xem conflict PATCH).
4. `keyword`: tiền tố MSSV (so với chuỗi viết hoa) **hoặc** chứa trong họ tên. Đây là hành vi hiện tại.
5. Backend tự `trim().toUpperCase()` MSSV.
6. `max-page-size` = 100.
9. 401 giữa phiên: `INVALID_CREDENTIALS`/`ACCOUNT_LOCKED`/`ACCOUNT_DISABLED` đều nghĩa là credentials không còn dùng được, nên Android coi là hết phiên là đúng.

Câu 3, 7, 8 cần Project Lead.

---

## 11. Unimplemented Features

- Card: `verify-pin`, `profile`, `photo` (GET/PUT), `change-pin`, `unblock`, `set-info`, `cards/issue`, `renew`, `revoke/replace`, đối soát UNKNOWN.
- Journal ghi `card_operations` (PREPARED → … → RECONCILED), ghi `reconciliation_issues`.
- Books, BookCopies, Loans, Wallet/Transactions, Revocations, Reconciliation API.
- User: list/get, đổi/reset mật khẩu; Student: archive.
- Rate limiting, TLS, audit log.
- Hỗ trợ nhiều reader/thẻ ảo.

---

## 12. Bugs & Technical Debt

| ID | Loại | Mô tả | Mức |
|---|---|---|---|
| BUG-01 | API | PATCH student không xoá được `dateOfBirth`/`classDepartment`/`avatarUrl` (null/"" = giữ nguyên) | Trung bình |
| BUG-02 | Bảo mật | Card-session không gắn chủ sở hữu: ADMIN B dùng/đóng được phiên của ADMIN A nếu biết `sessionId` (UUID khó đoán; cả hai đều là ADMIN) | Thấp–Trung bình |
| BUG-03 | Test | `GET /students/{id}` thiếu ca ADMIN 200 riêng | Thấp |
| DEBT-01 | Quy trình | **Không có git**: không truy vết thay đổi, không review | Cao |
| DEBT-02 | Test | Testcontainers tắt (Docker off) → phụ thuộc MySQL local | Trung bình |
| DEBT-03 | Test | Command timeout PC/SC chỉ test bằng Fake | Trung bình |
| DEBT-04 | Bảo mật | Không rate limit Basic Auth, chưa TLS | Cao trước khi ra mạng |
| DEBT-05 | Docs | `target/` còn báo cáo surefire của class đã xoá; tài liệu cũ ghi sai `fields?` (đã sửa ở `BACKEND_IMPLEMENTATION_STATUS.md` cùng lượt này) | Thấp |
| DEBT-06 | Transport | Thread I/O có thể treo nếu native PC/SC treo (chưa quan sát) | Thấp |
| DEBT-07 | Vận hành | PC/SC mặc định **tắt** (`SMARTLIB_PCSC_ENABLED=false`) → card API trả 503 nếu quên bật | Thấp (cố ý) |

---

## 13. Dependencies on Android

1. Chạy Android với Backend thật (P0 của Android Phase 2): cần tài khoản test do Project Lead/ADMIN tạo qua `AdminBootstrap` + `POST /users`. Backend không đưa mật khẩu vào repo.
2. Chuyển Reader sang `/virtual-readers` + `/card-sessions` (CC-06), dùng `sessionId` cho mọi lệnh thẻ; DTO GET_STATUS riêng (CC-07).
3. Bỏ pinToken (CC-05); UNBLOCK 1 bước (CC-12); tách 3 trường trạng thái thẻ (CC-15); tách operation/transaction (CC-16).
4. Luồng phát hành mới (CC-17): Android **không** sinh PUK; màn hình hiển thị PUK một lần, cảnh báo; xử lý 202 UNKNOWN.
5. Sinh `idempotencyKey` UUID cho mỗi thao tác ghi, giữ khi retry thủ công (CC-19).
6. Hồ sơ thẻ name/dob/class (CC-20), validate theo byte UTF-8.

## 14. Dependencies on Applet

| Cần | Hiện trạng | Yêu cầu |
|---|---|---|
| Handler đã test trên JCIDE | Chỉ **GET_STATUS** (BLANK) qua PC/SC; 8 handler còn lại chỉ PASS trên Oracle T=1 | Chạy lại vector trên JCIDE: VERIFY_PIN, GET_INFO, ISSUE (khi được phép) |
| ISSUE_CARD 131B (C-03 / O-2) | Source có vòng `receiveBytes`; chưa chạy JCIDE | Xác nhận, hoặc cho phép Backend gửi `ISSUE-BAD-PAD` (kỳ vọng `6A80`, thẻ vẫn BLANK) |
| Ngày sinh rỗng (O-1) | Applet không validate profile | Xác nhận chấp nhận `00000000` và quy ước nghĩa "không có" |
| PIN lifecycle | Oracle: reset/deselect xoá phiên (#73, #81); ISSUE gọi `endSession` | Xác nhận trên JCIDE: reset (`disconnect(true)`) xoá phiên PIN |
| Status Word | Contract §4 + Oracle | Bảng SW thực tế trên JCIDE cho 63Cx, 6982, 6983, 6985, 6A80, 6700 |
| Vòng đời instance | ISSUE không đảo ngược; muốn về BLANK phải Terminate → Run | Quy trình reset thẻ test + ai được phép |
| Contract §3.1 | Ghi "chưa kiểm padding" đã cũ (source đã kiểm) | Applet Agent cập nhật Contract (Backend không sửa) |
| RENEW/BORROW/RETURN/… | Planned | Layout receipt/counter, SW thật trước khi Backend code |

## 15. Decisions Required (Project Lead)

| # | Quyết định | Đề xuất Backend |
|---|---|---|
| D-1 | OD-07 nguồn CardID | Backend sinh 8 byte `SecureRandom`, loại `00×8`, kiểm `uq_cards_card_uid` |
| D-2 | PIN/PUK khi phát hành | Sinh viên nhập PIN; Backend sinh PUK 8 số, trả **một lần**, không lưu MySQL; chấp nhận rủi ro mất PUK nếu mất response (O-4) |
| D-3 | Ngày sinh rỗng | `00000000` = không có, **hoặc** bắt buộc DOB trước khi phát hành |
| D-4 | OD-01 nhiều thẻ ảo | v1: một reader/một thẻ, phát hành tuần tự (Terminate → Run giữa các sinh viên khi demo); PoC đa thẻ riêng |
| D-5 | OD-04 tên ErrorCode | Giữ tên Backend hiện tại (Android đã dùng) |
| D-6 | Idempotency: body hay header | Body `idempotencyKey` (khớp Spec §6.5) |
| D-7 | PATCH xoá giá trị | `null` tường minh = xoá (JSON Merge Patch) — thay đổi API |
| D-8 | STUDENT xem thẻ/operations của mình | Cho phép (Backend đang làm) |
| D-9 | Body `POST /card-sessions` | `{readerName?, cardId?}` |
| D-10 | Endpoint RENEW, ảnh (multipart/base64) | `POST /card-sessions/{id}/renew`; multipart |
| D-11 | Cho phép gửi `ISSUE-BAD-PAD` lên JCIDE để kiểm O-2 | Đồng ý (thẻ vẫn BLANK) |
| D-12 | Khởi tạo git repository | Bắt buộc trước milestone ghi thẻ |

## 16. Prioritized Roadmap

| Priority | Task | Dependencies | Risks | Acceptance Criteria | Can Start Now |
|---|---|---|---|---|---|
| ~~P0~~ | REST Card Session thật | — | — | **Đã PASS 03/12** (mục 7) | Đã xong |
| P0 | Git init + baseline | Người dùng | Thấp | Repo có commit baseline, `.gitignore` không chứa secret | ✅ (cần người dùng cho phép) |
| P1 | **VERIFY_PIN + GET_INFO** (`/card-sessions/{id}/verify-pin`, `/profile`) | Thẻ đã ACTIVE trên JCIDE (cần ISSUE thật, hoặc Applet Agent phát hành thẻ test) | Không có thẻ ACTIVE để kiểm thật; PIN sai làm giảm lượt | Fake test SW 9000/63Cx/6983/6982/6700; thật: PIN đúng → profile 100B khớp; reset → 6982 | ✅ code + Fake test; ⛔ test thật cần thẻ ACTIVE |
| P1 | **ISSUE_CARD** (`POST /cards/issue`) + journal `card_operations` + đối soát GET_STATUS | D-1, D-2, D-3, D-11 (O-2); D-6 | Thao tác không đảo ngược; UNKNOWN; mất PUK | Fake: SUCCEEDED/FAILED(6985,6A80)/UNKNOWN(timeout) + idempotent replay; thật: BLANK → ACTIVE với CardID đúng; DB `ISSUED` | ⚠️ Phần không phụ thuộc quyết định: CardID generator, PUK generator, journal service, state transitions (Fake) |
| P2 | Card-session ownership (BUG-02) + PATCH clear (BUG-01, sau D-7) | D-7 | Thay đổi hành vi API | Test ADMIN B → 403/404 trên phiên của A | ✅ (BUG-02) |
| P2 | Book / BookCopy management | Không phụ thuộc thẻ | Thấp | CRUD + search + test MySQL | ✅ |
| P2 | Card Profile/Photo (SET_INFO, GET/SET_PHOTO), CHANGE_PIN, UNBLOCK | VERIFY_PIN; quyết định CC-13 | Ảnh chunking 240B | Vector Oracle + thật trên JCIDE | Sau P1 |
| P3 | Borrow / Return | Applet INS 40/42/44 | Contract chưa chốt receipt/counter | Theo Spec §9.4 | ⛔ |
| P3 | Wallet (TOPUP/PAY_FINE/GET_BALANCE) | Applet INS 50/52/54 | như trên | Spec §9.5 | ⛔ |
| P3 | Reconciliation đầy đủ | Journal của ISSUE + giao dịch | | Spec §9.6 | Sau P1 ISSUE |
| P2 | Rate limit + TLS | — | | Brute-force bị chặn; HTTPS | ✅ |

Ghi chú thứ tự: VERIFY_PIN/GET_INFO cần một thẻ **ACTIVE** để kiểm thật, mà thẻ ACTIVE chỉ có sau ISSUE_CARD. Vì vậy hai milestone P1 nên làm song song: code + Fake test VERIFY/GET_INFO ngay, rồi kiểm thật ngay sau khi ISSUE_CARD được phép chạy trên JCIDE.

## 17. Handoff Instructions

1. **Chạy test thường:** đặt `DB_PASSWORD` (env), MySQL `localhost:3306` → `./mvnw test` (kỳ vọng 155 chạy, 8 skip).
2. **Chạy test Simulator thật:** JCIDE mở solution `TheThuVien`, *Tool → IDE Options → Run/Debug → Enable PCSC Interface*, Run (không Terminate) → `SMARTLIB_PCSC_IT=true ./mvnw test -Dtest='CardSession*SimulatorRestTest,PcscSimulatorPocTest'`. Chỉ gửi SELECT/GET_STATUS.
3. **Chạy app với thẻ:** `SMARTLIB_PCSC_ENABLED=true DB_PASSWORD=… java -jar target/SmartLibrary-0.0.1-SNAPSHOT.jar`; admin đầu tiên qua `SMARTLIB_BOOTSTRAP_ADMIN=true` + `SMARTLIB_ADMIN_USERNAME/PASSWORD` (một lần).
4. Tài liệu chi tiết: `BACKEND_IMPLEMENTATION_STATUS.md` (trạng thái), `CARD_GATEWAY_INTEGRATION_PLAN.md` (§4 đề xuất ISSUE_CARD, §5 VERIFY/GET_INFO, §7 điểm mở), `BACKEND_IMPLEMENTATION_REPORT.md` (kiến trúc/bảo mật Phase 1).
5. Không gửi APDU ghi lên JCIDE khi chưa có quyết định D-11/D-1..D-3; không Terminate JCIDE khi đang có phiên dữ liệu.

---

### Phụ lục: ISSUE_CARD / VERIFY_PIN / GET_INFO readiness

**ISSUE_CARD**

| Hạng mục | Trạng thái | Ghi chú |
|---|---|---|
| Request DTO | ❌ | Đề xuất ở plan §4.2 |
| 131-byte codec | ✅ | `LibraryApdus.issueCard` + test layout; đệm PIN `00`; PUK 8 |
| `cards` table/entity | ✅ đọc / ❌ ghi | Generated `current_student_id` chặn 2 thẻ hiện hành |
| `card_operations` journal | ✅ entity / ❌ service ghi | `uq_operations_idempotency`, CHECK type/status có sẵn |
| PENDING/ISSUED/FAILED/UNKNOWN | ✅ enum `CardIssuanceStatus` / ❌ chuyển trạng thái | |
| Idempotency | ❌ | Schema hỗ trợ |
| Transaction boundaries | Thiết kế (3 TX ngắn quanh APDU) | `CardSessionService` hiện không `@Transactional` — đúng hướng |
| CardID generation | ❌ | D-1 |
| PIN/PUK ownership | Thiết kế | D-2; `CardSecret` có |
| Student profile encoding | ✅ `ProfileCodec` (cắt theo byte UTF-8) | `student_code` ≤ 12 ASCII cần validate |
| DOB optional | ✅ codec ghi `00000000` khi null | Ngữ nghĩa: D-3 |
| GET_STATUS reconciliation | ✅ đọc / ❌ luồng | |
| Java Card instance lifecycle | Không đảo ngược; cần Terminate → Run | D-4, D-11 |

**Backend còn thiếu:** `IssueCardRequest/Response`, `CardIssueService` (+ TX helper `REQUIRES_NEW`), `CardIdGenerator`, `PukGenerator`, `CardOperationJournal` (ghi/chuyển trạng thái), `CardGateway.issueCard(...)`, `CardRepository` method ghi, mã lỗi `CARD_NOT_BLANK`, `CARD_ALREADY_EXISTS`, `ISSUE_OUTCOME_UNKNOWN`, endpoint đối soát, `SecurityConfig` rule.
**Có thể code ngay mà không sai Contract:** CardID/PUK generator, journal service + state machine, `CardGateway.issueCard` (dùng codec đã test), test Fake cho mọi nhánh. Phần cần chờ: ngữ nghĩa DOB, xác nhận 131B, PUK policy.

**VERIFY_PIN & GET_INFO**

| Hạng mục | Trạng thái | Lý do |
|---|---|---|
| `POST /card-sessions/{id}/verify-pin` | **PARTIAL** | Encoder + SW mapper có; endpoint/service chưa |
| `GET /card-sessions/{id}/profile` | **PARTIAL** | `ProfileCodec.decode` 100B có test; endpoint chưa |
| Cùng card handle | **READY** | Chứng minh thật: kết nối giữ qua nhiều request, không SELECT lại |
| Error mapping 63Cx / 6982 / 6983 | **PARTIAL** | `StatusWordMapper` có + unit test; chưa map sang ErrorCode REST (`CARD_PIN_INCORRECT`, `CARD_PIN_NOT_VERIFIED`, `CARD_PIN_BLOCKED` chưa có) |
| Không lưu PIN/PUK | **READY** | `CardSecret` byte[] + wipe; `sensitive` APDU |
| Không tự retry PIN | **READY** | Không có retry trong transport/manager; lỗi sau gửi → huỷ phiên |
| Session expiry/reset | **READY** | Idle sweep + reset khi đóng (thật) |
| Đọc đúng hồ sơ 100B trên JCIDE | **BLOCKED** | Cần thẻ ACTIVE trên JCIDE (sau ISSUE) |

---

### HANDOFF FOR SYSTEM ARCHITECT

- **Backend đã hoàn thành:** Auth HTTP Basic (ADMIN/STUDENT), quản lý User/Student, metadata thẻ (đọc), CardGateway (codec 5 lệnh, StatusWordMapper, transport PC/SC thật, card-session theo Spec §5.3).
- **Số API:** **16** đã code; 16 có integration test MySQL; **4** chạy với PC/SC/JCIDE thật.
- **CardGateway tích hợp thật đến đâu:** SELECT + GET_STATUS qua **Spring Boot REST → PC/SC → JCIDE/JAVACOS → Applet** (thẻ BLANK). Chưa có lệnh ghi hay lệnh cần PIN nào chạy thật.
- **REST Card Session đã PASS thật chưa:** **Rồi** (03/12, 7/7 + PoC 1/1): POST/GET status/DELETE, reader độc quyền, idle timeout, CARD_NOT_PRESENT, 401/403. Chưa kiểm: command timeout thật, nhiều thẻ.
- **Chặn ISSUE_CARD:** D-1 CardID, D-2 PUK một lần, D-3 ngày sinh rỗng, xác nhận 131B trên JCIDE (D-11), vòng đời thẻ test (D-4); Backend còn thiếu service/journal/DTO (danh sách ở phụ lục).
- **Applet cần:** chạy vector trên JCIDE (ít nhất VERIFY_PIN, GET_INFO, ISSUE), xác nhận DOB `00000000`, SW thực tế, quy trình reset thẻ test, cập nhật Contract §3.1.
- **Android cần:** chạy với Backend thật (tài khoản test), chuyển Reader sang card-session (CC-05/06/07), luồng phát hành mới không sinh PUK (CC-17), idempotencyKey (CC-19), tách model trạng thái thẻ (CC-15).
- **Project Lead chốt:** D-1 … D-12 (mục 15), nhất là CardID, PIN/PUK, DOB, đa thẻ, ErrorCode, idempotency, PATCH, git.
- **Ba nhiệm vụ ưu tiên tiếp theo:**
  1. **ISSUE_CARD** — phần không phụ thuộc quyết định (generator, journal, state machine, Fake test) ngay; chạy thật sau D-1/D-2/D-3/D-11.
  2. **VERIFY_PIN + GET_INFO** — code + Fake test ngay; kiểm thật khi có thẻ ACTIVE.
  3. **Git baseline + card-session ownership (BUG-02)**, song song Book/BookCopy CRUD (không phụ thuộc thẻ).
