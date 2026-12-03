# Smart Library — REST API Contract M2 v1.0 (APPROVED / FROZEN)

> **Phiên bản:** M2 v1.0 · **Ngày:** 2026-12-03 · **Trạng thái:** **APPROVED / FROZEN**.
> - Project Lead đã duyệt M2-D1 → M2-D13 (§8).
> - Source Backend, test tự động và tài liệu này đã được đối chiếu và khớp nhau. Commit ghi trong `docs/handoffs/M2_BACKEND_CONTRACT_FREEZE_RESULT.md`.
> - **M2 E2E: CHƯA PASS.** Toàn bộ kiểm thử dùng transport giả, chưa chạy REST trên JCIDE thật (§9).
>
> **Thay thế:** `REST_API_CONTRACT_M2_DRAFT.md`. File DRAFT được giữ lại làm lịch sử, không dùng để code. Danh sách thay đổi so với DRAFT ở §10.
>
> **Bổ sung cho** `REST_API_CONTRACT_CURRENT.md`, nơi định nghĩa envelope, HTTP Basic, phân trang và các lỗi chung. Các phần đó giữ nguyên.
>
> **Nguồn:**
> - Master Spec v1.0 (SL-SPEC-001) §3.2, §4.2–4.3, §5.3, §6.4–6.5, §7.4, §9.2–9.3; Change Log M2 (§16);
> - APDU Contract v1.0 §1–4 (không đổi);
> - báo cáo Applet `M1_APPLET_JCIDE_ISSUE_RESULT.md`.
>
> Mọi thay đổi contract sau bản này phải theo Master Spec §13 (Change Control): có đề xuất, có phê duyệt và tăng phiên bản.

## 0. Quy ước chung

### 0.1 `error.details` (M2-D13)

`ApiError` có thêm object `details`. Object này bị bỏ khỏi JSON khi rỗng nên không ảnh hưởng client cũ. Nó chỉ chứa giá trị cho máy đọc, **không bao giờ** chứa PIN, PUK, APDU hay dữ liệu hồ sơ trên chip.

```json
{ "error": { "code": "CARD_PIN_INCORRECT", "message": "Incorrect PIN", "requestId": "…",
             "details": { "pinTriesLeft": 2 } } }
```

| Key | Kiểu | Xuất hiện trong |
|---|---|---|
| `pinTriesLeft` | int | `CARD_PIN_INCORRECT`, `CARD_PIN_BLOCKED` |
| `operationId` | long | mọi lỗi ISSUE xảy ra sau khi đã ghi journal; `CARD_OPERATION_FAILED`/`UNKNOWN`; reconcile `CARD_MISMATCH` |
| `cardId` | long | `CARD_OPERATION_UNKNOWN` |
| `sw` | string 4 hex | `CARD_COMMAND_REJECTED` và `CARD_NOT_BLANK` khi thẻ từ chối ISSUE; `CARD_OPERATION_FAILED` (nếu có) |
| `failureReason` | string | `CARD_OPERATION_FAILED`. Bắt đầu bằng `NOT_SENT:` (lệnh chưa tới thẻ) hoặc `REJECTED:` (thẻ trả SW ≠ 9000) |
| `observedState` | string | reconcile `CARD_MISMATCH`: `BLANK`, `ACTIVE`, `PIN_BLOCKED` hoặc `DESTROYED` |

`fieldErrors` (`[{field, message}]`) dùng cho `VALIDATION_FAILED` và `CARD_PROFILE_NOT_ENCODABLE`. `message` không bao giờ chứa giá trị PIN/PUK đã gửi.

### 0.2 ErrorCode của M2 (M2-D9)

