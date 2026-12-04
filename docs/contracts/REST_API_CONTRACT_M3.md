# REST API Contract — M3 (card session: CHANGE_PIN, UNBLOCK, SET_INFO, SET_PHOTO, GET_PHOTO)

> **Phiên bản:** M3 v1.0 (Backend công bố), 2026-12-04. **Trạng thái:** chờ Project Lead review.
> **Bổ sung, không thay thế** `REST_API_CONTRACT_M2_APPROVED.md` (v1.0 FROZEN). Mọi endpoint, DTO và mã lỗi của M2 giữ nguyên.
> **APDU:** APDU Contract v1.0, không thay đổi. Endpoint theo Master Spec §5 (P1 card-session).

## 0. Quy ước chung

- **Base:** `/api/v1`. HTTP Basic.
- **Quyền:** tất cả `/card-sessions/**` chỉ dành cho **ADMIN**; STUDENT nhận 403. Chỉ ADMIN đã **mở** session mới dùng được session đó; người khác nhận 404 `CARD_SESSION_NOT_FOUND` và không có APDU nào được gửi.
- **Envelope JSON:** thành công `{"data": …}`, thất bại `{"error":{"code","message","requestId","details"?,"fieldErrors"?}}`. Mã HTTP luôn phản ánh kết quả. **Ngoại lệ:** `GET …/photo` thành công trả **bytes JPEG**, không có envelope (§5).
- **Một request = một exclusive unit PC/SC** trên session đang mở. Không SELECT lại, không giữ reader giữa các request. Mỗi request bắt đầu bằng GET_STATUS: thẻ khác thì trả 409 `CARD_MISMATCH` và session bị đóng.
- **Đối chiếu MySQL:**
  - lệnh **ghi** (CHANGE_PIN, UNBLOCK, SET_INFO, SET_PHOTO) yêu cầu CardID trên chip là dòng `cards` **ISSUED + ACTIVE**, nếu không thì 409 `CARD_NOT_REGISTERED` / `CARD_NOT_ACTIVE`;
  - GET_PHOTO chỉ yêu cầu CardID có trong `cards`.
- **Phiên PIN:** SET_INFO, SET_PHOTO và GET_PHOTO cần `verify-pin` thành công trước, trên **cùng session**. Nếu chưa có, trả 409 `CARD_PIN_NOT_VERIFIED` và không gửi lệnh bảo vệ nào. Nếu thẻ trả 6982, Backend xoá cờ verified và trả cùng mã lỗi này.
- **Journal:** mỗi lệnh ghi M3 tạo **một** dòng `card_operations` (`UNBLOCK` / `SET_INFO` / `SET_PHOTO`). Trạng thái IN_FLIGHT được commit trước APDU ghi đầu tiên, sau đó chuyển thành `SUCCEEDED`, `FAILED` hoặc `UNKNOWN`. `details.operationId` được trả kèm lỗi ghi. Journal không chứa PIN, PUK, hồ sơ hay ảnh.
- **Không retry:** Backend không bao giờ tự gửi lại lệnh ghi. Android cũng **không được** tự gửi lại POST/PATCH/PUT sau timeout hay 502.
- **Bí mật:** PIN và PUK chỉ nằm trong `char[]`, bị xoá sau khi dùng. Không log, không lưu, không trả về; `toString()` che giá trị.

## 1. `POST /card-sessions/{sessionId}/change-pin` (M3-PIN, đã demo)

Giữ nguyên như `M3_BACKEND_CHANGE_PIN_RESULT.md` §1:
- request `{"oldPin","newPin"}`;
- response `{changed, cardUid, cardId, appletState, pinTriesLeft, pinVerified, changedAt}`;
- lỗi riêng `CARD_PIN_CHANGE_UNKNOWN`.

CHANGE_PIN **không** ghi journal (giữ đúng bản đã demo).

## 2. `POST /card-sessions/{sessionId}/unblock` (INS 2C)

