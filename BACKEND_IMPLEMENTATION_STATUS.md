# Smart Library Backend — Implementation Status

> Cập nhật: 2026-12-03. **Done** = có code; **Tested** = test tự động đã chạy pass; **Integrated** = đã chạy với Java Card Simulator thật qua Spring Boot.
> Chi tiết kiến trúc/bảo mật: `BACKEND_IMPLEMENTATION_REPORT.md`. CardGateway: `CARD_GATEWAY_INTEGRATION_PLAN.md`. Báo cáo đồng bộ cho System Architect: `docs/handoffs/BACKEND_STATE_SYNC_REPORT.md` (03/12).
> **M1 (03/12):** có Git local (baseline `e6dea7f`); BUG-02 (chủ sở hữu card-session) đã sửa; contract hiện hành `docs/contracts/REST_API_CONTRACT_CURRENT.md`; hướng dẫn Emulator `docs/guides/ANDROID_EMULATOR_BACKEND_SETUP.md`; kết quả `docs/handoffs/M1_BACKEND_RESULT.md`.
> Đối chiếu với: Master Spec `SL-SPEC-001 v1.0` (repo Android), tài liệu Applet (`C:\SmartCard\The_Thu_Vien\docs`), `ANDROID_API_INVENTORY.md`.

## 1. Tóm tắt

| Câu hỏi | Trả lời |
|---|---|
| Authentication | Spring Security **HTTP Basic**, stateless, BCrypt, ADMIN/STUDENT. Không JWT. Khớp Spec §4.1 [CHỐT] |
| API đã hoàn thành | 16 endpoint (mục 2) |
| API đã test | 16/16 có integration test (MockMvc + MySQL thật). 4 endpoint thẻ: test với fake transport **và** với Simulator thật qua REST (03/12) |
| CardGateway | Transport PC/SC, codec, StatusWordMapper, **card-session theo Spec §5.3**, SELECT → GET_STATUS: Done + Tested + **Integrated (JCIDE thật, qua REST)** |
| Đã kết nối Simulator thật? | **CÓ, ở mức transport + CardGateway (2026-12-03).** `PcscSimulatorPocTest` chạy thật trên `JAVACOS Virtual Contact Reader 0`: SELECT `9000`, GET_STATUS 11 byte `00 03 05 00×8` + `9000`, gửi từ thread khác thread mở phiên. **REST `/card-sessions` cũng đã chạy với thẻ thật** (mục 3): POST/GET status/DELETE, reader busy, idle timeout, CARD_NOT_PRESENT, 401/403 |
| Applet | 9 handler: **Oracle Simulator T=1 PASS** (101 APDU, theo Applet Agent). Trên JCIDE/JAVACOS mới chạy SELECT + GET_STATUS (qua Backend); các lệnh khác chưa |
| Kết quả test | 03/12 (sau M1): `./mvnw test` **159 chạy — 151 pass, 0 fail, 8 skip** (8 test Simulator opt-in). `SMARTLIB_PCSC_IT=true ./mvnw test -Dtest='CardSession*SimulatorRestTest,PcscSimulatorPocTest'` **8/8 PASS với Simulator thật** |

## 2. API

