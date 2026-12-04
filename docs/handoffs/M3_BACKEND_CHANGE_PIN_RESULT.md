# M3-PIN-B1 — Backend: CHANGE_PIN thật (REST → CardGateway)

> **Ngày:** 2026-12-04 (ICT). **Trạng thái:** đã code xong, **213 test chạy, 0 FAIL, 8 skip** (fake transport + MySQL test DB).
> **Chưa kiểm thử trên JCIDE thật.** E2E CHANGE_PIN **chưa PASS**.
> Lượt này **không** chạm reader hay JCIDE, **không** ISSUE, **không** thử PIN/PUK, **không** thay đổi DB `smart_library`, **không** chạy thêm Backend DEV. Chỉ làm CHANGE_PIN: UNBLOCK_PUK, SET_INFO và PHOTO chưa làm.

## 1. Endpoint, DTO, mã lỗi

### `POST /api/v1/card-sessions/{sessionId}/change-pin`

- **Quyền:** ADMIN (đã có rule `/api/v1/card-sessions/**` → ADMIN).
- **Chủ session:** chỉ ADMIN đã mở session mới dùng được; người khác nhận 404 `CARD_SESSION_NOT_FOUND`.
- **STUDENT:** 403.
- Endpoint này đổi **PIN thẻ Java Card**, **không** đổi mật khẩu đăng nhập Android: không đụng `users.password_hash`, đã có test kiểm tra.

**Request**
```json
{ "oldPin": "1234", "newPin": "5678" }
```
- Cả hai là chuỗi 4–6 chữ số ASCII (`@SecretDigits`), bắt buộc. `newPin` phải khác `oldPin`.
- Phía server giữ dưới dạng `char[]` và **xoá khỏi bộ nhớ** ngay sau khi dùng. `toString()` trả `***`. Không log, không lưu MySQL, không trả lại.

**Response 200** (envelope hiện có: `{"data": …}`)
```json
{ "data": {
  "changed": true,
  "cardUid": "F102030405060708",
  "cardId": 12,
  "appletState": "ACTIVE",
  "pinTriesLeft": 3,
  "pinVerified": true,
  "changedAt": "2026-12-05T02:10:00Z"
} }
```
- `appletState` và `pinTriesLeft` lấy từ GET_STATUS đọc lại ngay sau CHANGE_PIN. Nếu bước đọc lại lỗi thì hai trường này **không có**, nhưng PIN **đã đổi**.
- `pinVerified=true`: Applet tự xác thực lại bằng PIN mới, nên trong cùng session có thể gọi `GET …/profile` ngay, không cần VERIFY lại.
- Response **không chứa PIN**.

### Bảng mã lỗi