| HTTP | code | Ý nghĩa |
|---|---|---|
| 409 | `STUDENT_ALREADY_HAS_CARD` | Sinh viên đã có thẻ hiện hành: `PENDING`, `ISSUED` hoặc `UNKNOWN` với `management=ACTIVE` |
| 409 | `CARD_NOT_BLANK` | Thẻ trong reader không BLANK (theo GET_STATUS), hoặc thẻ trả `6985` cho ISSUE |
| 422 | `CARD_PROFILE_NOT_ENCODABLE` | Hồ sơ sinh viên không ghi được lên chip; `fieldErrors` nêu từng trường (§6) |
| 409 | `IDEMPOTENCY_KEY_REUSED` | Cùng `idempotencyKey` nhưng khác ADMIN, `studentId` hoặc `expiresOn` |
| 404 | `CARD_OPERATION_NOT_FOUND` | `operationId` không tồn tại hoặc không phải ISSUE_CARD |
| 409 | `CARD_OPERATION_IN_PROGRESS` | Một request khác cùng key/operation đang chạy |
| 422 | `CARD_OPERATION_FAILED` | Replay một operation đã FAILED, tức chắc chắn **không** áp dụng lên thẻ. Dùng key mới để thử lại |
| 502 | `CARD_OPERATION_UNKNOWN` | Lệnh ghi có thể đã tới thẻ nhưng không có SW. **Không gửi lại**, phải reconcile |
| 409 | `CARD_NOT_ISSUED` | VERIFY_PIN trên thẻ BLANK |
| 422 | `CARD_PIN_INCORRECT` | Thẻ trả `63Cx`; `details.pinTriesLeft = x` |
| 409 | `CARD_PIN_BLOCKED` | Thẻ ở `PIN_BLOCKED` hoặc trả `6983`; cần UNBLOCK bằng PUK (chưa có API) |
| 409 | `CARD_DESTROYED` | Thẻ `DESTROYED` (PUK sai 5 lần). Master Spec §4.3 đề xuất tên `CARD_PUK_BLOCKED`; M2-D9 chốt dùng `CARD_DESTROYED` |
| 409 | `CARD_PIN_NOT_VERIFIED` | Đọc dữ liệu bảo vệ khi phiên chưa VERIFY_PIN, hoặc thẻ trả `6982` (phiên PIN trên chip đã mất) |

**Không dùng 401/403 cho lỗi PIN.** 401/403 chỉ dành cho HTTP Basic và phân quyền.

Các mã đọc thẻ đã có vẫn áp dụng: `CARD_SESSION_NOT_FOUND` 404, `CARD_READER_BUSY` 409, `CARD_MISMATCH` 409, `CARD_COMMUNICATION_FAILED` 502, `CARD_TIMEOUT` 504, `CARD_COMMAND_REJECTED` 502, `CARD_RESPONSE_INVALID` 502, `CARD_READER_UNAVAILABLE` 503.

---

## 1. `POST /api/v1/cards/issue` → 201 / 200 (ADMIN)

Phát hành thẻ thật: ISSUE_CARD (INS `01`, Lc `83` = 131 byte) lên một thẻ **BLANK**, trong card session do chính ADMIN đó mở. Không có kiểu "issue chỉ trong DB".

### 1.1 Request

```json
{
  "idempotencyKey": "4f0e5a52-7d1c-4a8e-9a43-0c3f1f5c2b77",
  "sessionId": "34a17562-ce9f-4c8a-8140-7785a9de0614",
  "studentId": 14,
  "pin": "908172",
  "puk": "56473829",
  "expiresOn": "2030-12-31"
}
```

| Field | Ràng buộc | Quyết định / ghi chú |
|---|---|---|
| `idempotencyKey` | bắt buộc, `^[A-Za-z0-9._:-]{8,80}$` | **M2-D8**: nằm trong body. Client sinh **một lần cho mỗi lần bấm "Phát hành"** (UUID) và **gửi lại y nguyên khi retry** |
| `sessionId` | bắt buộc, ≤ 64 ký tự | Phiên do chính ADMIN này mở bằng `POST /card-sessions` (không truyền `cardId`) trên thẻ BLANK |
| `studentId` | bắt buộc, > 0 | Hồ sơ lấy từ MySQL (§6) |
| `pin` | bắt buộc, 4–6 chữ số ASCII | **M2-D2**: sinh viên nhập |
| `puk` | bắt buộc, đúng 8 chữ số ASCII | **M2-D2**: Android (luồng ADMIN) sinh bằng nguồn ngẫu nhiên an toàn (`SecureRandom`); thủ thư chịu trách nhiệm lưu giữ |
| `expiresOn` | bắt buộc, `YYYY-MM-DD` | **M2-D7**: phải **sau hôm nay** và **không quá hôm nay + 10 năm**, "hôm nay" tính theo **Asia/Ho_Chi_Minh**. Ghi BCD vào chip và lưu vào `cards.expires_on` |

