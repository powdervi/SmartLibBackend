# Smart Library — REST API Contract M2 (DRAFT)

> **⚠ SUPERSEDED (2026-12-03)** bởi `REST_API_CONTRACT_M2_APPROVED.md` (M2 v1.0, APPROVED / FROZEN). File này giữ nguyên làm **lịch sử**, không dùng để code. Thay đổi DRAFT → v1.0: §10 của bản APPROVED.

> **Trạng thái:** **DRAFT — đã triển khai trong code Backend, CHƯA được Project Lead duyệt, CHƯA chạy REST E2E thật trên JCIDE.**
> Ngày 2026-12-03. Bổ sung cho `REST_API_CONTRACT_CURRENT.md` (envelope, xác thực, lỗi chung giữ nguyên).
> Nguồn: Master Spec v1.0 §3.2, §4.2, §5.3, §6.4–6.5, §9.2–9.3; APDU Contract v1.0 §1–4; báo cáo Applet `M1_APPLET_JCIDE_ISSUE_RESULT.md`.
> Mọi mục gắn **[CHƯA DUYỆT]** là đề xuất của Backend, cần Project Lead chốt (bảng §8).

## 0. Thay đổi chung

### 0.1 `error.details` (mới, tương thích ngược)

`ApiError` có thêm object `details` (bỏ qua khi rỗng). Chỉ chứa giá trị máy đọc, **không bao giờ** chứa PIN/PUK/APDU. **[CHƯA DUYỆT]**

```json
{ "error": { "code": "CARD_PIN_INCORRECT", "message": "Incorrect PIN", "requestId": "…",
             "details": { "pinTriesLeft": 2 } } }
```

| Key | Kiểu | Có trong |
|---|---|---|
| `pinTriesLeft` | int | `CARD_PIN_INCORRECT`, `CARD_PIN_BLOCKED` |
| `operationId` | long | mọi lỗi của ISSUE sau khi đã ghi journal; `CARD_OPERATION_*`; `RECONCILIATION_CONFIRMATION_REQUIRED` |
| `cardId` | long | `CARD_OPERATION_UNKNOWN` |
| `sw` | string 4 hex | `CARD_COMMAND_REJECTED` / `CARD_NOT_BLANK` (thẻ từ chối ISSUE), `CARD_OPERATION_FAILED` |
| `failureReason` | string | `CARD_OPERATION_FAILED` (`NOT_SENT: …`, `REJECTED: …`, `NOT_APPLIED: …`) |

### 0.2 ErrorCode mới

| HTTP | code | Ý nghĩa |
|---|---|---|
| 409 | `STUDENT_ALREADY_HAS_CARD` | Sinh viên đã có thẻ hiện hành (`PENDING`/`ISSUED`/`UNKNOWN`, `management=ACTIVE`) |
| 409 | `CARD_NOT_BLANK` | Thẻ trong reader không BLANK (GET_STATUS), hoặc thẻ trả `6985` cho ISSUE |
| 422 | `CARD_PROFILE_NOT_ENCODABLE` | Dữ liệu sinh viên không ghi được lên chip (MSSV không phải ASCII 1–12, tên rỗng, có ký tự NUL) |
| 409 | `IDEMPOTENCY_KEY_REUSED` | Cùng `idempotencyKey` nhưng khác sinh viên / ngày hết hạn / ADMIN |
| 404 | `CARD_OPERATION_NOT_FOUND` | `operationId` không tồn tại hoặc không phải ISSUE_CARD |
| 409 | `CARD_OPERATION_IN_PROGRESS` | Request khác cùng key/operation đang chạy |
| 422 | `CARD_OPERATION_FAILED` | Replay một operation đã FAILED (chắc chắn **không** áp dụng lên thẻ) → dùng key mới |
| 502 | `CARD_OPERATION_UNKNOWN` | Lệnh ghi có thể đã tới thẻ nhưng không có SW → **không gửi lại**, phải reconcile |
| 409 | `RECONCILIATION_CONFIRMATION_REQUIRED` | Reconcile thấy thẻ BLANK nhưng chưa xác nhận đúng thẻ vật lý |
| 409 | `CARD_NOT_ISSUED` | VERIFY_PIN trên thẻ BLANK |
| 422 | `CARD_PIN_INCORRECT` | Thẻ trả `63Cx`; `details.pinTriesLeft = x` |
| 409 | `CARD_PIN_BLOCKED` | Thẻ `PIN_BLOCKED` hoặc trả `6983`; cần UNBLOCK bằng PUK (chưa có API) |
| 409 | `CARD_DESTROYED` | Thẻ `DESTROYED` (PUK sai 5 lần) |
| 409 | `CARD_PIN_NOT_VERIFIED` | Đọc dữ liệu bảo vệ khi phiên chưa VERIFY_PIN, hoặc thẻ trả `6982` (phiên PIN trên chip đã mất) |