| HTTP | `error.code` | Khi nào | APDU đã gửi | PIN trên thẻ |
|---|---|---|---|---|
| 400 | `VALIDATION_FAILED` (`fieldErrors[].field` = `oldPin`/`newPin`) | sai định dạng 4–6 số; `newPin` = `oldPin` ("must differ from oldPin"); thiếu field | không | không đổi |
| 401 / 403 | `AUTHENTICATION_REQUIRED` / `ACCESS_DENIED` | chưa đăng nhập / STUDENT | không | không đổi |
| 404 | `CARD_SESSION_NOT_FOUND` | session không tồn tại, hết hạn, đã đóng hoặc của ADMIN khác | không | không đổi |
| 409 | `CARD_MISMATCH` | thẻ trong reader khác thẻ lúc mở session; session bị đóng | GET_STATUS | không đổi |
| 409 | **`CARD_NOT_REGISTERED`** (mới), `details.cardUid` | CardID trên chip không có dòng `cards` trong MySQL | GET_STATUS | không đổi |
| 409 | **`CARD_NOT_ACTIVE`** (mới), `details.cardId/issuanceStatus/managementStatus` | có dòng `cards` nhưng không phải `ISSUED` + `ACTIVE` | GET_STATUS | không đổi |
| 409 | `CARD_NOT_ISSUED` | thẻ BLANK (hoặc CHANGE_PIN trả 6985) | GET_STATUS | không đổi |
| 409 | `CARD_PIN_BLOCKED`, `details.pinTriesLeft=0` | thẻ đã khoá PIN (không gửi VERIFY), hoặc VERIFY/CHANGE trả 6983 | tuỳ trường hợp | không đổi |
| 409 | `CARD_DESTROYED` | thẻ đã huỷ | GET_STATUS | không đổi |
| 422 | `CARD_PIN_INCORRECT`, `details.pinTriesLeft` | PIN cũ sai: VERIFY trả 63Cx (**mất 1 lượt**), CHANGE_PIN **không** được gửi | GET_STATUS, VERIFY | không đổi |
| 409 | `CARD_PIN_NOT_VERIFIED` | CHANGE_PIN trả 6982 (thẻ mất phiên PIN) | … CHANGE_PIN | không đổi |
| 502 | `CARD_COMMAND_REJECTED`, `details.sw`, `details.pinChanged=false` | CHANGE_PIN trả SW khác, ví dụ 6A80 hay 6700 | … CHANGE_PIN | không đổi |
| 409 / 503 / 504 / 502 | `CARD_NOT_PRESENT` / `CARD_READER_UNAVAILABLE` / `CARD_TIMEOUT` / `CARD_COMMUNICATION_FAILED` | reader hoặc thẻ mất **trước khi** CHANGE_PIN được gửi. Nếu chính CHANGE_PIN báo `NOT_SENT` thì có thêm `details.pinChanged=false`. Session bị đóng | ≤ VERIFY | không đổi |
| **502** | **`CARD_PIN_CHANGE_UNKNOWN`** (mới), `details.outcome="UNKNOWN"`, `cardUid`, `cardId` | đã gửi CHANGE_PIN nhưng **không nhận được SW** (timeout hoặc mất kết nối). Session bị đóng | … CHANGE_PIN | **cũ HOẶC mới** |

Ba mã mới chỉ được **thêm vào**, contract M2 v1.0 đã đóng băng không bị sửa. Endpoint VERIFY, profile và status giữ nguyên.

## 2. Luồng VERIFY_PIN → CHANGE_PIN

`CardSessionService.changePin` → `CardSessionManager.use(...)`: **một** đơn vị PC/SC exclusive, giữ đúng cơ chế M2. Không SELECT lại, không giữ exclusive qua nhiều request.

```
[validate request: định dạng, newPin ≠ oldPin]          → 400, không APDU
[session owner, session còn hiệu lực]                   → 404, không APDU
BEGIN exclusive
  GET_STATUS (80 04)        → cùng CardID với session?  sai → CARD_MISMATCH, đóng session
                            → ACTIVE?                   BLANK/BLOCKED/DESTROYED → 409, không gửi PIN
  MySQL: cards.card_uid = CardID, ISSUED + ACTIVE?      sai → CARD_NOT_REGISTERED / CARD_NOT_ACTIVE (chỉ đọc)
  VERIFY_PIN(old) (80 20)   → 9000? sai → 63Cx/6983 → lỗi, KHÔNG gửi CHANGE_PIN
  CHANGE_PIN (80 24 00 00 Lc [oldLen][old][newLen][new]) — gửi ĐÚNG MỘT LẦN
                            → 9000 → GET_STATUS đọc lại → 200
                            → SW khác → map lỗi, PIN không đổi
                            → không có SW → NOT_SENT: lỗi transport / có thể đã gửi: CARD_PIN_CHANGE_UNKNOWN
END exclusive
```

- **Luôn VERIFY trước**, đúng Applet: CHANGE_PIN cần phiên PIN, nếu thiếu trả 6982. Nhờ vậy PIN cũ sai chỉ tốn **một** lượt và CHANGE_PIN không bao giờ được gửi với PIN cũ sai.
- **Không retry** CHANGE_PIN. **Không** gửi VERIFY bằng PIN cũ hay mới để dò kết quả khi UNKNOWN.
- Các APDU chứa PIN được đánh dấu `sensitive`. Log transport chỉ ghi INS, độ dài và SW. Buffer APDU bị xoá sau khi gửi.
- Truy vấn MySQL là một lệnh đọc ngắn, không có transaction mở trong lúc giao tiếp với thẻ. Không có lệnh ghi DB nào.