| API | Quyền | Done | Tested | Ghi chú / so với Spec |
|---|---|---|---|---|
| `GET /api/v1/auth/me` | ADMIN, STUDENT | ✅ | ✅ | DTO `{id, username, role, status, studentId}` = Spec §6.1 |
| `POST /api/v1/users` | ADMIN | ✅ | ✅ | |
| `PATCH /api/v1/users/{id}/status` | ADMIN | ✅ | ✅ | |
| `POST /api/v1/students` | ADMIN | ✅ | ✅ | DTO = Spec §6.2 |
| `GET /api/v1/students` | ADMIN | ✅ | ✅ | keyword, classDepartment, hasAccount, page/size/sort |
| `GET /api/v1/students/{id}` | ADMIN | ✅ | ✅ | |
| `PATCH /api/v1/students/{id}` | ADMIN | ✅ | ✅ | |
| `GET /api/v1/students/me` | STUDENT | ✅ | ✅ | |
| `GET /api/v1/cards` | ADMIN | ✅ | ✅ | Metadata MySQL |
| `GET /api/v1/cards/{id}` | ADMIN, STUDENT chủ thẻ | ✅ | ✅ | |
| `GET /api/v1/students/{id}/cards` | ADMIN, STUDENT chính mình | ✅ | ✅ | Spec ghi ADMIN; Backend cho thêm chủ sở hữu (Android cần cho MyCard) |
| `GET /api/v1/cards/{id}/operations` | ADMIN, STUDENT chủ thẻ | ✅ | ✅ | Spec ghi ADMIN — cần chốt có cho STUDENT không |
| `GET /api/v1/virtual-readers` | ADMIN | ✅ | ✅ fake + chạy thật | Liệt kê reader PC/SC thật |
| `POST /api/v1/card-sessions` | ADMIN | ✅ | ✅ fake + **Simulator thật** | SELECT + GET_STATUS; `{readerName?, cardId?}` |
| `GET /api/v1/card-sessions/{id}/status` | ADMIN (chỉ người mở phiên; người khác 404) | ✅ | ✅ fake + **Simulator thật** | GET_STATUS trên cùng kết nối; phát hiện thẻ bị thay |
| `DELETE /api/v1/card-sessions/{id}` | ADMIN (chỉ người mở phiên; người khác 404) | ✅ | ✅ fake + **Simulator thật** | Reset thẻ, giải phóng reader |
| verify-pin / profile / `POST /cards/issue` | — | ⏳ | — | Kế hoạch: plan §5; ISSUE_CARD có đề xuất chi tiết ở plan §4 nhưng **chưa triển khai** (chờ O-1, O-2) |
| BORROW / RETURN / TOPUP / PAY_FINE / RENEW / GET_BORROWED / GET_HISTORY / GET_BALANCE | — | ⛔ | — | **Không triển khai**: Applet chưa có handler |

`GET /api/v1/card-reader/status` của bản trước **đã bỏ**, thay bằng mô hình card-session của Spec. Lý do: VERIFY_PIN và GET_INFO là hai request, phải dùng chung một kết nối thẻ.

## 3. CardGateway — tiến độ

| Thành phần | Done | Tested | Integrated |
|---|---|---|---|
| Xác minh transport (PC/SC, tên reader, driver JCIDE) | ✅ | — | Reader thật ✅, thẻ ✅ |
| `PcscApduTransport`: một thread I/O mỗi phiên, Semaphore, exclusive, timeout, reset khi đóng | ✅ | ✅ PoC thật, gửi chéo thread | ✅ SELECT + GET_STATUS |
| `CardSessionManager`: sessionId, khoá mỗi phiên, idle 2 phút, huỷ khi lỗi transport | ✅ | ✅ 5 unit test | ✅ qua REST thật (busy, idle sweep, đóng phiên) |
| Codec SELECT, GET_STATUS, VERIFY_PIN, GET_INFO, ISSUE_CARD, Profile, Policy | ✅ | ✅ vector Contract §6 + 4 response thật từ Oracle | SELECT + GET_STATUS ✅ trên JCIDE; còn lại ❌ |
| `StatusWordMapper` | ✅ | ✅ | — |
| Luồng ghi + `card_operations` + UNKNOWN/đối soát | Thiết kế | — | — |

**Lỗi đã sửa trong đợt này:** SunPCSC gắn quyền exclusive với thread đã gọi `beginExclusive` (xác minh bằng `javap`). Bản trước gọi hàm này ở thread HTTP rồi gửi APDU ở thread khác, nên sẽ hỏng ngay lệnh SELECT đầu tiên với thẻ thật. Test với transport giả không bắt được lỗi này. Bản mới chạy mọi lời gọi PC/SC của một phiên trên cùng một thread. PoC test cũng mô phỏng việc gửi lệnh từ một thread khác.