**PIN/PUK:** Backend không lưu (MySQL, file, RAM sau request), không log, không trả lại trong response hay lỗi. Mảng ký tự bị xoá ngay sau khi xử lý. Request bị validation từ chối không echo giá trị.

**Không có trong request:**
- `cardUid`: Backend sinh (**M2-D1**).
- `policy`: Backend quản lý (**M2-D6**). Mặc định theo APDU Contract §3.1 là `05 0E 07D0 0000C350` (5 cuốn, 14 ngày, 2.000 đ/ngày, nợ tối đa 50.000 đ). Có thể đổi phía server qua `app.card.issue.policy.*`; giá trị ngoài miền hợp lệ làm Backend dừng khởi động.

Field lạ trong body bị bỏ qua (Jackson mặc định).

### 1.2 Thứ tự kiểm tra (không ghi journal, không gửi APDU khi lỗi)

1. Bean validation → 400 `VALIDATION_FAILED`.
2. `expiresOn` (Asia/Ho_Chi_Minh, ≤ +10 năm) → 400 `VALIDATION_FAILED`, `fieldErrors[0].field = "expiresOn"`.
3. Sinh viên tồn tại → 404 `STUDENT_NOT_FOUND`.
4. Hồ sơ mã hoá được (§6) → 422 `CARD_PROFILE_NOT_ENCODABLE`.
5. Phiên tồn tại và thuộc ADMIN này → 404 `CARD_SESSION_NOT_FOUND`.
6. Sinh viên chưa có thẻ hiện hành → 409 `STUDENT_ALREADY_HAS_CARD`.
7. GET_STATUS = BLANK → 409 `CARD_NOT_BLANK`.

Sau đó Backend ghi `cards` (PENDING, CardID mới) và `card_operations` (PREPARED), rồi chạy **một** exclusive unit PC/SC:

- GET_STATUS (vẫn BLANK);
- commit `IN_FLIGHT`;
- ISSUE_CARD;
- GET_STATUS đọc lại.

Không SELECT lại trong unit này.

### 1.3 Response thành công

`201 Created` ở lần đầu, `200 OK` khi replay cùng key. Header `Cache-Control: no-store`. **Không có PIN/PUK.**

```json
{
  "data": {
    "operationId": 122,
    "operationStatus": "SUCCEEDED",
    "cardId": 229,
    "cardUid": "A1B2C3D4E5F60718",
    "studentId": 14,
    "issuanceStatus": "ISSUED",
    "managementStatus": "ACTIVE",
    "expiresOn": "2030-12-31",
    "issuedAt": "2026-12-03T10:17:30.237Z",
    "replayed": false,
    "chip": { "appletState": "ACTIVE", "pinTriesLeft": 3, "pukTriesLeft": 5, "readAt": "2026-12-03T10:17:30.237Z" }
  }
}
```

| Field | Kiểu | Ý nghĩa |
|---|---|---|
| `operationId` | long | `card_operations.id` |
| `operationStatus` | enum | `SUCCEEDED` (ISSUE trả 9000) hoặc `RECONCILED` (xác minh lại bằng GET_STATUS) |
| `cardId` | long | `cards.id` |
| `cardUid` | string 16 hex hoa | CardID Backend đã sinh và ghi lên chip |
| `studentId` | long | |
| `issuanceStatus` | enum | `ISSUED` |
| `managementStatus` | enum | `ACTIVE` |
| `expiresOn` | date | |
| `issuedAt` | ISO-8601 UTC | |
| `replayed` | bool | `true` khi kết quả lấy từ journal; không có APDU nào được gửi |
| `chip` | object \| null | GET_STATUS đọc lại trong cùng unit. `null` khi replay, hoặc khi không đọc lại được (ISSUE vẫn thành công vì đã có 9000) |