Theo source Applet (`PinManager.changePin`):
- 63Cx khi PIN cũ sai: trừ lượt và kết thúc phiên;
- 6A80 khi PIN sai định dạng hoặc trùng;
- 6982 khi chưa VERIFY;
- 6983 khi bị khoá;
- 6985 khi chưa phát hành.
- Applet đổi PIN trong một `JCSystem` transaction (bọc lại DEK trước, đặt PIN sau), rồi tự xác thực lại bằng PIN mới.

## 3. File thay đổi

| File | Thay đổi |
|---|---|
| `cardgateway/codec/LibraryApdus.java` | `INS_CHANGE_PIN=0x24`, `changePin(old,new)` (sensitive) |
| `cardgateway/service/CardGateway.java` | `changePin(...)` trả SW, transport lỗi thì ném ra; xoá command sau khi gửi |
| `cardgateway/service/CardSessionService.java` | use case `changePin`, kiểm tra MySQL, map SW, phân biệt UNKNOWN với NOT_SENT |
| `cardgateway/controller/CardSessionController.java` | `POST /api/v1/card-sessions/{id}/change-pin` |
| `cardgateway/dto/ChangePinRequest.java` (mới) | `char[] oldPin, newPin`, `toString` che giá trị |
| `cardgateway/dto/ChangePinResponse.java` (mới) | response không có PIN |
| `exception/ErrorCode.java` | `CARD_NOT_REGISTERED`, `CARD_NOT_ACTIVE`, `CARD_PIN_CHANGE_UNKNOWN` |
| `test/.../cardgateway/LibraryApdusTest.java` | vector Contract `802400000A04313233340435363738`, Lc=14, sensitive, wipe |
| `test/.../integration/CardChangePinIntegrationTest.java` (mới) | 13 test (§4) |
| `docs/handoffs/M3_BACKEND_CHANGE_PIN_RESULT.md` | tài liệu này |

Không có migration, không đổi schema, không đổi `SecurityConfig`.

## 4. Test

`./mvnw test` (JDK 25, DB `smart_library_test`, **không** đặt `SMARTLIB_PCSC_IT`): **213 chạy, 0 FAIL, 0 ERROR, 8 SKIP**. Tám test bị skip là test simulator thật, cố ý không chạy.

Test mới, đều dùng **fake transport** và **PASS**:

| Test | Nội dung |
|---|---|
| `verifyThenChangePin_inOneUnit_inOrder_…` | thứ tự GET_STATUS → VERIFY(old) → CHANGE_PIN → GET_STATUS trong **một** BEGIN/END; chỉ 1 SELECT (lúc mở); response và log không có PIN, kể cả dạng hex; `password_hash` giữ nguyên; login vẫn được; sau đó GET_INFO gửi được mà không cần VERIFY lại |
| `wrongOldPin_failsAtVerify_andChangePinIsNeverSent` | 63C2 → 422 `pinTriesLeft=2`; **không có** APDU 80 24; VERIFY chỉ gửi 1 lần; session mất trạng thái verified |
| `unknownOrForeignSession_sendsNoApdu` | session lạ → 404; ADMIN khác → 404; STUDENT → 403; không có APDU nào |
| `cardNotInMySql_orNotIssuedActive_…` | `CARD_NOT_REGISTERED`, `CARD_NOT_ACTIVE` (REVOKED); không gửi PIN |
| `swappedCard_closesTheSession_beforeAnyPin` | `CARD_MISMATCH`, session đóng |
| `blankBlockedOrDestroyedCard_…` | `CARD_PIN_BLOCKED`, `CARD_DESTROYED`, `CARD_NOT_ISSUED`; không gửi VERIFY |
| `invalidOrSameNewPin_…` | 400 khi PIN trùng, sai định dạng, quá dài hoặc thiếu field; body không lặp lại PIN; không có APDU |
| `readerGoneBeforeTheUnit_…` | `CARD_NOT_PRESENT`, không có APDU, session đóng |
| `cardRefusesChangePin_swMapped_…` | 6A80 → `CARD_COMMAND_REJECTED`; 63C1 → `CARD_PIN_INCORRECT`; 6983 → `CARD_PIN_BLOCKED`; 6982 → `CARD_PIN_NOT_VERIFIED`; 4 request = đúng 4 CHANGE_PIN (**không retry**) |
| `lostResponseAfterChangePinSent_…` | TIMEOUT sau khi gửi → 502 `CARD_PIN_CHANGE_UNKNOWN`; không có APDU nào sau CHANGE_PIN (không retry, không dò); session đóng; request tiếp theo → 404, không APDU |
| `changePinNotSent_…` | NOT_SENT → `CARD_COMMUNICATION_FAILED`, `pinChanged=false` |
| `changeSucceededButReadBackLost_…` | 9000 nhưng mất bước đọc lại → vẫn 200 `changed=true`, không có `pinTriesLeft`, session đóng |
| `requestToString_isRedacted` | DTO `toString` không lộ PIN |

Thêm 2 test vector APDU trong `LibraryApdusTest`.

**Giới hạn của bằng chứng:** fake transport chỉ chứng minh logic Backend, **không** chứng minh Applet thật trên JCIDE.

## 5. Contract cho Android Agent

- **Thứ tự gọi:**
  1. Insert: `POST /card-sessions`;
  2. *(không bắt buộc VERIFY trước, vì change-pin tự VERIFY PIN cũ)*;
  3. `POST /card-sessions/{id}/change-pin` với `{oldPin, newPin}`;
  4. nếu muốn, `GET …/profile` trong cùng session (không cần VERIFY lại);
  5. Eject: `DELETE /card-sessions/{id}`.
- **Kiểm tra phía UI:** 4–6 chữ số; `newPin` ≠ `oldPin`; nên bắt nhập lại `newPin` hai lần trên UI (Backend không làm việc này). Hiện `pinTriesLeft` lấy từ status trước khi cho nhập.
- **Tuyệt đối không tự retry** request change-pin, kể cả khi timeout, 502 hay mất mạng. Mỗi lần gửi đều có thể trừ một lượt PIN.
- **Xử lý từng lỗi:**
  - `CARD_PIN_INCORRECT`: báo còn `details.pinTriesLeft` lượt.
  - `CARD_PIN_BLOCKED`: báo cần mở khoá bằng PUK. UNBLOCK chưa có ở M3-PIN-B1.
  - `CARD_PIN_CHANGE_UNKNOWN`: báo "Không chắc PIN đã đổi hay chưa". Session đã đóng. **Không** tự thử PIN. Hướng xử lý thủ công ở §6.
  - `CARD_NOT_REGISTERED` / `CARD_NOT_ACTIVE`: thẻ chưa được thư viện phát hành hợp lệ, không cho đổi PIN.
  - `CARD_SESSION_NOT_FOUND`: Insert lại.
- **Timeout HTTP:** ≥ 10 s.
- **Retrofit:**
  ```kotlin
  data class ChangePinRequest(val oldPin: String, val newPin: String)
  data class ChangePinResponse(val changed: Boolean, val cardUid: String, val cardId: Long?,
      val appletState: String?, val pinTriesLeft: Int?, val pinVerified: Boolean, val changedAt: String)
  @POST("api/v1/card-sessions/{id}/change-pin")
  suspend fun changePin(@Path("id") id: String, @Body body: ChangePinRequest): ApiResponse<ChangePinResponse>
  ```
- **Bảo mật phía Android:** không log body request; xoá field PIN khỏi state sau khi gửi.

## 6. Hạn chế và blocker

