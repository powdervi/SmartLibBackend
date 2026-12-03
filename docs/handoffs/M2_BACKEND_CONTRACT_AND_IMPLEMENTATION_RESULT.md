# M2A — BACKEND: ISSUE / VERIFY PIN / GET INFO — CONTRACT & IMPLEMENTATION RESULT

> **Ngày:** 2026-12-03 · **Kết luận: IMPLEMENTED (Fake transport) — M2 CHƯA PASS.**
> Code, journal, idempotency và test đã xong và xanh. **Chưa** chạy REST E2E thật trên JCIDE, **chưa** gửi ISSUE_CARD thật (đúng yêu cầu lượt này), và các quyết định M2-D1…D13 **chưa được Project Lead duyệt**.
> Không đổi APDU Contract, không đổi schema MySQL, không reset Simulator, không gửi APDU nào tới `JAVACOS Virtual Contact Reader 0` trong lượt này.

## 1. Đầu vào đã đọc

| Nguồn | Điểm dùng cho M2 |
|---|---|
| Master Spec v1.0 §3.2, §4.2–4.3, §5.3, §6.4–6.5, §9.2–9.3, §14 | Catalog 3 endpoint, PIN/PUK, idempotency, luồng Issue 6 bước, UNKNOWN → đối soát GET_STATUS |
| APDU Contract v1.0 §1–4 | ISSUE 131 B, profile 100 B, BCD, UTF-8 cắt theo byte, SW `63Cx/6982/6983/6985/6A80` |
| `REST_API_CONTRACT_CURRENT.md`, `M1_BACKEND_*` | Envelope, ownership phiên, exclusive ngắn (`ab5b207`) |
| Applet `M1_APPLET_JCIDE_ISSUE_RESULT.md` | JCIDE: ISSUE 9000, ACTIVE `F102030405060708`, VERIFY 9000, GET_INFO 100 B; PIN giữ qua idle 10 s, mất sau deselect/reset; `6982` trước VERIFY |
| `BACKEND_STATE_SYNC_REPORT.md` §15 | D-1, D-2, D-3, D-6, D-11 (đề xuất cũ) |

## 2. Contract đề xuất

`docs/contracts/REST_API_CONTRACT_M2_DRAFT.md` (DRAFT). Tóm tắt:

| Endpoint | Role | Thành công | Lỗi chính |
|---|---|---|---|
| `POST /api/v1/cards/issue` | ADMIN | 201 (mới) / 200 (replay) + PUK | 400, 404, 409 `STUDENT_ALREADY_HAS_CARD`/`CARD_NOT_BLANK`/`IDEMPOTENCY_KEY_REUSED`/`CARD_OPERATION_IN_PROGRESS`, 422 `CARD_PROFILE_NOT_ENCODABLE`/`CARD_OPERATION_FAILED`, 502 `CARD_COMMAND_REJECTED`/`CARD_OPERATION_UNKNOWN` |
| `POST /api/v1/cards/operations/{id}/reconcile` (**mới, ngoài Spec**) | ADMIN | 200 `RECONCILED` hoặc `FAILED NOT_APPLIED` | 409 `RECONCILIATION_CONFIRMATION_REQUIRED`/`CARD_MISMATCH`, 422 |
| `POST /api/v1/card-sessions/{id}/verify-pin` | ADMIN chủ phiên | 200 `{verified, cardUid, appletState, pinTriesLeft}` | 422 `CARD_PIN_INCORRECT`+`pinTriesLeft`, 409 `CARD_PIN_BLOCKED`/`CARD_NOT_ISSUED`/`CARD_DESTROYED`/`CARD_MISMATCH` |
| `GET /api/v1/card-sessions/{id}/profile` | ADMIN chủ phiên | 200 profile từ chip | 409 `CARD_PIN_NOT_VERIFIED`, 502 `CARD_RESPONSE_INVALID` |

Envelope thêm `error.details` (tương thích ngược). 14 ErrorCode mới (§0.2 của contract).