**Request:** `{"puk":"12345678","newPin":"5678"}`. `puk` đúng 8 chữ số, `newPin` 4–6 chữ số; cả hai bắt buộc. Sai định dạng trả 400 `VALIDATION_FAILED` (`fieldErrors[].field` = `puk`/`newPin`) và không có APDU.

**Không cần PIN cũ, không cần verify trước.** Cho phép khi chip ở trạng thái **ACTIVE** hoặc **PIN_BLOCKED**.

**Luồng:** GET_STATUS → kiểm tra MySQL → journal IN_FLIGHT → `80 2C 00 00 Lc [PUK8][newLen][newPin]` (một lần) → GET_STATUS đọc lại.

**200**
```json
{"data":{"unblocked":true,"operationId":41,"cardUid":"82335DBD1E26390E","cardId":2,
         "appletState":"ACTIVE","pinTriesLeft":3,"pukTriesLeft":5,"pinVerified":false,
         "unblockedAt":"2026-12-05T02:00:00Z"}}
```
- Thẻ **kết thúc phiên PIN** sau UNBLOCK, nên luôn có `pinVerified=false`. Gọi `verify-pin` bằng **PIN mới** trước khi đọc hay ghi hồ sơ/ảnh.
- `appletState`, `pinTriesLeft`, `pukTriesLeft` lấy từ GET_STATUS đọc lại; vắng mặt nếu bước đọc lại lỗi.
- Bộ đệm chip trong `cards` (`applet_state`, tries, `last_synced_at`) được cập nhật.

| HTTP | `error.code` | Khi nào | UNBLOCK đã gửi |
|---|---|---|---|
| 422 | **`CARD_PUK_INCORRECT`** `details.pukTriesLeft`, `operationId` | 63Cx: PUK sai, **mất 1 lượt PUK**. Journal FAILED | có |
| 409 | `CARD_DESTROYED` `details.pukTriesLeft=0` | thẻ đã huỷ (không gửi), hoặc 6983: **lần sai PUK cuối cùng vừa huỷ thẻ** | tuỳ trường hợp |
| 409 | `CARD_NOT_ISSUED` | BLANK (không gửi) hoặc 6985 | tuỳ trường hợp |
| 409 | `CARD_NOT_REGISTERED` / `CARD_NOT_ACTIVE` / `CARD_MISMATCH` | xem §0 | không |
| 502 | `CARD_COMMAND_REJECTED` `details.sw`, `operationId` | SW khác, ví dụ 6A80/6700. PIN không đổi | có |
| 502 | **`CARD_WRITE_UNKNOWN`** `details.operation="UNBLOCK"`, `outcome="UNKNOWN"`, `operationId`, `cardUid`, `cardId` | đã gửi, không có SW. Session đóng. Journal UNKNOWN | có |
| 4xx/5xx | `CARD_NOT_PRESENT`, `CARD_TIMEOUT`, `CARD_COMMUNICATION_FAILED`, … (+ `details.applied=false` nếu chính UNBLOCK báo NOT_SENT) | mất kết nối **trước khi** UNBLOCK đi. Journal FAILED `NOT_SENT` | không |

## 3. `PATCH /card-sessions/{sessionId}/profile` (INS 31, SET_INFO)

**Cần verify-pin trước.** Chỉ những field **có mặt** mới thay đổi; field vắng hoặc `null` giữ giá trị đang có trên chip. Không đổi được MSSV, CardID hay hạn thẻ: SET_INFO chỉ ghi byte 12..95 của hồ sơ.

**Request** (cần ít nhất một field):
```json
{"fullName":"Nguyễn Văn Mới","dateOfBirth":"2004-05-25","classDepartment":"CNTT-K66"}
```

| Field | Quy tắc (kiểm tra **trước mọi APDU**; đo sau Unicode NFC và strip) |
|---|---|
| `fullName` | 1..**48 byte UTF-8**, không chứa NUL. Rỗng hoặc toàn khoảng trắng: lỗi |
| `dateOfBirth` | `YYYY-MM-DD`, trong khoảng 1900-01-01 .. hôm nay (Asia/Ho_Chi_Minh) |
| `classDepartment` | 0..**32 byte UTF-8**, không chứa NUL. Chuỗi `""` nghĩa là xoá |