**Kết quả PoC thật 2026-12-03** (`PcscSimulatorPocTest`, JCIDE 7.3 + JAVACOS, PC/SC đã bật theo `APPLET_PCSC_CONNECTION.md`; Applet Agent đo ATR `3BD01100C0FFB1209F1F07E8`, T=1):

| Bước | Thread | C-APDU | R-APDU | SW | Kết quả |
|---|---|---|---|---|---|
| Connect + `beginExclusive` | `pcsc-io` | — | — | — | OK, `JAVACOS Virtual Contact Reader 0` |
| SELECT AID `F04C49420001` | `main` | `00A4040006F04C49420001` | `9000` | `9000` | Applet được chọn |
| GET_STATUS | `other-request` | `800400000B` | `00030500000000000000009000` | `9000` | 11 byte → `BLANK`, PIN 3, PUK 5, CardID `0000000000000000` |
| Close (`endExclusive` + reset) | `pcsc-io` | — | — | — | Reader được giải phóng |

Gửi GET_STATUS từ thread khác thread mở phiên vẫn pass, nên bản sửa lỗi exclusive-thread đúng với thẻ thật. Response trùng với probe của Applet Agent.

**Chạy lại PoC** (chỉ đọc, không cần DB):
```
SMARTLIB_PCSC_IT=true ./mvnw test -Dtest=PcscSimulatorPocTest
```

**Kết quả REST với Simulator thật, 2026-12-03: 8/8 PASS.** Chạy với server HTTP thật (cổng ngẫu nhiên), HTTP Basic thật, MySQL `smart_library_test` và `PcscApduTransport` thật (không dùng Fake). APDU được ghi lại bằng `TracingApduTransport`, lớp chỉ dùng trong test.

| Test | Ca | Kết quả thật |
|---|---|---|
| `CardSessionSimulatorRestTest` (6) | `GET /virtual-readers` | 200: Contact Reader 0 `cardPresent=true, configured=true`; Contactless Reader 1 `cardPresent=false` |
| | POST → GET status → DELETE | 201 → 200 → 204. SELECT chỉ gửi **một lần** lúc POST; GET status chỉ gửi GET_STATUS, tức cùng kết nối giữa các request HTTP. Sau đó GET và DELETE lại đều 404 `CARD_SESSION_NOT_FOUND` |
| | Reader độc quyền | POST lần hai khi phiên đầu còn mở → 409 `CARD_READER_BUSY` (sau 2s chờ khoá). DELETE xong thì POST mới được 201 |
| | Idle timeout (4s, quét mỗi 1s) | Sau 6,5s: GET → 404, POST mới → 201 (reader đã được giải phóng) |
| | Không tồn tại | Session ngẫu nhiên → 404 `CARD_SESSION_NOT_FOUND`; `cardId` 999999999 → 404 `CARD_NOT_FOUND`; `readerName` lạ → 404 `CARD_READER_NOT_FOUND`; **không gửi APDU** |
| | Phân quyền | Không có credentials → 401 `AUTHENTICATION_REQUIRED`; sai mật khẩu → 401 `INVALID_CREDENTIALS`; STUDENT → 403 `ACCESS_DENIED` cho POST, GET status, DELETE và virtual-readers. Không gửi APDU; DELETE của STUDENT không đóng được phiên của ADMIN |
| `CardSessionNoCardSimulatorRestTest` (1) | Reader thật không có thẻ (Contactless Reader 1) | 409 `CARD_NOT_PRESENT` hai lần liên tiếp; lần hai không bị `BUSY` nên lỗi connect không giữ khoá reader |
| `PcscSimulatorPocTest` (1) | SELECT → GET_STATUS chéo thread | PASS |

APDU thật gửi qua REST (mọi lần mở phiên đều giống nhau; chạy trên thread HTTP `http-nio-*-exec-N`, I/O PC/SC chạy trên thread riêng của phiên):