### 1.4 Lỗi

| HTTP | code | Journal | Thẻ | Client làm gì |
|---|---|---|---|---|
| 400 | `VALIDATION_FAILED` | không ghi | không gửi | sửa input (`fieldErrors`, không echo PIN/PUK) |
| 400 | `MALFORMED_REQUEST` | không ghi | không gửi | JSON hoặc ngày sai định dạng |
| 403 | `ACCESS_DENIED` | — | — | STUDENT không được phát hành |
| 404 | `STUDENT_NOT_FOUND` / `CARD_SESSION_NOT_FOUND` | không ghi | không gửi | phiên của ADMIN khác cũng trả 404 |
| 422 | `CARD_PROFILE_NOT_ENCODABLE` | không ghi | không gửi | sửa hồ sơ sinh viên (§6) |
| 409 | `STUDENT_ALREADY_HAS_CARD` | không ghi | không gửi | thẻ cũ phải FAILED/REVOKED trước (revoke chưa có API) |
| 409 | `CARD_NOT_BLANK` (không có `details`) | không ghi | không gửi ISSUE | dùng thẻ BLANK khác |
| 409 | `CARD_NOT_BLANK` + `details.operationId` | `FAILED` `NOT_SENT:` | không gửi ISSUE | thẻ đổi trạng thái giữa hai lần kiểm (hiếm); dùng thẻ BLANK, key mới |
| 409 | `CARD_READER_BUSY` | — | — | thử lại sau |
| 409 | `IDEMPOTENCY_KEY_REUSED` | — | — | key đã dùng cho request khác; tạo key mới |
| 409 | `CARD_OPERATION_IN_PROGRESS` | — | — | đợi request đang chạy |
| 502 | `CARD_COMMAND_REJECTED` + `details.sw`, `details.operationId` | `FAILED`, `sw_hex`, `REJECTED:` | thẻ trả SW ≠ 9000, **không áp dụng** | thử lại bằng key mới |
| 409 | `CARD_NOT_BLANK` + `details.sw = "6985"` | `FAILED` `REJECTED:` | thẻ từ chối | thẻ đã được phát hành |
| 502/504/503 | `CARD_COMMUNICATION_FAILED` / `CARD_TIMEOUT` / `CARD_READER_UNAVAILABLE` + `details.operationId` | `FAILED` `NOT_SENT:` | ISSUE **chưa** gửi | mở phiên mới, dùng key mới |
| 502 | `CARD_OPERATION_UNKNOWN` + `details.operationId`, `details.cardId` | `UNKNOWN` | **có thể đã áp dụng** | **không** phát hành lại; reconcile (§2) |
| 422 | `CARD_OPERATION_FAILED` | (replay) | — | dùng key mới |
| 409 | `DATA_CONFLICT` | — | — | hiếm: tranh chấp DB đồng thời |

### 1.5 Idempotency

| Trạng thái operation khi nhận lại cùng key | Phản hồi | APDU |
|---|---|---|
| chưa có | chạy mới | ≤ 1 ISSUE_CARD |
| `SUCCEEDED` / `RECONCILED` | 200, `replayed=true`, `chip=null` | không |
| `FAILED` | 422 `CARD_OPERATION_FAILED` | không |
| `UNKNOWN` | 502 `CARD_OPERATION_UNKNOWN` | không |
| `PREPARED` (request cũ dừng trước khi gửi) | chuyển `FAILED NOT_SENT`, trả 422 | không |
| `IN_FLIGHT` (request cũ dừng sau khi có thể đã gửi) | chuyển `UNKNOWN`, trả 502 | không |
| đang chạy | 409 `CARD_OPERATION_IN_PROGRESS` | không |