Lỗi trả `{}` → 400 `VALIDATION_FAILED` (field `profile`). Quá giới hạn byte, ngày sai hoặc tên rỗng → **422 `CARD_PROFILE_NOT_ENCODABLE`** kèm `fieldErrors`. **Không cắt bớt.** Android nên đếm **byte UTF-8**, không đếm ký tự: chữ "Ư" chiếm 2 byte, "ễ" chiếm 3 byte.

**Luồng:**
1. GET_STATUS → MySQL → **GET_INFO** (giá trị hiện tại) → gộp với các field gửi lên.
2. Journal IN_FLIGHT → `80 31 00 00 54 [name48][dobBCD4][class32]` (một lần).
3. **GET_INFO đọc lại** phải trùng với hồ sơ đã gộp.
4. Trong **một transaction MySQL**: journal SUCCEEDED + cập nhật `students` (chỉ các field đã đổi). Không đụng `student_code` hay `avatar_url`.

**200**
```json
{"data":{"updated":true,"operationId":42,"cardId":2,"verified":true,"mysqlSynced":true,
         "profile":{"cardUid":"82335DBD1E26390E","studentCode":"M2DEMO02","fullName":"Nguyễn Văn Mới",
                    "birthDate":"2004-05-25","classDepartment":"CNTT-K66","expiryDate":"2030-12-04",
                    "source":"CHIP","readAt":"…"}}}
```
- `verified=false`: thẻ đã trả 9000 nhưng bước đọc lại lỗi. Khi đó `profile` là dữ liệu đã ghi, không phải dữ liệu đọc lại.
- `mysqlSynced=false`: chip đã đổi nhưng cập nhật MySQL lỗi. Backend log ERROR; ADMIN sửa sinh viên qua `PATCH /students/{id}`.
- Phiên PIN được giữ nguyên.

| HTTP | `error.code` | Khi nào | Chip | MySQL |
|---|---|---|---|---|
| 409 | `CARD_PIN_NOT_VERIFIED` | chưa verify (không có APDU ghi), hoặc SET_INFO trả 6982 (journal FAILED) | không đổi | không đổi |
| 409 | `CARD_NOT_ISSUED` / `CARD_PIN_BLOCKED` / `CARD_DESTROYED` / `CARD_MISMATCH` / `CARD_NOT_REGISTERED` / `CARD_NOT_ACTIVE` | §0 | không đổi | không đổi |
| 422 | `CARD_PROFILE_NOT_ENCODABLE` | xem bảng field; hoặc chip không có ngày sinh mà request không gửi `dateOfBirth` | không đổi | không đổi |
| 502 | `CARD_COMMAND_REJECTED` `details.sw`, `operationId` | SW khác (journal FAILED) | không đổi | không đổi |
| 502 | **`CARD_WRITE_UNKNOWN`** `operation="SET_INFO"` | gửi xong nhưng không có SW. Session đóng. Journal UNKNOWN | **cũ hoặc mới** | không đổi |
| 502 | **`CARD_WRITE_VERIFY_FAILED`** `operationId` | 9000 nhưng GET_INFO đọc lại khác dữ liệu đã ghi. Journal UNKNOWN | chưa rõ | không đổi |

**Đối soát sau `UNKNOWN` hoặc `VERIFY_FAILED`:**
1. Insert lại → `verify-pin` → `GET …/profile`. Hồ sơ đọc từ chip là sự thật.
2. Nếu khác ý muốn, **người dùng quyết định** gửi lại PATCH. SET_INFO là thao tác ghi đè toàn bộ 84 byte, nên gửi lại cùng giá trị là an toàn.
3. MySQL chỉ được cập nhật khi có SUCCEEDED, nên không bao giờ "chạy trước" chip.