| Lệnh | C-APDU | R-APDU | SW |
|---|---|---|---|
| SELECT | `00A4040006F04C49420001` | — | `9000` |
| GET_STATUS | `800400000B` | `0003050000000000000000` | `9000` |

HTTP mẫu (lấy từ log chạy thật; `requestId` và thời gian thay đổi theo lần chạy; header Authorization không được ghi):
```
POST /api/v1/card-sessions        (Basic ADMIN, không body)
201 {"data":{"sessionId":"5b9acce8-4fe7-4f34-b45a-141605d6404e","readerName":"JAVACOS Virtual Contact Reader 0",
     "connectionStatus":"CONNECTED","idleExpiresAt":"2026-12-03T03:10:23.149655500Z",
     "status":{"cardUid":"0000000000000000","appletState":"BLANK","pinTriesLeft":3,"pukTriesLeft":5,
               "readAt":"2026-12-03T03:10:19.149655500Z","cardId":null,"studentId":null}}}

GET /api/v1/card-sessions/5b9acce8-…/status
200 {"data":{"cardUid":"0000000000000000","appletState":"BLANK","pinTriesLeft":3,"pukTriesLeft":5,
             "readAt":"2026-12-03T03:10:19.356376100Z","cardId":null,"studentId":null}}

DELETE /api/v1/card-sessions/5b9acce8-…      → 204 (không body)
GET    /api/v1/card-sessions/5b9acce8-…/status
404 {"error":{"code":"CARD_SESSION_NOT_FOUND","message":"Card session not found or expired","requestId":"d2be6479-…"}}

POST /api/v1/card-sessions (khi phiên khác đang mở)
409 {"error":{"code":"CARD_READER_BUSY","message":"Card reader is busy, try again","requestId":"38aee024-…"}}

POST /api/v1/card-sessions (reader không có thẻ)
409 {"error":{"code":"CARD_NOT_PRESENT","message":"No card in the reader","requestId":"095b1e38-…"}}

POST /api/v1/card-sessions (Basic STUDENT)
403 {"error":{"code":"ACCESS_DENIED","message":"You do not have permission to access this resource","requestId":"14f462c5-…"}}
```

- Tài khoản test (1 ADMIN, 1 STUDENT) tạo mỗi lần chạy, username và mật khẩu sinh bằng `SecureRandom`, không in ra, xoá trong `@AfterEach`. Sau khi chạy đã đếm lại bằng JDBC: **0** user `sim-*` còn lại trong `smart_library_test`.
- Chỉ gửi SELECT và GET_STATUS; thẻ vẫn `BLANK`, PIN 3, PUK 5 sau toàn bộ test.
- Chưa kiểm được **command timeout** (10s) với thẻ thật, vì Simulator luôn trả lời ngay. Đường timeout chỉ có test bằng Fake (`lostResponse_closesSession_andReports504`).
- Cách chạy lại: `DB_PASSWORD` lấy từ biến môi trường (không hardcode):
```
SMARTLIB_PCSC_IT=true ./mvnw test -Dtest='CardSession*SimulatorRestTest,PcscSimulatorPocTest'
```

## 4. Cần Applet Agent / người dùng cung cấp

1. ~~Bật PC/SC trong JCIDE~~: xong 03/12, ATR `3BD01100C0FFB1209F1F07E8`, T=1, instance AID `F04C49420001`.
2. Chạy lại phần còn lại của bộ vector (VERIFY_PIN, GET_INFO, ISSUE…) trên JCIDE/JAVACOS.
3. Xác nhận C-03 trên JCIDE. Hiện mới có bằng chứng tĩnh.
4. Trả lời các điểm chốt ở plan §7 (OD-07 CardID, PIN/PUK ban đầu, ngày sinh rỗng, nhiều thẻ ảo).

## 5. Xung đột hợp đồng cần chốt với Android (không tự sửa)

