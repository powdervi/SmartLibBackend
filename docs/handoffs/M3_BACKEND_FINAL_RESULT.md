# M3 Backend — FINAL RESULT (UNBLOCK, SET_INFO, SET_PHOTO, GET_PHOTO)

> **Vai trò:** Backend Agent. **Ngày:** 2026-12-04. **Repo:** `SmartLibrary` (Backend), không sửa repo Applet/Android.
> **Kết luận ngắn:** 4 API đã cài đặt và **PASS trên FAKE transport + MySQL test DB + MockMvc**. **CHƯA có E2E trên reader/JCIDE thật**: không gửi APDU ghi nào lên thẻ demo, không đụng JCIDE, không chạy Backend thứ hai.

## 1. Những gì đã cài đặt

| API | APDU | File chính |
|---|---|---|
| `POST /api/v1/card-sessions/{id}/unblock` | `2C` UNBLOCK | `CardWriteService.unblock` |
| `PATCH /api/v1/card-sessions/{id}/profile` | `30` → `31` SET_INFO (84 B) → `30` | `CardWriteService.updateProfile` |
| `PUT /api/v1/card-sessions/{id}/photo` (`image/jpeg`) | `33` × n → `32` × n | `CardWriteService.putPhoto` |
| `GET /api/v1/card-sessions/{id}/photo` → `image/jpeg` | `32` × n | `CardWriteService.getPhoto` |

**File mới**
- `cardgateway/service/CardWriteService.java`: toàn bộ luồng, SW mapping, journal, read-back.
- `cardgateway/controller/CardWriteController.java`: 4 endpoint.
- `card/write/CardWriteJournal.java`: ghi `card_operations` (IN_FLIGHT trước APDU ghi; SUCCEEDED / FAILED / UNKNOWN). SET_INFO SUCCEEDED và cập nhật `students` nằm trong **một** transaction.
- DTO: `UnblockCardRequest` (PUK/PIN là `char[]`, `toString` che giá trị), `UnblockCardResponse`, `UpdateCardProfileRequest` (`toString` che giá trị), `UpdateCardProfileResponse`, `CardPhotoUploadResponse`.
- Test: `integration/CardM3WriteIntegrationTest.java` (15 test).

**File sửa (chỉ bổ sung)**
- `LibraryApdus`: builder `unblock`, `setInfo`, `setPhotoBlock`, `getPhotoBlock`. UNBLOCK, SET_INFO và SET_PHOTO được đánh dấu sensitive (không in data).
- `CardGateway`: `unblock`, `setInfo`, `setPhotoBlock` (trả SW và wipe command), `readPhotoBlock`.
- `ErrorCode`: `CARD_PUK_INCORRECT`, `CARD_PHOTO_INVALID`, `CARD_PHOTO_NOT_FOUND`, `CARD_WRITE_UNKNOWN`, `CARD_WRITE_VERIFY_FAILED`, `UNSUPPORTED_MEDIA_TYPE`, `NOT_ACCEPTABLE`.
- `GlobalExceptionHandler`: handler cho 415 và 406. **Sửa lỗi có sẵn:** trước đây Content-Type hoặc Accept sai trả **500**.
- `LibraryApdusTest`: thêm 2 test vector.

**Không đổi:** CHANGE_PIN (`CardSessionService`, `CardSessionController`), các API M2, schema DB (dùng các `operation_type` UNBLOCK / SET_INFO / SET_PHOTO đã có sẵn) và APDU Contract v1.0.

## 2. Hợp đồng API và APDU

- **REST:** `docs/contracts/REST_API_CONTRACT_M3.md` (M3 v1.0). Gồm DTO, envelope, mã lỗi, định dạng ảnh, cách đối soát, ánh xạ REST ↔ APDU. Bản này bổ sung cho contract M2 v1.0 FROZEN, không thay thế. Ngoại lệ duy nhất với envelope: `GET …/photo` thành công trả bytes JPEG thô.
- **APDU:** dùng đúng APDU Contract v1.0. Test vector khớp:
  - UNBLOCK `80 2C 00 00 0D 38 37 36 35 34 33 32 31 04 35 36 37 38`;
  - GET_PHOTO `80 32 00 00 F0`;
  - ảnh 3072 B → 13 khối (12 × 240 + 194).