## 3. Giữ nguyên cơ chế phiên

- **Ownership:** mọi endpoint mới đi qua `CardSessionManager.use/readerName(sessionId, username)`. Phiên của ADMIN khác trả 404 (đã test).
- **Reader lease / Card handle:** không đổi. Phiên giữ handle + Semaphore; SELECT chỉ một lần khi mở phiên.
- **PC/SC exclusive ngắn:** mỗi request là **một** exclusive unit:

| Request | APDU trong unit (đã assert thứ tự BEGIN/APDU/END) |
|---|---|
| verify-pin | GET_STATUS → VERIFY_PIN → GET_STATUS |
| profile | GET_STATUS → GET_INFO (chỉ khi cờ PIN của phiên = true) |
| issue | (unit 1) GET_STATUS fail-fast · (unit 2) GET_STATUS → *[DB: IN_FLIGHT]* → ISSUE_CARD → GET_STATUS |
| reconcile | GET_STATUS |

- **Không SELECT lại** giữa VERIFY_PIN và GET_INFO (test: đúng 1 SELECT trong cả chuỗi open → verify → profile).
- GET_STATUS đầu mỗi unit kiểm CardID của phiên. Thẻ bị thay → đóng phiên, `CARD_MISMATCH`, không gửi PIN.
- Cờ `pinVerified` gắn với phiên (RAM): bật khi VERIFY 9000, tắt khi VERIFY sai, khi thẻ trả `6982`, khi bind CardID khác, khi ISSUE trên phiên. Mất cùng phiên (DELETE, idle 2 phút, lỗi transport, restart). Đây chỉ là cổng phía Backend; chip vẫn là nơi quyết định (`6982` được xử lý).

## 4. CardID (M2-D1 / D-1) **[CHƯA DUYỆT]**

`SecureRandomCardIdGenerator`: 8 byte `SecureRandom` → 16 hex HOA. Không bao giờ trả `0000000000000000` (CardID của thẻ BLANK). `IssueJournal.prepare` kiểm `existsByCardUid` (tối đa 5 lần), rồi `uq_cards_card_uid` chặn lần cuối. 64 bit ngẫu nhiên nên xác suất trùng không đáng kể. Không dùng prefix hay số tuần tự, để không lộ số lượng thẻ.

## 5. PIN ban đầu, PUK, PUK hiển thị một lần, mất response (M2-D2/D3) **[CHƯA DUYỆT]**

- **PIN:** sinh viên nhập. JSON `char[]` → `CardSecret` (byte, xoá sau khi dùng). Mảng request bị xoá trong `finally`. DTO `toString` che `***`. Lỗi validation không echo giá trị (test).
- **PUK:** `PukGenerator`, 8 chữ số `SecureRandom`. **Không ghi MySQL** (schema không có cột PUK). Không log. Chỉ có trong APDU ISSUE (`sensitive`, `wipe()`) và trong response thành công (`Cache-Control: no-store`).
- **Mất response HTTP:** PUK được giữ **trong RAM** (`PukEscrow`), 10 phút, gắn `operationId` và **ADMIN đã phát hành**. Có hai cách nhận lại:
  - retry cùng `idempotencyKey` → 200 `pukDelivery=REPLAY`;
  - reconcile thành công → `REPLAY`.
- Sau cửa sổ, khi restart, khi ADMIN khác hỏi, hoặc khi operation FAILED: PUK bị xoá (`Arrays.fill`) → `UNAVAILABLE`. Đặt `app.card.issue.puk-replay-window=0` để PUK chỉ trả đúng một lần.
- **Rủi ro còn lại:** nếu mất response và không retry trong 10 phút, PUK mất vĩnh viễn. Thẻ vẫn dùng được bằng PIN, nhưng không UNBLOCK hay RENEW được. Chính sách thu hồi hoặc cấp lại thẻ cần Project Lead quyết định (O-4).

## 6. Profile 100 B, payload 131 B, DOB rỗng, UTF-8, BCD