Không dùng 401/403 cho lỗi PIN, để Android không nhầm với lỗi HTTP Basic/quyền. **[CHƯA DUYỆT]**

Mã đọc thẻ cũ vẫn áp dụng: `CARD_SESSION_NOT_FOUND` 404, `CARD_READER_BUSY` 409, `CARD_MISMATCH` 409, `CARD_COMMUNICATION_FAILED` 502, `CARD_TIMEOUT` 504, `CARD_COMMAND_REJECTED` 502, `CARD_RESPONSE_INVALID` 502, `CARD_READER_UNAVAILABLE` 503.

---

## 1. `POST /api/v1/cards/issue` → 201 / 200 (ADMIN)

Phát hành thẻ thật (ISSUE_CARD, INS 01, 131 byte) lên thẻ **BLANK** trong card session của chính ADMIN đó. Không có "issue chỉ trong DB".

### 1.1 Request

```json
{
  "idempotencyKey": "6f1c2a9e-issue-SV0001-01",
  "sessionId": "34a17562-ce9f-4c8a-8140-7785a9de0614",
  "studentId": 14,
  "pin": "1234",
  "expiresOn": "2030-12-31"
}
```

| Field | Ràng buộc | Ghi chú |
|---|---|---|
| `idempotencyKey` | bắt buộc, `^[A-Za-z0-9._:-]{8,80}$` | Client sinh **một lần cho mỗi lần bấm "Phát hành"** (vd UUID) và **dùng lại y nguyên khi retry** sau lỗi mạng. Body, không phải header (D-6) |
| `sessionId` | bắt buộc, ≤ 64 | Phiên mở bằng `POST /card-sessions` (không truyền `cardId`) trên thẻ BLANK, do chính ADMIN này mở |
| `studentId` | bắt buộc, > 0 | Hồ sơ lấy từ MySQL (MSSV, họ tên, ngày sinh, lớp/khoa) |
| `pin` | bắt buộc, 4–6 chữ số ASCII | PIN ban đầu do **sinh viên nhập** (D-2). Không lưu, không log, không trả lại |
| `expiresOn` | bắt buộc, `YYYY-MM-DD`, sau hôm nay (UTC), tối đa +10 năm | Ghi BCD vào profile; lưu `cards.expires_on` **[CHƯA DUYỆT]** |

**Không có trong request (khác ví dụ Master Spec §6.5):**
- `cardUid`: Backend sinh (D-1, §4).
- `initialPuk`: Backend sinh (D-2, §5).
- `policy`: dùng policy mặc định cố định `05 0E 07D0 0000C350` (5 cuốn, 14 ngày, 2.000đ/ngày, nợ tối đa 50.000đ). **[CHƯA DUYỆT]**

### 1.2 Response thành công