- **Định dạng ảnh:** JPEG thô 1..3072 B (`FFD8FF … FFD9`). Trên chip lưu `[len:2 BE][jpeg]`; khối 240 B, chỉ số 0..12 đặt ở P1P2.
- **Quy tắc chính:**
  - chỉ ADMIN, chỉ trên session mình mở;
  - mỗi request là một exclusive unit, bắt đầu bằng GET_STATUS (thẻ đổi → `CARD_MISMATCH`, đóng session);
  - với lệnh ghi, CardID trên chip phải là thẻ ISSUED + ACTIVE trong MySQL;
  - SET_INFO, SET_PHOTO, GET_PHOTO cần verify-pin trên cùng session;
  - không retry lệnh ghi.
- **Điều Android cần biết:**
  - Sau UNBLOCK luôn có `pinVerified=false`; phải verify lại bằng PIN mới.
  - Giới hạn hồ sơ tính theo **byte UTF-8** (tên ≤ 48, lớp ≤ 32), không cắt bớt.
  - SET_PHOTO lỗi sau khối 0 nghĩa là thẻ **không còn ảnh** (`chipPhoto=NONE`).

## 3. Kết quả test

Lệnh chạy: `./mvnw -o test` (JDK 25, target Java 17), MySQL **test DB**. `DB_PASSWORD` lấy từ biến môi trường, không ghi vào file. `SMARTLIB_PCSC_IT` không bật.

| | Số lượng |
|---|---|
| Tổng | **230 chạy, 0 FAIL, 0 ERROR, 8 SKIP** — BUILD SUCCESS |
| `CardM3WriteIntegrationTest` (mới) | 15/15 PASS |
| `LibraryApdusTest` | 17/17 PASS (+2 vector M3) |
| `CardChangePinIntegrationTest` (không regression) | 13/13 PASS |
| Các suite M2 (session, PIN, issue, auth, …) | PASS |
| SKIP | 8 test simulator (`@EnabledIfEnvironmentVariable SMARTLIB_PCSC_IT=true`), cố ý không chạy |

**Các tình huống đã phủ:**
- **UNBLOCK:**
  - thứ tự APDU và một exclusive unit;
  - journal SUCCEEDED, `cards` cập nhật;
  - sau unblock bắt buộc verify lại;
  - 63Cx → `CARD_PUK_INCORRECT` + `pukTriesLeft`;
  - 6983 → `CARD_DESTROYED`; thẻ đã huỷ thì không gửi UNBLOCK;
  - mất phản hồi → `CARD_WRITE_UNKNOWN`, journal UNKNOWN, session đóng, không gửi lại;
  - PUK hoặc PIN sai định dạng → 400, không có APDU;
  - STUDENT → 403;
  - thẻ không có trong MySQL → `CARD_NOT_REGISTERED`, không có UNBLOCK;
  - PUK/PIN không xuất hiện trong body, log hay journal.
- **SET_INFO:**
  - gộp field, đúng 84 byte (so sánh với `ProfileCodec`);
  - read-back khớp, MySQL `students` được cập nhật, MSSV và hạn thẻ giữ nguyên;
  - chưa verify → 409, không có APDU;
  - quá 48/32 byte UTF-8, ngày tương lai, tên rỗng → 422, không có APDU;
  - 6982 → FAILED, cờ verified bị xoá, MySQL không đổi;
  - mất phản hồi → UNKNOWN, MySQL không đổi;
  - read-back khác → `CARD_WRITE_VERIFY_FAILED`, MySQL không đổi.
- **SET_PHOTO:**
  - 3072 B → 13 khối đúng thứ tự, đúng P1P2/Lc, read-back so từng byte, sha256 đúng;
  - > 3072 B, không phải JPEG → 422; body rỗng → 400; sai Content-Type → 415; chưa verify → 409; tất cả không có APDU;
  - khối 3 bị từ chối 6985 → dừng ngay, `chipPhoto=NONE`, FAILED;
  - mất phản hồi ở khối 2 → UNKNOWN với `blocksAcknowledged=2`, không gửi lại.
- **GET_PHOTO:**
  - 241 B → 2 khối được ghép đúng, các header `X-Photo-Sha256`, `X-Card-Uid`, `no-store`;
  - 6A88 → 404 (cả khi `Accept: image/jpeg, application/json`);
  - độ dài > 3072 hoặc khối sai kích thước → `CARD_RESPONSE_INVALID`;
  - chưa verify → 409, không có APDU.

## 4. Mock và thật

| | Trạng thái |
|---|---|
| FAKE transport (`FakeApduTransport`, SW được dựng sẵn) | **PASS** toàn bộ |
| JCIDE simulator qua PC/SC (`SMARTLIB_PCSC_IT`) | **chưa chạy** cho M3 (không có test simulator M3; theo luật không tự chạy lệnh ghi lên reader) |
| Thẻ demo thật (`82335DBD1E26390E`, `cards.id=2`) | **chưa chạy**. Không có APDU ghi M3 nào được gửi |
| E2E Android → Backend → thẻ | **CHƯA PASS** (không được tuyên bố) |