Request được coi là cùng nhau khi trùng ADMIN, `studentId` và `expiresOn`. PIN/PUK không so được vì không lưu. **ISSUE_CARD không bao giờ được gửi lại cho cùng một operation.**

**NOT_SENT (M2-D11):** lưu thành `status = FAILED` với `failure_reason` bắt đầu bằng `NOT_SENT:`. Schema không đổi.

**Giới hạn:** trạng thái "đang chạy" theo key nằm trong RAM, nên chỉ đúng với **một instance Backend**. Đây cũng là mô hình hiện tại: một máy gắn một reader.

---

## 2. `POST /api/v1/cards/operations/{operationId}/reconcile` → 200 (ADMIN) — M2-D10

Giải quyết operation `UNKNOWN` (Master Spec §9.3 bước 6) bằng **GET_STATUS** qua một card session của ADMIN. Endpoint chỉ đọc, **không gửi lệnh ghi**.

```json
{ "sessionId": "db90c95e-f24a-4887-9bd6-61b32535ddbe" }
```

| Thẻ đọc được | Kết quả |
|---|---|
| Không BLANK và CardID = CardID của operation | 200, `operationStatus=RECONCILED`, `issuanceStatus=ISSUED`, có `chip` |
| BLANK | 409 `CARD_MISMATCH`, `details.observedState="BLANK"`; operation **vẫn UNKNOWN** |
| CardID khác | 409 `CARD_MISMATCH`, `details.observedState=<trạng thái>`; operation **vẫn UNKNOWN** |
| Operation đã `SUCCEEDED`/`RECONCILED` | 200 như dòng đầu, `chip=null`, không APDU |
| Operation `FAILED` | 422 `CARD_OPERATION_FAILED` |
| Operation `PREPARED`/`IN_FLIGHT` bị bỏ dở | chuyển như §1.5, rồi xử lý tiếp |

**Vì sao thẻ BLANK không giải quyết được UNKNOWN:** mọi thẻ BLANK đều báo CardID `0000000000000000`, nên không chứng minh được đó là thẻ đã nhận lệnh. Vì vậy:
- Backend **không** chuyển operation sang FAILED;
- **không** giải phóng slot của sinh viên;
- **không** gửi ISSUE lần hai.

API không có cờ "xác nhận cùng thẻ". Field `sameCardConfirmed` của DRAFT đã bị bỏ; nếu client vẫn gửi thì bị bỏ qua.

Muốn xử lý một UNKNOWN không thể xác minh, cần quy trình hành chính: thu hồi hoặc huỷ thẻ có audit. Quy trình này **chưa có API** (Master Spec OD-06, §5.5 `/reconciliation/...`).

---

## 3. `POST /api/v1/card-sessions/{sessionId}/verify-pin` → 200 (ADMIN, chủ phiên) — M2-D12

```json
{ "pin": "1234" }
```
```json
{ "data": { "verified": true, "cardUid": "F102030405060708", "appletState": "ACTIVE", "pinTriesLeft": 3,
            "verifiedAt": "2026-12-03T10:20:01.120Z" } }
```

- Chạy trong một exclusive unit: `GET_STATUS` (kiểm đúng thẻ của phiên, đã phát hành, chưa bị khoá) → `VERIFY_PIN` → `GET_STATUS`. **Không SELECT lại**, vì SELECT kết thúc phiên PIN trên chip.
- Không tự retry: mỗi lần gửi VERIFY trừ một lượt thử trên chip.
- Không cần thẻ có dòng trong MySQL `cards`.
- Lỗi:
  - 400 `VALIDATION_FAILED` (không echo PIN);
  - 409 `CARD_NOT_ISSUED`;
  - 422 `CARD_PIN_INCORRECT` + `pinTriesLeft`;
  - 409 `CARD_PIN_BLOCKED` (`pinTriesLeft=0`; VERIFY không được gửi khi thẻ đã ở PIN_BLOCKED);
  - 409 `CARD_DESTROYED`;
  - 409 `CARD_MISMATCH` (thẻ bị thay, phiên bị đóng);
  - 404 `CARD_SESSION_NOT_FOUND`;
  - lỗi transport như §0.2. Khi đó phiên bị đóng; số lượt thử thật phải đọc lại bằng GET_STATUS ở phiên mới.