`201 Created` lần đầu; `200 OK` khi replay cùng key. Header `Cache-Control: no-store`.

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
    "puk": "41841820",
    "pukDelivery": "FIRST",
    "truncatedFields": [],
    "replayed": false,
    "chip": { "appletState": "ACTIVE", "pinTriesLeft": 3, "pukTriesLeft": 5, "readAt": "2026-12-03T10:17:30.237Z" }
  }
}
```

| Field | Ý nghĩa |
|---|---|
| `operationStatus` | `SUCCEEDED` (ISSUE trả 9000) hoặc `RECONCILED` (xác minh lại bằng GET_STATUS) |
| `puk` | 8 chữ số. **Android phải hiển thị ngay cho sinh viên ghi lại, không lưu, không log, không gửi đi đâu khác.** `null` khi không còn |
| `pukDelivery` | `FIRST` lần đầu · `REPLAY` trả lại trong cửa sổ replay · `UNAVAILABLE` thẻ có PUK nhưng Backend không còn giữ · `NONE` thẻ không được phát hành |
| `truncatedFields` | `fullName` (>48 byte UTF-8) và/hoặc `classDepartment` (>32 byte) đã bị cắt khi ghi lên chip. Chỉ có ở lần đầu |
| `replayed` | `true` khi kết quả lấy từ journal, không có APDU nào được gửi |
| `chip` | GET_STATUS đọc lại ngay sau ISSUE trong cùng exclusive unit; `null` nếu không đọc lại được (ISSUE vẫn thành công vì đã có 9000) |

### 1.3 Lỗi

| HTTP | code | Journal | Thẻ | Client làm gì |
|---|---|---|---|---|
| 400 | `VALIDATION_FAILED` | không ghi | không gửi | sửa input; `fieldErrors` **không** chứa giá trị PIN |
| 403 | `ACCESS_DENIED` | — | — | STUDENT không được phát hành |
| 404 | `STUDENT_NOT_FOUND` / `CARD_SESSION_NOT_FOUND` | không ghi | không gửi | phiên của ADMIN khác cũng trả 404 |
| 409 | `STUDENT_ALREADY_HAS_CARD` | không ghi | không gửi | thẻ cũ phải FAILED/REVOKED trước (revoke chưa có API) |
| 409 | `CARD_NOT_BLANK` | không ghi (GET_STATUS ≠ BLANK) | không gửi ISSUE | dùng thẻ BLANK khác |
| 422 | `CARD_PROFILE_NOT_ENCODABLE` | không ghi | không gửi | sửa hồ sơ sinh viên |
| 409 | `CARD_READER_BUSY` | — | — | thử lại sau |
| 409 | `IDEMPOTENCY_KEY_REUSED` | — | — | key đã dùng cho request khác → tạo key mới |
| 409 | `CARD_OPERATION_IN_PROGRESS` | — | — | đợi request đang chạy |
| 502 | `CARD_COMMAND_REJECTED` (`details.sw`) | `FAILED`, `sw_hex`, `REJECTED:` | thẻ trả SW ≠ 9000, **không áp dụng** | key mới mới được thử lại |
| 409 | `CARD_NOT_BLANK` (`details.sw = 6985`) | `FAILED` | thẻ từ chối | thẻ đã phát hành |
| 502/504/503 | `CARD_COMMUNICATION_FAILED` / `CARD_TIMEOUT` / `CARD_READER_UNAVAILABLE` + `details.operationId` | `FAILED`, `NOT_SENT:` | ISSUE **chưa** được gửi | mở phiên mới, key mới |
| 502 | `CARD_OPERATION_UNKNOWN` (`details.operationId`, `details.cardId`) | `UNKNOWN` | **có thể đã áp dụng** | **không** phát hành lại; reconcile (§2) |
| 422 | `CARD_OPERATION_FAILED` | (replay) | — | key mới |
| 409 | `DATA_CONFLICT` | — | — | hiếm: tranh chấp DB đồng thời |

### 1.4 Idempotency

| Trạng thái operation khi nhận lại cùng key | Phản hồi | APDU |
|---|---|---|
| chưa có | chạy mới | ≤ 1 ISSUE_CARD |
| `SUCCEEDED` / `RECONCILED` | 200, `replayed=true`, PUK nếu còn trong cửa sổ (`REPLAY`) | không |
| `FAILED` | 422 `CARD_OPERATION_FAILED` | không |
| `UNKNOWN` | 502 `CARD_OPERATION_UNKNOWN` | không |
| `PREPARED` (request cũ chết trước khi gửi) | chuyển `FAILED NOT_SENT` → 422 | không |
| `IN_FLIGHT` (request cũ chết sau khi có thể đã gửi) | chuyển `UNKNOWN` → 502 | không |
| đang chạy | 409 `CARD_OPERATION_IN_PROGRESS` | không |

So khớp request: cùng ADMIN, `studentId`, `expiresOn`. PIN không so được (không lưu). **ISSUE_CARD không bao giờ được gửi lại cho cùng một operation.**

---

## 2. `POST /api/v1/cards/operations/{operationId}/reconcile` → 200 (ADMIN) **[CHƯA DUYỆT — endpoint mới ngoài Master Spec §5.3]**

Giải quyết operation `UNKNOWN` (Master Spec §9.3 bước 6) bằng **GET_STATUS** qua một card session mới. Không gửi lệnh ghi.

```json
{ "sessionId": "db90c95e-f24a-4887-9bd6-61b32535ddbe", "sameCardConfirmed": false }
```

| Thẻ đọc được | Kết quả |
|---|---|
| ACTIVE/PIN_BLOCKED/DESTROYED, CardID = CardID của operation | 200, `operationStatus=RECONCILED`, `issuanceStatus=ISSUED`, PUK nếu còn (`REPLAY`) hoặc `UNAVAILABLE` |
| BLANK, `sameCardConfirmed` ≠ true | 409 `RECONCILIATION_CONFIRMATION_REQUIRED` (vẫn UNKNOWN) |
| BLANK, `sameCardConfirmed=true` | 200, `operationStatus=FAILED`, `issuanceStatus=FAILED`, `pukDelivery=NONE` (`NOT_APPLIED`) |
| CardID khác | 409 `CARD_MISMATCH` (vẫn UNKNOWN) |
| Operation đã SUCCEEDED/RECONCILED | 200 như trên, không APDU |
| Operation FAILED | 422 `CARD_OPERATION_FAILED` |

Mọi thẻ BLANK đều báo CardID `0000000000000000`, nên Backend không phân biệt được hai thẻ BLANK. Vì vậy ADMIN phải xác nhận đây đúng là thẻ vật lý đã dùng.

---

## 3. `POST /api/v1/card-sessions/{sessionId}/verify-pin` → 200 (ADMIN, chủ phiên)

```json
{ "pin": "1234" }
```
```json
{ "data": { "verified": true, "cardUid": "F102030405060708", "appletState": "ACTIVE", "pinTriesLeft": 3,
            "verifiedAt": "2026-12-03T10:20:01.120Z" } }