`IssueProfiles.build` chạy **trước** mọi journal và APDU:
- MSSV phải là ASCII in được, 1–12 ký tự; nếu không → 422, không bao giờ cắt.
- Họ tên (48 B) và lớp/khoa (32 B): chuẩn hoá **NFC**, rồi cắt theo byte UTF-8 **ở ranh giới ký tự** (`BinaryFields.utf8Prefix` khớp đúng `putUtf8Truncated`). Trường bị cắt được báo trong `truncatedFields`. Có ký tự NUL → 422.
- **DOB rỗng → `00000000`** (D-3, chưa duyệt). Khi đọc, `00000000` → `null`. Hạn thẻ là BCD từ `expiresOn`.
- Policy mặc định `050E07D00000C350`.
- Test kiểm từng offset của 131 byte: CardID, pinLen, PIN slot, PUK = PUK trong response, policy, MSSV, tên NFD dài → NFC đã cắt ≤ 48 B, DOB `00000000`, lớp có dấu, expiry BCD.
- Decode GET_INFO: BCD sai hoặc ngày không tồn tại → `CARD_RESPONSE_INVALID`, message không chứa dữ liệu.

## 7. Operation journal + idempotency

**Trạng thái** (`IssueJournal`, mỗi bước là một transaction ngắn tự commit; không transaction DB nào mở trong lúc I/O thẻ):

| Kết cục | `card_operations.status` | `failure_reason` | `cards.issuance_status` | Slot "thẻ hiện hành" |
|---|---|---|---|---|
| ISSUE 9000 | `SUCCEEDED`, `sw_hex=9000` | — | `ISSUED` + `issued_at`, `applet_state`/tries | giữ |
| SW ≠ 9000 | `FAILED`, `sw_hex` | `REJECTED: …` | `FAILED` | **giải phóng** |
| Không gửi được | `FAILED` | `NOT_SENT: …` | `FAILED` | giải phóng |
| Có thể đã gửi, không có SW | `UNKNOWN` | lý do | `UNKNOWN` | **giữ** (chặn phát hành thẻ thứ hai) |
| Reconcile thấy ACTIVE đúng CardID | `RECONCILED` | `APPLIED: …` | `ISSUED` | giữ |
| Reconcile thấy BLANK + xác nhận | `FAILED` | `NOT_APPLIED: …` | `FAILED` | giải phóng |

`NOT_SENT` được lưu là `FAILED` + tiền tố lý do, vì schema không có enum này (M2-D11, không đổi schema). Phân biệt `NOT_SENT` và `UNKNOWN` dựa trên `CardTransportException.Delivery` cùng cờ `sent`, cờ này được bật ngay trước `transmit(ISSUE)`. Lỗi không xác định sau khi đã có thể gửi → `UNKNOWN`, chọn phía an toàn.

**Idempotency:** `card_operations.idempotency_key` UNIQUE. Hai request cùng key chạy đồng thời bị chặn bằng claim trong RAM (409 `CARD_OPERATION_IN_PROGRESS`). Bảng replay ở contract §1.4. Request chết giữa chừng (crash/restart) được xử lý ở lần replay hoặc reconcile kế tiếp: `PREPARED` → `FAILED NOT_SENT`, `IN_FLIGHT` → `UNKNOWN`. **ISSUE_CARD không bao giờ được gửi lại cho cùng operation** (test đếm đúng 1 APDU `80010000…` sau replay, retry và reconcile).

## 8. Ranh giới transaction DB ↔ Java Card