| ID | Chủ đề | Backend hiện tại | Android hiện tại | Spec |
|---|---|---|---|---|
| CC-01 | Base path | `/api/v1` | Auth/Student đã theo `/api/v1` (Android Phase 1, 03/12); module khác còn `api/...` | `/api/v1` |
| CC-02 | Login | `GET /auth/me` + Basic | **Đã theo Backend** (Phase 1) | = Backend |
| CC-04 | Envelope | `{data, page}` / `{error:{code,message,requestId,fieldErrors?}}` | **Đã theo Backend** (Phase 1) | Ví dụ đề xuất = Backend |
| OD-04 | Tên ErrorCode | `INVALID_CREDENTIALS`, `CARD_NOT_PRESENT`… | code nội bộ `Result` | Đề xuất `AUTH_INVALID_CREDENTIALS`, `CARD_INSTANCE_UNAVAILABLE`… |
| CC-05/06 | PIN | card-session (Spec) | `cards/{id}/verify-pin` → pinToken | card-session |
| — | `POST /card-sessions` body | `{readerName?, cardId?}` | — | `{cardId, readerKey}` |

## 6. Blockers

| # | Blocker | Bên xử lý |
|---|---|---|
| B1 | ~~JCIDE chưa xuất thẻ ảo qua PC/SC~~ — **đã giải quyết 03/12** | — |
| B2 | Chưa có bằng chứng trên JCIDE (mới có trên Oracle) | Applet Agent |
| B3 | OD-07: nguồn CardID; PIN/PUK ban đầu; PUK giao cho ai | Architect |
| B4 | OD-01: nhiều thẻ ảo độc lập | PoC chung |
| B5 | Docker tắt nên dùng MySQL local `smart_library_test` thay Testcontainers | Môi trường |

## 7. Bước tiếp theo

1. ~~PoC SELECT → GET_STATUS~~ và ~~REST card-session với Simulator thật~~: PASS 03/12.
1b. Xác nhận O-1 (ngày sinh rỗng) và O-2 (131 byte trên JCIDE) ở plan §4.6, rồi mới triển khai ISSUE_CARD theo đề xuất plan §4.
2. Triển khai `verify-pin` và `profile` trên card-session (plan §5), test bằng các vector Oracle #7, #8, #73, #86–88.
3. Triển khai `POST /cards/issue` sau khi chốt OD-07 (plan §4).
4. Rate limiting cho Basic Auth và TLS trước khi đưa ra mạng.

## 8. File thay đổi trong đợt này

- **Main mới:** `cardgateway/session/{CardSession, CardSessionManager, CardSessionProperties, CardSessionConfig}`, `cardgateway/service/{CardSessionService, CardErrors}`, `cardgateway/controller/CardSessionController`, `cardgateway/dto/{OpenCardSessionRequest, CardSessionResponse, ChipStatusResponse, VirtualReaderResponse}`.
- **Main sửa:** `PcscApduTransport` (thread I/O cho mỗi phiên, Semaphore), `ApduTransport` (`readers()`), `ApduSession`, `DisabledApduTransport`, `CardGateway` (làm việc trên một phiên có sẵn), `ErrorCode` (+`CARD_READER_NOT_FOUND`, `CARD_SESSION_NOT_FOUND`, `CARD_MISMATCH`), `SecurityConfig`, `application.yaml` (`app.card.session.*`).
- **Main xoá:** `CardReaderController`, `CardReaderService`, `CardReaderStatusResponse`.
- **Test:** `CardSessionManagerTest`, `CardSessionIntegrationTest` (thay `CardReaderIntegrationTest`), sửa `CardGatewayTest`, `PcscSimulatorPocTest` (in hex), `FakeApduTransport`. Ngày 03/12 thêm `CardSessionSimulatorRestTest`, `CardSessionNoCardSimulatorRestTest`, `support/SimulatorRestSupport`, `support/TracingApduTransport` (đều opt-in bằng `SMARTLIB_PCSC_IT=true`).
- **Không đổi:** schema MySQL, APDU Contract, repo Applet và Android (chỉ đọc).