## 4. `GET /api/v1/card-sessions/{sessionId}/profile` → 200 (ADMIN, chủ phiên)

```json
{ "data": { "cardUid": "F102030405060708", "studentCode": "PCSC-TEST-01", "fullName": "Sinh viên thử",
            "birthDate": "2004-12-03", "classDepartment": "PCSC QA", "expiryDate": "2030-12-31",
            "source": "CHIP", "readAt": "2026-12-03T10:20:40.513Z" } }
```

- Chỉ trả khi VERIFY_PIN đã thành công **trên cùng phiên**. Nếu chưa: 409 `CARD_PIN_NOT_VERIFIED`, **không gửi APDU nào**.
- Chạy trong một exclusive unit: `GET_STATUS` (đúng thẻ) → `GET_INFO` (100 byte). Không SELECT.
- Thẻ trả `6982` (phiên PIN trên chip đã mất): 409 `CARD_PIN_NOT_VERIFIED` và Backend xoá cờ, nên phải VERIFY lại.
- Dữ liệu lấy từ chip, không từ MySQL.
- `birthDate` có thể `null` nếu chip lưu `00000000`. Thẻ do M2 phát hành luôn có ngày sinh (M2-D4); `null` chỉ gặp ở thẻ phát hành ngoài Backend.
- 502 `CARD_RESPONSE_INVALID` nếu sai độ dài hoặc BCD.
- Phiên PIN được giữ cho tới khi: DELETE phiên, idle 2 phút, lỗi transport, thẻ bị thay, hoặc có ISSUE trên phiên đó.
- Header: Spring Security mặc định `Cache-Control: no-cache, no-store, max-age=0, must-revalidate`.

---

## 5. Luồng Android

**Phát hành**
1. Chọn sinh viên. Hồ sơ phải có ngày sinh; họ tên ≤ 48 byte và lớp/khoa ≤ 32 byte UTF-8.
2. Insert Card: `POST /card-sessions` không truyền `cardId`. Kiểm `status.appletState == BLANK`.
3. Sinh viên nhập PIN hai lần; app kiểm khớp.
4. App sinh **PUK 8 chữ số bằng `SecureRandom`** và hiển thị cho thủ thư ghi giữ.
5. Sinh `idempotencyKey = UUID` mới.
6. `POST /cards/issue` với `pin` và `puk`.
7. Nhận 201 → Eject (`DELETE`).

**PUK:** giữ PUK đã sinh **trong RAM của màn hình** cho tới khi có kết quả cuối, để retry gửi đúng body cũ. Không lưu bền, không log, không gửi đi đâu khác.

**Mất phản hồi / timeout HTTP:** gửi lại **cùng body, cùng key, cùng PUK**. Kết quả sẽ là 200 `replayed=true`, hoặc 422/502 theo journal. **Không tạo key mới khi chưa biết kết quả.** Ứng dụng đã biết PUK trước khi gửi, nên mất response không làm mất PUK.

**502 `CARD_OPERATION_UNKNOWN`**
- Khoá nút "Phát hành" cho sinh viên này.
- Mở phiên mới trên **cùng thẻ** rồi gọi `POST /cards/operations/{operationId}/reconcile`:
  - 200 `RECONCILED`: thẻ đã phát hành với PUK đã sinh ở bước 4.
  - 409 `CARD_MISMATCH` (`observedState=BLANK` hoặc thẻ khác): vẫn UNKNOWN. Báo thủ thư, không phát hành lại.

**Đọc thẻ:** Insert → `POST verify-pin` → `GET profile`. Hai bước sau có thể cách nhau tới dưới 2 phút idle.

## 6. Mã hoá dữ liệu lên chip (M2-D4, D-5, D-6)