```

- Một exclusive unit: `GET_STATUS` (đúng thẻ của phiên? đã phát hành? bị khoá?) → `VERIFY_PIN` → `GET_STATUS`. **Không SELECT lại** (SELECT kết thúc phiên PIN).
- Không tự retry: mỗi lần gửi trừ một lượt thử trên chip.
- Lỗi: 400 `VALIDATION_FAILED` (không echo PIN) · 409 `CARD_NOT_ISSUED` · 422 `CARD_PIN_INCORRECT` + `pinTriesLeft` · 409 `CARD_PIN_BLOCKED` (`pinTriesLeft=0`, VERIFY không được gửi khi thẻ đã PIN_BLOCKED) · 409 `CARD_DESTROYED` · 409 `CARD_MISMATCH` (thẻ bị thay, phiên bị đóng) · 404 `CARD_SESSION_NOT_FOUND` · lỗi transport như §0.2 (phiên bị đóng; số lượt thử thật phải đọc lại bằng GET_STATUS ở phiên mới).

## 4. `GET /api/v1/card-sessions/{sessionId}/profile` → 200 (ADMIN, chủ phiên)

```json
{ "data": { "cardUid": "F102030405060708", "studentCode": "PCSC-TEST-01", "fullName": "Sinh viên thử",
            "birthDate": null, "classDepartment": "PCSC QA", "expiryDate": "2030-12-31",
            "source": "CHIP", "readAt": "2026-12-03T10:20:40.513Z" } }
