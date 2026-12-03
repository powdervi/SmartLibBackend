# Smart Library — REST API Contract (CURRENT, đã triển khai)

> **Phiên bản:** 2026-12-03, sau commit sửa BUG-02. **Nguồn:** source Spring Boot (controller, DTO record, `SecurityConfig`, `ErrorCode`, `GlobalExceptionHandler`). Mẫu JSON lấy từ lần chạy thật trên máy dev ngày 03/12 (dữ liệu hư cấu).
> Tài liệu này mô tả **đúng code hiện có**, không phải catalog mục tiêu của Master Spec §5. Endpoint chưa có: books, loans, wallet…
> **M2 (03/12):** `POST /cards/issue`, `POST /cards/operations/{id}/reconcile`, `POST /card-sessions/{id}/verify-pin`, `GET /card-sessions/{id}/profile` và `error.details`: xem **`REST_API_CONTRACT_M2_APPROVED.md` (M2 v1.0, APPROVED / FROZEN)**. Bản `REST_API_CONTRACT_M2_DRAFT.md` chỉ còn là lịch sử.

## 0. Quy ước chung

| Mục | Giá trị |
|---|---|
| Base URL | `http://<host>:8080/api/v1`. Android Emulator dùng `http://10.0.2.2:8080/api/v1` |
| Xác thực | **HTTP Basic** trên **mọi** request (`Authorization: Basic base64(username:password)`). Stateless: không cookie, không token, không endpoint login. "Đăng nhập" = gọi `GET /auth/me` thành công |
| Content-Type | `application/json; charset=UTF-8` |
| Thời gian | `Instant` ISO-8601 UTC (`2026-12-03T03:41:27.522Z`). Ngày: `LocalDate` `YYYY-MM-DD` |
| Correlation | Header `X-Request-Id` (8–64 ký tự `[A-Za-z0-9-]`) được dùng lại nếu hợp lệ; nếu không, server tự sinh. Luôn có trong `error.requestId` |
| Enum | `UserRole`: `ADMIN`, `STUDENT` · `UserStatus`: `ACTIVE`, `LOCKED`, `DISABLED` · `ChipState`: `BLANK`, `ACTIVE`, `PIN_BLOCKED`, `DESTROYED` · `CardIssuanceStatus`: `PENDING`, `ISSUED`, `FAILED`, `UNKNOWN` · `CardManagementStatus`: `ACTIVE`, `REVOKED`, `REPLACED` · `CardOperationStatus`: `PREPARED`, `IN_FLIGHT`, `SUCCEEDED`, `FAILED`, `UNKNOWN`, `RECONCILED` |

### 0.1 Envelope

Thành công (`ApiResponse`, field `null` bị bỏ):
```json
{ "data": { } }
{ "data": [ ], "page": { "number": 0, "size": 10, "totalElements": 1, "totalPages": 1 } }
```
Lỗi (`ApiError`, field rỗng bị bỏ). HTTP status luôn phản ánh kết quả:
```json
{ "error": { "code": "VALIDATION_FAILED", "message": "Request validation failed", "requestId": "…",
             "fieldErrors": [ { "field": "studentCode", "message": "must be 4-12 letters or digits" } ] } }
```
`204 No Content` không có body.

### 0.2 Phân trang (danh sách có `page`)

Query `page` (từ 0), `size` (**mặc định 10** — giá trị mặc định của `@PageableDefault`; tối đa 100), `sort=field,asc|desc` (chỉ field trong whitelist, sai → 400 `INVALID_SORT`). Mặc định `createdAt,desc`.

### 0.3 Lỗi chung (mọi endpoint)

| HTTP | code | Khi nào |
|---|---|---|
| 401 | `AUTHENTICATION_REQUIRED` | Không có header Basic hoặc header sai định dạng. Kèm `WWW-Authenticate: Basic realm="…"` |
| 401 | `INVALID_CREDENTIALS` | Sai username/mật khẩu (không phân biệt username không tồn tại). Tài khoản LOCKED/DISABLED + **sai** mật khẩu cũng trả mã này |
| 401 | `ACCOUNT_LOCKED` / `ACCOUNT_DISABLED` | Đúng mật khẩu nhưng tài khoản bị khoá/vô hiệu. Có hiệu lực ngay request kế tiếp |
| 403 | `ACCESS_DENIED` | Sai vai trò, hoặc STUDENT truy cập dữ liệu không phải của mình, hoặc path không có rule (deny-by-default) |
| 400 | `VALIDATION_FAILED` | Bean Validation; chi tiết trong `fieldErrors` |
| 400 | `MALFORMED_REQUEST` | JSON hỏng, sai kiểu (`id=abc`), thiếu tham số bắt buộc |
| 400 | `INVALID_SORT` | `sort` ngoài whitelist |
| 404 | `RESOURCE_NOT_FOUND` | Hiếm gặp: path lạ thường bị chặn trước bởi deny-by-default (403 `ACCESS_DENIED`) |
| 405 | `METHOD_NOT_ALLOWED` | Sai method |
| 409 | `DATA_CONFLICT` | Vi phạm ràng buộc DB không lường trước |
| 500 | `INTERNAL_ERROR` | Lỗi khác (không lộ chi tiết) |