Fake transport chỉ chứng minh Backend gửi đúng byte và xử lý đúng SW **theo APDU Contract/Applet đã đọc**. Nó không chứng minh Applet thật trả đúng như vậy.

## 5. Blocker

- **Không có blocker code.**
- **Chặn E2E:**
  1. Cần Project Lead bàn giao reader cho lệnh ghi.
  2. Backend đang chạy trong IntelliJ vẫn là bản `m3-change-pin` cũ: phải **Stop rồi Run** lại trên branch mới (chỉ một Backend trên 8080).
  3. **UNBLOCK** cần PUK thật của thẻ. Không được thử PUK sai trên thẻ demo, vì vậy ca "sai PUK / hết lượt" chỉ được test trên **fixture thẻ riêng**.
- **Cần Project Lead review:**
  - Contract M3 v1.0.
  - Quyết định CHANGE_PIN **không** ghi journal (giữ đúng bản đã demo); 3 lệnh ghi còn lại có journal.
  - GET_PHOTO chỉ yêu cầu thẻ có trong MySQL, không bắt buộc ACTIVE (là lệnh đọc).

## 6. Git

- **Branch:** `m3-final`, tạo từ `m3-change-pin` (`c24d1f9`).
- **Commit:** xem `git log -1` trên `m3-final` (commit local, **chưa push**).
- **Working tree:** sạch sau commit. Đã quét secret trước commit: không có `DB_PASSWORD` thật, PIN/PUK thật hay credentials. Các chuỗi PIN/PUK trong test là giá trị giả của fixture/APDU Contract vector.

## 7. Điều kiện để chạy E2E

1. Project Lead bàn giao reader và xác nhận thẻ dùng cho từng lệnh.
2. Stop Backend cũ trong IntelliJ, checkout `m3-final`, Run (đúng `DB_PASSWORD`, `SMARTLIB_PCSC_ENABLED=true`). Kiểm tra nhanh: `PATCH …/profile` với `{}` → 400 `VALIDATION_FAILED`, `PUT …/photo` sai Content-Type → 415.
3. Thứ tự gợi ý, từ ít rủi ro đến nhiều rủi ro:
   1. open session → verify-pin;
   2. `GET …/photo` (đọc; 404 nếu chưa có ảnh);
   3. `PATCH …/profile` (giữ lại hồ sơ cũ để khôi phục);
   4. `PUT …/photo` (JPEG ≤ 3072 B);
   5. **UNBLOCK chỉ khi có PUK đúng và Project Lead đồng ý.** UNBLOCK đặt PIN mới và cần verify lại.
4. Sau mỗi lệnh ghi: kiểm tra `card_operations` (SUCCEEDED) và `GET …/profile` / `GET …/photo` đọc từ chip.
5. Nếu nhận `CARD_WRITE_UNKNOWN` hoặc `VERIFY_FAILED`: **không gửi lại**. Đối soát theo contract §3/§4.

## 8. Rủi ro với dữ liệu và thẻ demo

| Lệnh | Rủi ro | Giảm thiểu |
|---|---|---|
| UNBLOCK | PUK sai mất 1 lượt; **lần sai cuối huỷ thẻ vĩnh viễn**. PUK đúng thì PIN demo bị đổi sang PIN mới | Chỉ chạy với PUK đúng và có Project Lead đồng ý; ghi lại PIN mới cho người demo; test phá trạng thái chỉ trên fixture riêng. Backend không retry, và không gửi UNBLOCK lên thẻ đã DESTROYED |
| SET_INFO | Ghi đè tên, ngày sinh, lớp trên chip **và** `students` (id 5) | Ghi lại giá trị cũ trước khi demo; MSSV, CardID và hạn thẻ không đổi được; MySQL chỉ cập nhật khi đọc lại khớp |
| SET_PHOTO | Khối 0 xoá hiệu lực ảnh cũ; lỗi giữa chừng → thẻ không còn ảnh | Báo `chipPhoto=NONE`, không báo thành công; upload lại từ đầu |
| GET_PHOTO | Chỉ đọc | — |
| Journal | Thêm dòng `card_operations` cho `cards.id=2` | Không có PIN/PUK/hồ sơ/ảnh trong journal; không xoá, không sửa dòng cũ |
| `mysqlSynced=false` | Chip đã đổi nhưng `students` chưa đổi (lỗi DB hiếm gặp) | Log ERROR; ADMIN sửa qua `PATCH /students/{id}` |