```

- Chỉ khi VERIFY_PIN đã thành công **trên cùng phiên**. Nếu chưa: 409 `CARD_PIN_NOT_VERIFIED`, **không gửi APDU bảo vệ nào**.
- Một exclusive unit: `GET_STATUS` (đúng thẻ) → `GET_INFO` (100 byte). Không SELECT.
- Thẻ trả `6982` (phiên PIN trên chip đã mất, vd chương trình khác SELECT applet): 409 `CARD_PIN_NOT_VERIFIED`, Backend xoá cờ → phải VERIFY lại.
- `birthDate=null` khi chip lưu `00000000`. Dữ liệu từ chip, không từ MySQL. 502 `CARD_RESPONSE_INVALID` nếu sai độ dài/BCD.
- Phiên PIN giữ qua thời gian chờ (đã kiểm trên JCIDE với cùng handle, 10 s) cho tới: DELETE phiên, idle 2 phút, lỗi transport, thẻ bị thay, ISSUE trên phiên đó.

---

## 5. Luồng Android đề xuất

**Phát hành:** chọn sinh viên → Insert Card (`POST /card-sessions`, không `cardId`) → kiểm `status.appletState == BLANK` → sinh viên nhập PIN 2 lần (khớp phía app) → `idempotencyKey = UUID` mới → `POST /cards/issue` → 201: hiển thị PUK một lần, yêu cầu xác nhận đã ghi → Eject (`DELETE`).

**Mất phản hồi / timeout HTTP:** gửi lại **cùng body, cùng key**. Nhận 200 `replayed=true` (PUK `REPLAY` nếu ≤ 10 phút), hoặc 422/502 theo journal. **Không tạo key mới khi chưa biết kết quả.**

**502 `CARD_OPERATION_UNKNOWN`:** không cho bấm "Phát hành" lại. Mở phiên mới trên cùng thẻ → `POST /cards/operations/{operationId}/reconcile`. Nếu 409 `RECONCILIATION_CONFIRMATION_REQUIRED`: hỏi ADMIN "đây có đúng là thẻ vừa phát hành?" rồi gửi `sameCardConfirmed=true`.

**Đọc thẻ:** Insert → `POST verify-pin` → `GET profile` (có thể cách nhau 30–90 giây, dưới 2 phút idle).

## 6. Mã hoá dữ liệu lên chip (đã triển khai)

| Trường | Byte | Quy tắc |
|---|---|---|
| CardID | 8 | Backend sinh (§4 của báo cáo M2) |
| PIN | 1 + 6 | độ dài 4–6, ASCII, đệm `00` |
| PUK | 8 | ASCII 8 chữ số, Backend sinh |
| Policy | 8 | mặc định `050E07D00000C350` |
| studentId | 12 | MSSV ASCII in được 1–12 ký tự, đệm `00`; sai → 422, không bao giờ cắt |
| fullName | 48 | Unicode NFC → cắt theo byte UTF-8 ở ranh giới ký tự → `truncatedFields`; NUL → 422 |
| birthDate | 4 | BCD `YYYYMMDD`; không có → `00000000` (D-3) **[CHƯA DUYỆT]** |
| classDepartment | 32 | như fullName; không có → toàn `00` |
| expiryDate | 4 | BCD từ `expiresOn` |

Tổng 131 byte, đã kiểm layout từng offset trong test.

## 7. Ma trận quyền (bổ sung)

| Endpoint | ADMIN | STUDENT |
|---|---|---|
| `POST /cards/issue` | Allow | 403 |
| `POST /cards/operations/{id}/reconcile` | Allow | 403 |
| `POST /card-sessions/{id}/verify-pin` | Chỉ chủ phiên (người khác 404) | 403 |
| `GET /card-sessions/{id}/profile` | Chỉ chủ phiên | 403 |

STUDENT tự đọc thẻ của mình qua card session: **chưa hỗ trợ** (Master Spec §5.6 cho phép "own card + session") **[CHƯA DUYỆT]**.

## 8. Quyết định cần Project Lead duyệt

| ID | Quyết định Backend đã triển khai | Phương án khác |
|---|---|---|
| M2-D1 (D-1) | CardID = 8 byte `SecureRandom`, loại `00×8`, kiểm `uq_cards_card_uid` (5 lần) | Prefix cố định / tuần tự |
| M2-D2 (D-2) | Sinh viên nhập PIN; Backend sinh PUK 8 số, trả trong response, **không lưu MySQL** | Admin nhập PUK; in phiếu |
| M2-D3 | PUK giữ **trong RAM** 10 phút (`app.card.issue.puk-replay-window`) để trả lại khi retry cùng key / reconcile, chỉ cho ADMIN đã phát hành | `0` = đúng một lần (mất response = mất PUK) |
| M2-D4 (D-3) | Ngày sinh rỗng → `00000000` | Bắt buộc ngày sinh trước khi phát hành |
| M2-D5 | NFC + cắt theo byte, báo `truncatedFields`; không chặn | Chặn 422 khi quá dài |
| M2-D6 | Policy cố định mặc định, client không gửi | Cho phép `policy` trong request |
| M2-D7 | `expiresOn` bắt buộc, (hôm nay UTC, +10 năm] | Mặc định theo khoá học |
| M2-D8 (D-6) | `idempotencyKey` trong body, 8–80 ký tự | Header `X-Idempotency-Key` |
| M2-D9 | UNKNOWN → 502; replay FAILED → 422; lỗi PIN 409/422, không dùng 401/403 | Mã khác |
| M2-D10 | Endpoint reconcile + `sameCardConfirmed` | Đối soát thủ công trong DB |
| M2-D11 | `NOT_SENT` lưu là `FAILED` + `failure_reason` `NOT_SENT:` (không đổi schema) | Thêm enum (đổi schema) |
| M2-D12 | Card session vẫn chỉ ADMIN | Mở cho STUDENT với thẻ của mình |
| M2-D13 | `error.details` trong envelope | Chỉ dùng `message` |