**Android:** mọi 401 sau khi đã đăng nhập nghĩa là credentials không còn dùng được → coi là hết phiên.

---

## 1. Authentication

### `GET /api/v1/auth/me`
- **Role:** ADMIN, STUDENT. **Request:** không body.
- **200** `CurrentAccountResponse` (`studentId` = `null` với ADMIN). Gọi thành công cập nhật `lastLoginAt`.
```json
{"data":{"id":2,"username":"dev-student-bb5de2","role":"STUDENT","status":"ACTIVE","studentId":1}}
{"data":{"id":1,"username":"dev-admin-30b7d0","role":"ADMIN","status":"ACTIVE","studentId":null}}
```
- **Lỗi:** 401 `AUTHENTICATION_REQUIRED` / `INVALID_CREDENTIALS` / `ACCOUNT_LOCKED` / `ACCOUNT_DISABLED`.

## 2. Users (ADMIN)

### `POST /api/v1/users` → 201
Request `CreateUserRequest`:
```json
{ "username": "sv.dev0001", "password": "<8–72 ký tự>", "role": "STUDENT", "studentId": 1 }
```
| Field | Ràng buộc |
|---|---|
| `username` | bắt buộc, `^[A-Za-z0-9._-]{3,80}$` |
| `password` | bắt buộc, 8–72 ký tự và ≤ 72 byte UTF-8 |
| `role` | bắt buộc, `ADMIN` \| `STUDENT` |
| `studentId` | bắt buộc khi `STUDENT` (hồ sơ có sẵn, chưa liên kết); phải `null` khi `ADMIN` |

Response `UserResponse`:
```json
{"data":{"id":2,"username":"dev-student-bb5de2","role":"STUDENT","status":"ACTIVE","studentId":1,"lastLoginAt":null,"createdAt":"2026-12-03T03:41:29.216350Z"}}
```
Lỗi: 400 `VALIDATION_FAILED` / `PASSWORD_TOO_LONG`; 404 `STUDENT_NOT_FOUND`; 409 `USERNAME_ALREADY_EXISTS` / `STUDENT_ALREADY_LINKED`; 422 `STUDENT_ACCOUNT_REQUIRES_PROFILE` / `ADMIN_ACCOUNT_CANNOT_HAVE_PROFILE`.

### `PATCH /api/v1/users/{id}/status` → 200
Request `{"status":"LOCKED"}` (`ACTIVE` | `LOCKED` | `DISABLED`). Response `UserResponse`.
Lỗi: 400 `VALIDATION_FAILED`; 404 `USER_NOT_FOUND`; 422 `CANNOT_CHANGE_OWN_STATUS`.

## 3. Students

`StudentResponse`:
```json
{"id":1,"studentCode":"DEV0001","fullName":"Sinh Vien Thu Nghiem","dateOfBirth":"2004-05-06","classDepartment":"CNTT-DEMO","avatarUrl":null,"userId":2,"createdAt":"2026-12-03T03:41:27.522Z","updatedAt":"2026-12-03T03:41:29.233Z"}
```
`userId` = tài khoản đăng nhập liên kết (`null` nếu chưa có).

### `POST /api/v1/students` → 201 (ADMIN)
Request `CreateStudentRequest`:
```json
{ "studentCode": "dev0001", "fullName": "Sinh Vien Thu Nghiem", "dateOfBirth": "2004-05-06", "classDepartment": "CNTT-DEMO", "avatarUrl": null }
```
| Field | Ràng buộc |
|---|---|
| `studentCode` | bắt buộc, `^[A-Za-z0-9]{4,12}$`; server `trim()` + **viết hoa** (`dev0001` → `DEV0001`) |
| `fullName` | bắt buộc, không rỗng, ≤ 150 |
| `dateOfBirth` | tuỳ chọn, phải ở quá khứ |
| `classDepartment` | tuỳ chọn, ≤ 120 |
| `avatarUrl` | tuỳ chọn, URL hợp lệ, ≤ 512 |

Lỗi: 400 `VALIDATION_FAILED`; 409 `STUDENT_CODE_ALREADY_EXISTS`.