| Bước | DB | Thẻ | Nếu hỏng ở đây |
|---|---|---|---|
| 1 Validate + GET_STATUS BLANK | đọc | GET_STATUS | không có journal; lỗi trả thẳng |
| 2 `prepare` (TX1) | INSERT card PENDING + op PREPARED, commit | — | không gửi gì |
| 3 Guard GET_STATUS | — | GET_STATUS | `FAILED NOT_SENT` |
| 4 `markInFlight` (TX2) | commit **trước** khi gửi | — | DB lỗi → ISSUE **không** được gửi, `FAILED NOT_SENT` (unit test) |
| 5 ISSUE_CARD | — | ghi | có SW → bước 6; không SW → `UNKNOWN` hoặc `NOT_SENT` theo delivery |
| 6 `succeed`/`failRejected` (TX3) | commit | — | 9000 nhưng DB lỗi → op vẫn `IN_FLIGHT`, trả 502 `UNKNOWN`, PUK giữ trong RAM. Replay → `UNKNOWN` → reconcile → `RECONCILED` (unit test). **Không bao giờ giả định thẻ đã rollback** |

TX2 chạy **bên trong** exclusive unit (vài ms, < 5 s timeout của Windows), để không chương trình nào chen APDU giữa guard và ISSUE. `IssueJournal` dùng `TransactionTemplate` `REQUIRED`: ở production mỗi lời gọi là một transaction riêng, còn trong test thì join transaction rollback của test. Đã kiểm sau khi chạy suite: `smart_library_test.cards` và `card_operations` đều 0 dòng.

## 9. File đã thay đổi

**Mới:**
- `card/issue/*`: `CardIssueService`, `IssueJournal`, `IssueProfiles`, `PukEscrow`, `PukGenerator`, `CardIdGenerator`, `SecureRandomCardIdGenerator`, `CardIssueController`, `IssueCardRequest`, `IssueCardResponse`, `ReconcileIssueRequest`, `CardIssueProperties`, `CardIssueConfig`.
- `cardgateway/dto/VerifyPinRequest`, `VerifyPinResponse`, `CardProfileResponse`.
- `common/validation/SecretDigits(+Validator)`: kiểm `char[]` toàn chữ số, không echo giá trị.

**Sửa:**
- `CardGateway`: thêm `verifyPin`, `readProfile`, `issueCard` (trả SW, `wipe()`).
- `CardSessionService`: thêm `verifyPin`, `profile`, và helper `onBoundCard`.
- `CardSessionController`: thêm 2 endpoint.
- `CardSession` / `SessionView`: thêm cờ `pinVerified`.
- `Card`, `CardOperation`: factory và các bước chuyển trạng thái có kiểm tra.
- Repositories: `findByIdempotencyKey`, `existsByCardUid`, `existsByCurrentStudentId`.
- `ErrorCode`: +14 mã. `ApiError`, `BusinessException`, `ErrorResponses`, `GlobalExceptionHandler`: thêm `details`.
- `SecurityConfig`: thêm 2 POST cho ADMIN.
- `application.yaml`: thêm `app.card.issue.*`.
- `BinaryFields.utf8Prefix`, `LibraryApdus.decodeProfile`, `MalformedCardResponseException`.

**Docs:** contract M2 draft (mới), một dòng trỏ tới nó trong `REST_API_CONTRACT_CURRENT.md`, báo cáo này.

**Không đổi:** `smart_library_full.sql`, APDU Contract, `PcscApduTransport`, các REST endpoint M1.

## 10. Kết quả test

| Lệnh | Kết quả |
|---|---|
| `./mvnw test` (toàn bộ, `DB_PASSWORD` inline, schema `smart_library_test`) | **200 chạy · 192 pass · 0 fail · 8 skip** (trước M2: 169/161/0/8; +31 test) |
| 8 skip | Test Simulator opt-in (`SMARTLIB_PCSC_IT=true`). **Không chạy:** lượt này không được giao reader, và thẻ JCIDE hiện đã ACTIVE (các test cũ kỳ vọng BLANK) |
| `CardIssueIntegrationTest` (mới) | 10/10: thành công + layout 131 B + replay + key reuse, không BLANK, `6A80` → FAILED + giải phóng slot + key mới, mất response → UNKNOWN + không gửi lại + chặn sinh viên + reconcile → RECONCILED + PUK REPLAY, BLANK reconcile cần xác nhận, NOT_SENT, PREPARED/IN_FLIGHT bỏ dở, UTF-8/NFC/DOB, validation, quyền, log không chứa PIN/PUK |
| `CardPinIntegrationTest` (mới) | 8/8: verify → profile không re-SELECT, profile trước PIN không gửi APDU, `63C2`, `6983`/PIN_BLOCKED không thử, BLANK, `6982` xoá cờ, profile hỏng, thẻ bị thay, validation và quyền, log không chứa PIN |
| Unit mới | `CardIssueServiceTest` 3 (DB lỗi sau 9000 / trước gửi, xoá PIN), `IssueProfilesTest` 6, `PukEscrowAndGeneratorsTest` 4 |
| DB sau suite | test: cards 0, card_operations 0 · dev `smart_library`: cards 0, card_operations 0 |