1. **BLOCKER cho demo trên thẻ hiện tại.** Thẻ JCIDE đang dùng (`F102030405060708`, fixture Applet) **không có** dòng trong `cards` của `smart_library` (M2B.1/M2B.3). Vì vậy change-pin trên thẻ này sẽ trả **409 `CARD_NOT_REGISTERED`**, đúng yêu cầu "đối chiếu CardID với MySQL". Để demo cần **một trong hai**:
   - (a) Phát hành thẻ qua REST ISSUE theo `M2_BACKEND_SINGLE_CARD_DEMO_PLAN.md`, tức thẻ BLANK và sinh viên `M2DEMO01`. Cần Project Lead duyệt.
   - (b) Project Lead quyết định nới lỏng điều kiện MySQL cho môi trường demo. Hiện **chưa** làm; mình không tự tạo dòng `cards` giả.
2. **UNKNOWN không được lưu vào DB.** CHANGE_PIN chưa ghi `card_operations` (bảng có sẵn type `CHANGE_PIN`). Khi UNKNOWN, kết quả chỉ nằm trong response 502 và log ERROR. Đề xuất M3 sau: ghi journal PREPARED → IN_FLIGHT → SUCCEEDED/FAILED/UNKNOWN, không lưu PIN, dùng `idempotencyKey` từ client.
3. **Khôi phục sau UNKNOWN là việc thủ công.**
   - Người dùng hoặc ADMIN **quyết định** thử VERIFY **một** lần trên session mới, bằng PIN mới hoặc PIN cũ, và biết rằng mỗi lần sai trừ một lượt.
   - Nếu hết lượt thì cần UNBLOCK (PUK), mà UNBLOCK chưa được triển khai.
   - Backend không tự thử.
4. **PIN cũ sai tốn 1 lượt.** Đây là hành vi của Applet, không tránh được.
5. Chỉ ADMIN dùng reader. Chưa có luồng để STUDENT tự đổi PIN, vì cần thiết kế xác minh quyền sở hữu thẻ.
6. Idempotency trong RAM và chỉ chạy một instance, giống M2.

## 7. Git

- Nhánh **`m3-change-pin`**, tách từ `master` @ `2539fed`. Commit local, **không push**. Mã commit xem bằng `git log -1 m3-change-pin`.
- `master` và GitHub chưa có thay đổi này.

## 8. Điều kiện trước khi chạy thử trên JCIDE thật

| # | Điều kiện |
|---|---|
| P1 | Project Lead review và chấp nhận endpoint cùng 3 mã lỗi mới (§1), rồi merge hoặc build từ nhánh `m3-change-pin` |
| P2 | Giải quyết blocker §6.1: thẻ trong JCIDE phải có dòng `cards` ISSUED/ACTIVE trùng CardID |
| P3 | **Chỉ một** Backend chạy, build từ commit này, `SMARTLIB_PCSC_ENABLED=true`. Dừng instance cũ trước khi chạy instance mới |
| P4 | Reader được bàn giao rõ ràng: Android Eject, các công cụ Applet đóng handle |
| P5 | Người giữ PIN hiện tại xác nhận PIN cũ. Không thử đoán. Chuẩn bị sẵn PIN mới và ghi lại ở nơi an toàn ngoài repo |
| P6 | Kịch bản chạy một lần duy nhất: Insert → change-pin → kiểm tra 200 và `pinTriesLeft=3` → profile → Eject → Insert → VERIFY bằng PIN **mới** (200) → Eject. **Không** thử PIN cũ để chứng minh nó đã mất hiệu lực, vì sẽ tốn một lượt |
| P7 | Nếu nhận `CARD_PIN_CHANGE_UNKNOWN`: dừng và báo Project Lead, không thử tiếp |
| P8 | Sau khi chạy: quét log, phải có 0 PIN và 0 WARN/ERROR ngoài dự kiến; xác nhận reader đã được giải phóng |

**Không tuyên bố E2E PASS** cho đến khi P1–P8 hoàn tất trên JCIDE thật.