## 4. `PUT /card-sessions/{sessionId}/photo` (INS 33, SET_PHOTO)

**Cần verify-pin trước.**
- **Request:** `Content-Type: image/jpeg`, body là **bytes JPEG thô**, 1..**3072 byte**. Phải bắt đầu bằng `FF D8 FF` và kết thúc bằng `FF D9`.
- Android tự nén hoặc giảm kích thước trước khi gửi. Backend **không** nén ảnh.
- Retrofit: `@PUT @Headers("Content-Type: image/jpeg") … @Body RequestBody` (`RequestBody.create(bytes, MediaType.parse("image/jpeg"))`).

**Luồng (một exclusive unit):**
1. GET_STATUS → MySQL → journal IN_FLIGHT.
2. Payload `[len:2 BE][jpeg]` chia thành khối **240 byte**, chỉ số 0..12 đặt ở P1P2. Gửi `80 33 00 ii Lc block` **theo thứ tự**, mỗi khối phải trả 9000.
3. **GET_PHOTO** đọc lại toàn bộ và so từng byte.

Ví dụ: ảnh 3072 B → payload 3074 B → **13 khối**, gồm 12 × 240 và 1 × 194.

**200**
```json
{"data":{"stored":true,"operationId":43,"cardUid":"82335DBD1E26390E","cardId":2,"sizeBytes":3072,
         "blocks":13,"sha256":"<hex của bytes JPEG>","verified":true,"storedAt":"…"}}
```
`verified=false`: mọi khối đều 9000 nhưng bước đọc lại lỗi. Ảnh **đã được ghi**; có thể kiểm tra bằng GET.

> **Quan trọng (theo Applet):** ghi **khối 0** sẽ làm **mất hiệu lực ảnh cũ** ngay. Ảnh chỉ hợp lệ khi khối cuối được ghi xong. Lỗi giữa chừng nghĩa là **thẻ không còn ảnh** (`chipPhoto="NONE"`), phải upload lại từ đầu. Backend **không báo thành công** khi chưa ghi đủ các khối.

| HTTP | `error.code` | Khi nào | Ảnh trên chip |
|---|---|---|---|
| 400 | `MALFORMED_REQUEST` | body rỗng | không đổi |
| 415 | **`UNSUPPORTED_MEDIA_TYPE`** | Content-Type khác `image/jpeg` | không đổi |
| 422 | **`CARD_PHOTO_INVALID`** `details.sizeBytes`, `maxBytes=3072`, `reason` | quá 3072 B, hoặc không phải JPEG (sai marker). Không có APDU. Cũng trả mã này nếu thẻ báo 6A84 | không đổi |
| 409 | `CARD_PIN_NOT_VERIFIED` | chưa verify (không có APDU), hoặc thẻ trả 6982 ở một khối | `chipPhoto` |
| 502 | `CARD_COMMAND_REJECTED` `details.sw`, `block`, `totalBlocks`, `chipPhoto`, `operationId` | một khối bị từ chối (6985/6700/6A86/6A80). Dừng ngay, không gửi khối sau. Journal FAILED | `UNCHANGED` nếu lỗi ở khối 0, **`NONE`** nếu ở khối sau |
| 502 | **`CARD_WRITE_UNKNOWN`** `operation="SET_PHOTO"`, `blocksAcknowledged`, `totalBlocks` | mất phản hồi ở một khối. Session đóng. Journal UNKNOWN | chưa rõ |
| 502 | **`CARD_WRITE_VERIFY_FAILED`** | đọc lại khác dữ liệu đã gửi. Journal UNKNOWN | chưa rõ |
| 4xx/5xx | lỗi transport + `details.chipPhoto` | khối báo NOT_SENT. Journal FAILED `NOT_SENT` | `UNCHANGED`/`NONE` |

**Đối soát:** Insert lại → `verify-pin` → `GET …/photo`. Nhận 404 `CARD_PHOTO_NOT_FOUND` nghĩa là thẻ không có ảnh. Người dùng quyết định upload lại.