| Trường | Byte | Quy tắc |
|---|---|---|
| CardID | 8 | Backend sinh `SecureRandom`, khác `00×8`, kiểm trùng DB (M2-D1) |
| PIN | 1 + 6 | độ dài 4–6, ASCII, đệm `00` |
| PUK | 8 | ASCII 8 chữ số, lấy từ request (M2-D2) |
| Policy | 8 | cấu hình server, mặc định `050E07D00000C350` (M2-D6) |
| studentId | 12 | MSSV ASCII in được (`0x21–0x7E`), 1–12 ký tự, đệm `00`. Sai → 422 `studentCode` |
| fullName | 48 | bắt buộc; Unicode **NFC**; ≤ 48 byte UTF-8 sau NFC; không có U+0000. Vi phạm → 422 `fullName`. **Không cắt** (M2-D5) |
| birthDate | 4 | BCD `YYYYMMDD`; **bắt buộc**, từ `1900-01-01` tới hôm nay. Thiếu hoặc sai → 422 `dateOfBirth`. Không bao giờ ghi `00000000` (M2-D4) |
| classDepartment | 32 | tuỳ chọn; NFC, ≤ 32 byte UTF-8, không có U+0000. Vi phạm → 422 `classDepartment`. Không có → toàn `00` |
| expiryDate | 4 | BCD từ `expiresOn` |

Tổng 131 byte; layout từng offset được kiểm trong test. Mọi trường vi phạm được liệt kê cùng lúc trong `fieldErrors`. Ví dụ:

```json
{ "error": { "code": "CARD_PROFILE_NOT_ENCODABLE", "message": "Student data cannot be written to the card",
  "fieldErrors": [
    { "field": "fullName", "message": "must be at most 48 UTF-8 bytes (Unicode NFC), got 63" },
    { "field": "classDepartment", "message": "must be at most 32 UTF-8 bytes (Unicode NFC), got 49" } ] } }
```

## 7. Ma trận quyền (M2-D12)

| Endpoint | ADMIN | STUDENT |
|---|---|---|
| `POST /cards/issue` | Allow (phiên của chính mình) | 403 |
| `POST /cards/operations/{id}/reconcile` | Allow (phiên của chính mình) | 403 |
| `POST /card-sessions`, `GET …/status`, `DELETE …` | Allow; chỉ chủ phiên, người khác nhận 404 | 403 |
| `POST /card-sessions/{id}/verify-pin` | Chỉ chủ phiên | 403 |
| `GET /card-sessions/{id}/profile` | Chỉ chủ phiên | 403 |

## 8. Quyết định đã duyệt

| ID | Quyết định (Project Lead, 2026-12-03) | Triển khai |
|---|---|---|
| M2-D1 | Backend sinh CardID `SecureRandom` 8 byte, kiểm trùng DB | `SecureRandomCardIdGenerator`, `IssueJournal.prepare`, `uq_cards_card_uid` |
| M2-D2 | Sinh viên nhập PIN 4–6 số. Android (ADMIN) sinh PUK 8 số an toàn, thủ thư lưu giữ. PUK gửi trong request; response không có PUK | `IssueCardRequest.puk`, `IssueCardResponse` |
| M2-D3 | Bỏ PukEscrow và replay PUK trong RAM | đã xoá `PukEscrow`, `PukGenerator`, `pukDelivery` |
| M2-D4 | Bắt buộc ngày sinh hợp lệ; không dùng `00000000` | `IssueProfiles` → 422 `dateOfBirth` |
| M2-D5 | Họ tên > 48 byte, lớp/khoa > 32 byte → 422, không cắt; giữ NFC | `IssueProfiles` → 422 + `fieldErrors` |
| M2-D6 | Policy do Backend quản lý, mặc định theo APDU Contract, cấu hình phía server | `app.card.issue.policy.*` |
| M2-D7 | `expiresOn` bắt buộc, kiểm theo Asia/Ho_Chi_Minh, tối đa 10 năm | `app.card.issue.zone`, `max-validity-years` |
| M2-D8 | `idempotencyKey` trong body | `IssueCardRequest` |
| M2-D9 | Giữ HTTP status/ErrorCode hiện hành gồm `CARD_DESTROYED`; không 401/403 cho PIN | `ErrorCode` |
| M2-D10 | Giữ reconcile theo `operationId`. Không xác minh được đúng thẻ thì giữ UNKNOWN, không giải phóng slot, không ISSUE lần hai | `CardIssueService.reconcile` |
| M2-D11 | NOT_SENT = `FAILED` + `NOT_SENT:`; không đổi schema | `CardOperation.failNotSent` |
| M2-D12 | Card session M2 chỉ ADMIN, chỉ chủ phiên | `SecurityConfig`, `CardSessionManager` |
| M2-D13 | Giữ `error.details`, không chứa bí mật | `ApiError.details` |