**Tất cả bằng `FakeApduTransport`.** Điều này chứng minh logic Backend, **không** chứng minh tích hợp JCIDE.

## 11. Bảo mật đã kiểm

- Không có PIN/PUK trong MySQL, log, `toString` hay message lỗi. Test `OutputCaptureExtension` khẳng định log không chứa PIN và PUK.
- `CommandApdu` ISSUE/VERIFY được đánh dấu `sensitive` và gọi `wipe()`. `ResponseApdu.toString` không in data. Profile (dữ liệu cá nhân) không được log.
- Response có PUK đặt `Cache-Control: no-store`.
- Mật khẩu MySQL chỉ truyền inline cho lệnh test, không ghi ra file, tài liệu hay commit.

## 12. Blockers / việc còn lại

| # | Việc | Ai |
|---|---|---|
| B-1 | Duyệt M2-D1…D13 (contract §8), nhất là D3 (PUK replay window) và D4 (DOB rỗng) | Project Lead |
| B-2 | **REST E2E thật trên JCIDE:** cần reader được giao + một thẻ **BLANK** riêng (thẻ hiện tại ACTIVE `F102030405060708` không được ISSUE lại) | Project Lead / Applet Agent |
| B-3 | Backend đang chạy (PID 41540) là bản **trước** M2. Cần restart để Android thấy endpoint mới | Backend, khi được yêu cầu |
| B-4 | VERIFY_PIN/GET_INFO thật qua REST trên thẻ ACTIVE hiện tại: cần PIN của thẻ test (Applet đã che) và quyền dùng reader. Mỗi lần thử sai trừ lượt | Applet Agent |
| B-5 | Thu hồi/thay thẻ (revoke) chưa có API, nên thẻ `UNKNOWN`/`ISSUED` cũ chặn phát hành mới cho sinh viên đó | Milestone sau |
| B-6 | UNBLOCK/RENEW (dùng PUK) chưa có; khi PUK mất (§5) chưa có quy trình | Project Lead |
| B-7 | Claim "in progress" và PUK escrow nằm trong RAM, nên chỉ đúng với **một** instance Backend | Ghi nhận |
| B-8 | Android cần cập nhật DTO theo contract M2 draft | Android Agent |

## 13. Bước E2E đề xuất (khi được phép)

1. Restart Backend (bản M2, PC/SC bật). Xác nhận reader rảnh và có thẻ BLANK dành riêng.
2. `POST /card-sessions` → BLANK.
3. `POST /cards/issue` (sinh viên hư cấu, PIN test) → 201, ghi lại PUK ngoài hệ thống.
4. `GET status` → ACTIVE đúng `cardUid`. Kiểm DB: `ISSUED` + `SUCCEEDED`.
5. Retry cùng key → 200 `REPLAY`, log transport không có APDU `01` thứ hai.
6. Chờ 30–60 s → `verify-pin` → chờ 30–60 s → `profile`. So từng trường với MySQL (NFC, DOB `null`).
7. `DELETE` phiên.

Chỉ khi các bước trên PASS và Project Lead duyệt contract thì mới đánh dấu **M2 PASS**.