### `GET /api/v1/students` → 200, có `page` (ADMIN)
Query: `keyword` (tiền tố MSSV, so sánh dạng viết hoa, **hoặc** chứa trong họ tên; ký tự `%`/`_` được escape), `classDepartment` (khớp chính xác), `hasAccount` (`true`/`false`), `page`, `size`, `sort` ∈ {`studentCode`, `fullName`, `classDepartment`, `createdAt`}.
```json
{"data":[{ …StudentResponse… }],"page":{"number":0,"size":20,"totalElements":1,"totalPages":1}}
```
Lỗi: 400 `INVALID_SORT`.

### `GET /api/v1/students/{id}` → 200 (ADMIN)
Lỗi: 404 `STUDENT_NOT_FOUND`; 400 `MALFORMED_REQUEST` (id không phải số); STUDENT → 403.

### `PATCH /api/v1/students/{id}` → 200 (ADMIN)
Request `UpdateStudentRequest`, mọi field tuỳ chọn: `fullName` (không rỗng, ≤ 150), `dateOfBirth` (quá khứ), `classDepartment` (≤ 120), `avatarUrl` (URL ≤ 512). **Không** đổi được `studentCode` hay liên kết tài khoản.
**Ngữ nghĩa:** field vắng hoặc `null` = **giữ nguyên**; chuỗi rỗng `""` cũng bị trim thành `null` = **giữ nguyên**. Hiện **không có cách xoá** giá trị (BUG-01, chờ quyết định D-7).
```json
{ "classDepartment": "CNTT-DEMO-2" }
```
Lỗi: 400 `VALIDATION_FAILED`; 404 `STUDENT_NOT_FOUND`.

### `GET /api/v1/students/me` → 200 (STUDENT)
Hồ sơ liên kết với tài khoản đang đăng nhập (không nhận id từ client).
Lỗi: 404 `STUDENT_PROFILE_NOT_FOUND`; ADMIN → 403.

## 4. Card metadata (MySQL, chỉ đọc)

`CardResponse`:
```json
{"id":41,"cardUid":"0102030405060708","studentId":1,"issuanceStatus":"ISSUED","managementStatus":"ACTIVE","current":true,
 "expiresOn":"2027-12-31","issuedAt":"…","synced":{"appletState":1,"pinTriesLeft":3,"pukTriesLeft":5,"counter":null,"balanceVnd":50000,"debtVnd":null,"at":"…"},
 "createdAt":"…","updatedAt":"…"}
```
`synced` là bản sao lần đọc chip gần nhất, **không** phải trạng thái chip hiện tại. (Mẫu này là cấu trúc theo DTO; DB dev hiện chưa có thẻ.)

| Method | Path | Role | Response | Lỗi |
|---|---|---|---|---|
| GET | `/api/v1/cards` | ADMIN | `CardResponse[]` + `page`; query `studentId`, `cardUid`, `issuanceStatus`, `managementStatus`; sort ∈ {`createdAt`,`issuedAt`,`expiresOn`,`cardUid`} | 400 `INVALID_SORT` |
| GET | `/api/v1/cards/{id}` | ADMIN; STUDENT chủ thẻ | `CardResponse` | 404 `CARD_NOT_FOUND`; 403 `ACCESS_DENIED` (STUDENT khác) |
| GET | `/api/v1/students/{studentId}/cards` | ADMIN; STUDENT chính mình | `CardResponse[]` (không phân trang, mới nhất trước) | 404 `STUDENT_NOT_FOUND` (ADMIN); 403 |
| GET | `/api/v1/cards/{id}/operations` | ADMIN; STUDENT chủ thẻ | `CardOperationResponse[]` + `page`; sort ∈ {`createdAt`,`completedAt`} | 404 `CARD_NOT_FOUND`; 403; 400 `INVALID_SORT` |

`CardOperationResponse`: `{id, cardId, actorUserId, operationType, status, swHex, bookCopyCode, amountVnd, failureReason, startedAt, completedAt, createdAt}` (không lộ idempotency key).

## 5. Virtual readers & Card sessions (ADMIN)

Cần backend chạy với `SMARTLIB_PCSC_ENABLED=true` và JCIDE có thẻ trong `JAVACOS Virtual Contact Reader 0`. Khi PC/SC tắt (mặc định): `/virtual-readers` → `{"data":[]}`, `POST /card-sessions` → 503 `CARD_READER_UNAVAILABLE`.

**Quy tắc phiên:**
- Một reader chỉ có **một** phiên mở; người khác mở → 409 `CARD_READER_BUSY` (sau khi chờ tối đa 5s).
- Phiên thuộc **ADMIN đã mở** nó. ADMIN khác dùng `sessionId` đó → **404 `CARD_SESSION_NOT_FOUND`** (cố ý giống phiên không tồn tại).
- Phiên tự đóng sau **2 phút** không dùng (quét mỗi 30s). Đóng phiên = reset thẻ (mất trạng thái PIN trên Applet) và giải phóng reader.
- Lỗi transport sau khi gửi lệnh (timeout/IO) → phiên bị huỷ; mở phiên mới.
- Một phiên xử lý một request tại một thời điểm; request đồng thời trên cùng phiên → 409 `CARD_READER_BUSY`.