## 9. Chưa nghiệm thu / blocker

| # | Mục | Trạng thái |
|---|---|---|
| B-1 | REST E2E trên JCIDE thật (issue, verify-pin, profile, reconcile) | **CHƯA CHẠY.** Cần restart Backend DEV với bản này, được giao reader, và một thẻ BLANK |
| B-2 | Backend DEV đang chạy là bản trước M2 | 4 endpoint chưa có trên server đang chạy cho tới khi restart |
| B-3 | Applet: hành vi với DOB/expiry BCD thật, ISSUE với PUK do client sinh | Chỉ test bằng transport giả; Applet đã PASS ISSUE trên JCIDE với payload cùng layout (M1) |
| B-4 | UNKNOWN không xác minh được (thẻ BLANK) | Không có API xử lý (cần revoke/đối soát, OD-06). Operation và slot bị giữ |
| B-5 | HTTPS | Dev dùng HTTP tới `10.0.2.2`. PIN/PUK đi cleartext trong môi trường dev; production phải dùng HTTPS (Master Spec §4.1) |
| B-6 | Một instance | Trạng thái "đang chạy" theo key nằm trong RAM |

## 10. Thay đổi so với DRAFT (`REST_API_CONTRACT_M2_DRAFT.md`)

| # | Chỗ | DRAFT | v1.0 |
|---|---|---|---|
| C-1 | Request issue | không có `puk` | **thêm `puk`** bắt buộc, 8 chữ số (D2) |
| C-2 | Response issue | `puk`, `pukDelivery`, `truncatedFields` | **bỏ cả ba** (D2, D3, D5) |
| C-3 | Hồ sơ quá dài | cắt + `truncatedFields` | **422 `CARD_PROFILE_NOT_ENCODABLE`** + `fieldErrors` (D5) |
| C-4 | DOB rỗng | ghi `00000000` | **422** `dateOfBirth`; DOB phải nằm trong `1900-01-01`…hôm nay (D4) |
| C-5 | `expiresOn` | "sau hôm nay (UTC)", hai lớp kiểm khác múi giờ | một lớp kiểm theo **Asia/Ho_Chi_Minh**, lỗi có `fieldErrors.expiresOn` (D7) |
| C-6 | Policy | cố định trong code | cấu hình server `app.card.issue.policy.*`, mặc định giữ nguyên (D6) |
| C-7 | Reconcile request | `sessionId`, `sameCardConfirmed` | chỉ `sessionId` (D10) |
| C-8 | Reconcile thẻ BLANK | 409 cần xác nhận, sau đó FAILED `NOT_APPLIED` | **409 `CARD_MISMATCH`, giữ UNKNOWN** (D10) |
| C-9 | ErrorCode | có `RECONCILIATION_CONFIRMATION_REQUIRED` | **xoá** |
| C-10 | `failureReason` | `NOT_SENT:`, `REJECTED:`, `NOT_APPLIED:` | chỉ `NOT_SENT:`, `REJECTED:` |
| C-11 | `details` | — | thêm `observedState` (reconcile `CARD_MISMATCH`) |
| C-12 | Cấu hình | `puk-replay-window: 10m` | bỏ; thêm `zone`, `policy` |
| C-13 | Phân quyền, verify-pin, profile, idempotency, journal, UNKNOWN | — | **không đổi** |