## 5. `GET /card-sessions/{sessionId}/photo` (INS 32, GET_PHOTO)

**Cần verify-pin trước.** Chỉ đọc, không ghi journal.
- **Header nên gửi:** `Accept: image/jpeg, application/json`, để lỗi JSON vẫn đọc được.

**Luồng:**
1. GET_STATUS → MySQL (thẻ phải có dòng `cards`).
2. `80 32 00 00 F0` (khối 0): 2 byte đầu là độ dài N, 1..3072.
3. Đọc các khối 1.. cho đến khi đủ `N+2` byte. **Mỗi khối phải đúng kích thước dự kiến.**
4. Ghép lại và bỏ 2 byte độ dài.

**200:** `Content-Type: image/jpeg`, body là bytes JPEG, kèm các header:
- `Content-Length`;
- `Cache-Control: no-store`;
- `X-Card-Uid`;
- `X-Photo-Sha256` (hex SHA-256 của body, Android có thể tự kiểm tra lại);
- `X-Photo-Source: CHIP`.

Đây là ảnh **trên chip**, khác `students.avatar_url` (ảnh UI trong MySQL).

| HTTP | `error.code` | Khi nào |
|---|---|---|
| 404 | **`CARD_PHOTO_NOT_FOUND`** | 6A88: chưa có ảnh, hoặc upload trước đó chưa xong |
| 409 | `CARD_PIN_NOT_VERIFIED` | chưa verify, hoặc thẻ trả 6982 |
| 502 | `CARD_RESPONSE_INVALID` | độ dài ngoài 1..3072, hoặc khối có kích thước sai (bị cắt/thừa) |
| 409 | `CARD_NOT_REGISTERED`, `CARD_MISMATCH`, `CARD_NOT_ISSUED`, `CARD_PIN_BLOCKED`, `CARD_DESTROYED` | §0 |
| 406 | `NOT_ACCEPTABLE` | client chỉ chấp nhận kiểu khác |

## 6. Mã lỗi mới của M3

| Mã | HTTP | Ghi chú |
|---|---|---|
| `CARD_NOT_REGISTERED`, `CARD_NOT_ACTIVE`, `CARD_PIN_CHANGE_UNKNOWN` | 409, 409, 502 | từ M3-PIN |
| `CARD_PUK_INCORRECT` | 422 | `details.pukTriesLeft` |
| `CARD_PHOTO_INVALID` | 422 | `details.sizeBytes/maxBytes/reason` |
| `CARD_PHOTO_NOT_FOUND` | 404 | |
| `CARD_WRITE_UNKNOWN` | 502 | `details.operation/operationId/outcome` (+ tiến độ khối với ảnh) |
| `CARD_WRITE_VERIFY_FAILED` | 502 | 9000 nhưng đọc lại không khớp |
| `UNSUPPORTED_MEDIA_TYPE` | 415 | trước đây Spring trả 500, M3 đã sửa |
| `NOT_ACCEPTABLE` | 406 | trước đây Spring trả 500, M3 đã sửa |

## 7. Ánh xạ REST ↔ APDU

| REST | APDU (APDU Contract v1.0) | PIN | Journal |
|---|---|---|---|
| `POST …/change-pin` | `20` VERIFY(old) → `24` CHANGE_PIN | VERIFY trong request | không |
| `POST …/unblock` | `2C` `[PUK8][len][PIN]` | không | UNBLOCK |
| `PATCH …/profile` | `30` GET_INFO → `31` SET_INFO 84 B → `30` | cần | SET_INFO |
| `PUT …/photo` | `33` × n (P1P2 = 0..12) → `32` × n | cần | SET_PHOTO |
| `GET …/photo` | `32` × n (P1P2 = 0..12, Le = F0) | cần | không |

Mọi request đều có thêm `04` GET_STATUS ở đầu. Không có SELECT (`A4`) ngoài lúc mở session.