### `GET /api/v1/virtual-readers` → 200
```json
{"data":[{"name":"JAVACOS Virtual Contact Reader 0","cardPresent":true,"configured":true},
         {"name":"JAVACOS Virtual Contactless Reader 1","cardPresent":false,"configured":false}]}
```
`configured` = reader mà backend mở phiên. Không gửi APDU.

### `POST /api/v1/card-sessions` → 201
Request (body **tuỳ chọn**, `OpenCardSessionRequest`):
```json
{ "readerName": "JAVACOS Virtual Contact Reader 0", "cardId": 41 }
```
| Field | Ý nghĩa |
|---|---|
| `readerName` | tuỳ chọn; nếu có phải đúng reader `configured`, sai → 404 `CARD_READER_NOT_FOUND` |
| `cardId` | tuỳ chọn, PK MySQL > 0; không tồn tại → 404 `CARD_NOT_FOUND`; CardID trên chip khác → 409 `CARD_MISMATCH` (phiên bị đóng) |

Server: connect + SELECT AID `F04C49420001` + GET_STATUS. Response `CardSessionResponse` (mẫu chạy thật):
```json
{"data":{"sessionId":"5b9acce8-4fe7-4f34-b45a-141605d6404e","readerName":"JAVACOS Virtual Contact Reader 0",
 "connectionStatus":"CONNECTED","idleExpiresAt":"2026-12-03T03:10:23.149655500Z",
 "status":{"cardUid":"0000000000000000","appletState":"BLANK","pinTriesLeft":3,"pukTriesLeft":5,
           "readAt":"2026-12-03T03:10:19.149655500Z","cardId":null,"studentId":null}}}
```
`status.cardId`/`studentId` tra MySQL theo CardID; `null` với thẻ BLANK hoặc chưa đăng ký.

| HTTP | code | Khi nào |
|---|---|---|
| 409 | `CARD_NOT_PRESENT` | Reader không có thẻ |
| 409 | `CARD_READER_BUSY` | Reader đang có phiên khác |
| 409 | `CARD_MISMATCH` | `cardId` không khớp chip |
| 404 | `CARD_READER_NOT_FOUND` / `CARD_NOT_FOUND` | xem trên |
| 503 | `CARD_READER_UNAVAILABLE` | PC/SC tắt hoặc không thấy reader |
| 504 | `CARD_TIMEOUT` | Thẻ không trả lời trong 10s |
| 502 | `CARD_COMMUNICATION_FAILED` | Lỗi kết nối/IO |
| 502 | `CARD_APPLET_NOT_FOUND` | SELECT trả `6A82` (message có `SW=6A82`) |
| 502 | `CARD_COMMAND_REJECTED` / `CARD_RESPONSE_INVALID` | SW khác `9000` / dữ liệu sai layout |

### `GET /api/v1/card-sessions/{sessionId}/status` → 200
GET_STATUS trên **cùng** kết nối (không SELECT lại). Response `ChipStatusResponse`:
```json
{"data":{"cardUid":"0000000000000000","appletState":"BLANK","pinTriesLeft":3,"pukTriesLeft":5,"readAt":"2026-12-03T03:10:19.356376100Z","cardId":null,"studentId":null}}
```
Lỗi: 404 `CARD_SESSION_NOT_FOUND` (không tồn tại, đã đóng, hết hạn, **hoặc của ADMIN khác**); 409 `CARD_MISMATCH` (thẻ trong reader đã bị thay → phiên bị đóng); 409 `CARD_READER_BUSY` (request đồng thời); 504/502 như trên (phiên bị huỷ).

### `DELETE /api/v1/card-sessions/{sessionId}` → 204
Reset thẻ, giải phóng reader. Lỗi: 404 `CARD_SESSION_NOT_FOUND` (kể cả đã đóng hoặc của ADMIN khác).

---

## 6. Ma trận quyền

| Endpoint | ADMIN | STUDENT | Không đăng nhập |
|---|---|---|---|
| `GET /auth/me` | ✅ | ✅ | 401 |
| `/users/**` | ✅ | 403 | 401 |
| `GET /students/me` | 403 | ✅ | 401 |
| `GET /students/{id}/cards` | ✅ | chỉ của mình | 401 |
| `/students/**` khác | ✅ | 403 | 401 |
| `GET /cards` | ✅ | 403 | 401 |
| `GET /cards/{id}`, `/cards/{id}/operations` | ✅ | chỉ thẻ của mình | 401 |
| `GET /virtual-readers`, `/card-sessions/**` | ✅ (phiên: chỉ người mở) | 403 | 401 |
| Mọi path khác | 403 | 403 | 401 |
