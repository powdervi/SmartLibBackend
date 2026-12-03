# CardGateway — Thiết kế & Kế hoạch tích hợp (ISSUE_CARD, VERIFY_PIN, GET_INFO)

> Cập nhật 2026-12-03. Căn cứ: Master Spec `SL-SPEC-001 v1.0` (§5.3, §6.3–6.5, §9.2–9.3, §10, §14) tại repo Android; APDU Contract v1.0;
> tài liệu Applet `docs/APPLET_INTEGRATION_READINESS.md`, `APPLET_PCSC_CONNECTION.md`, `APPLET_IMPLEMENTATION_STATUS.md`.
> Không thay đổi Contract, schema hay repo Applet/Android. Điểm chưa chốt ở mục 7.

## 1. Transport đã xác minh (không giả định)

| Hạng mục | Kết quả quan sát trên máy dev |
|---|---|
| Cơ chế | **PC/SC** qua Windows Smart Card service (`SCardSvr`), `javax.smartcardio` (SunPCSC) — không phải socket/port |
| Reader | `JAVACOS Virtual Contact Reader 0`, `JAVACOS Virtual Contactless Reader 1` (driver JCIDE) |
| Thẻ trong reader | **Có (03/12)**, sau khi bật **Tool → IDE Options → Run/Debug → Configuration → Enable PCSC Interface** và Run lại. ATR `3BD01100C0FFB1209F1F07E8`, T=1 (Applet Agent) |
| PoC Backend (03/12) | `PcscSimulatorPocTest` PASS: SELECT `00A4040006F04C49420001` → `9000`; GET_STATUS `800400000B` → `000305` + `00×8` + `9000` (BLANK, PIN 3, PUK 5), gửi từ thread khác thread mở phiên. **REST thật** (`CardSessionSimulatorRestTest`, `CardSessionNoCardSimulatorRestTest`): 7/7 PASS, chi tiết HTTP/APDU trong `BACKEND_IMPLEMENTATION_STATUS.md` §3 |
| Bằng chứng Applet trên runtime khác | Oracle Java Card Simulator v26, **socket provider 127.0.0.1:19025, T=1**: 101 APDU + 1 reset PASS (Applet Agent). Endpoint Oracle là riêng cho phiên thử — **không dùng làm mặc định cho JCIDE** |

**Ràng buộc SunPCSC đã xác minh** (`javap` của `sun.security.smartcardio.CardImpl`: field `exclusiveThread`, thông báo *"Exclusive access established by another Thread"*): sau `beginExclusive()` chỉ đúng thread đó được transmit. Vì vậy `PcscApduTransport` chạy **mọi** lời gọi PC/SC của một phiên trên một thread riêng của phiên (bản trước gọi `beginExclusive` ở thread HTTP rồi transmit ở thread khác → sẽ hỏng ở APDU đầu tiên với thẻ thật; đã sửa). Khóa reader là `Semaphore` vì phiên kéo dài qua nhiều request HTTP.

## 2. Kiến trúc (theo Master Spec §2.2)

```
CardSessionController  /api/v1/virtual-readers, /api/v1/card-sessions/**   (ADMIN; không có endpoint raw APDU)
  → CardSessionService       dịch lỗi thẻ → ErrorCode; tra MySQL theo CardID SAU I/O; không @Transactional
    → CardSessionManager     ("VirtualCardManager"): sessionId UUID, 1 request/phiên, idle-timeout, huỷ phiên khi lỗi transport
    → CardGateway            selectApplet / readStatus (encode → 9000-only → decode)
      → LibraryApdus, ProfileCodec, StatusWordMapper   hàm thuần, golden vectors
      → ApduTransport / ApduSession   PcscApduTransport | DisabledApduTransport | FakeApduTransport (test)
```

**Vì sao giữ kết nối qua nhiều request:** phiên PIN nằm trong Applet và bị xoá khi reset/deselect (Oracle #73, #81). Spec §9.2 tách `verify-pin` và `profile` thành hai request ⇒ cùng một kết nối thẻ phải sống giữa hai request. Đóng phiên (DELETE, idle-timeout, lỗi transport, shutdown) = `disconnect(reset)` ⇒ phiên PIN của Applet kết thúc.

| Endpoint | Trạng thái |
|---|---|
| `GET /virtual-readers` | Done, **chạy thật qua REST 03/12** — danh sách reader PC/SC thật + `cardPresent` |
| `POST /card-sessions` `{readerName?, cardId?}` | Done, **chạy thật qua REST 03/12** (201 BLANK, 409 BUSY, 409 CARD_NOT_PRESENT, 401/403) — connect + SELECT + GET_STATUS; nếu `cardId` khác CardID trên chip → 409 `CARD_MISMATCH`, đóng kết nối |
| `GET /card-sessions/{id}/status` | Done, **chạy thật** (cùng kết nối, không SELECT lại; 404 sau idle-timeout) — GET_STATUS; phát hiện thẻ bị thay → 409, huỷ phiên |
| `DELETE /card-sessions/{id}` | Done, **chạy thật** (204, sau đó reader mở lại được) — reset thẻ, giải phóng reader |
| `POST /card-sessions/{id}/verify-pin`, `GET .../profile` | Kế hoạch §5 |
| `POST /cards/issue` | Kế hoạch §4 |

## 3. Nguyên tắc cho lệnh làm thay đổi thẻ

1. Không giữ transaction MySQL qua I/O thẻ; mỗi lần ghi DB là transaction ngắn trước/sau APDU.
2. Ghi nhật ký trước khi gửi: `card_operations` (`idempotency_key` UNIQUE), `PREPARED → IN_FLIGHT → SUCCEEDED | FAILED | UNKNOWN → RECONCILED`.
3. Phân loại (đã có trong `CardTransportException.Delivery`):

   | Quan sát | Kết luận | operation |
   |---|---|---|
   | Lỗi trước khi gửi (không reader/thẻ, connect lỗi, reader bận) | Chắc chắn chưa áp dụng | `FAILED`, an toàn thử lại |
   | `9000` + data đúng layout | Thành công xác định | `SUCCEEDED` |
   | SW ≠ `9000` | Thất bại xác định (Contract: lệnh lỗi không đổi dữ liệu) | `FAILED` + `sw_hex` |
   | Timeout / I/O lỗi **sau khi gửi**, hoặc `9000` nhưng sai layout | **Không biết** | `UNKNOWN` — không retry, phiên bị huỷ, chờ đối soát |
4. Request lặp cùng `idempotencyKey` trả lại kết quả operation đã có; chỉ gửi APDU khi operation đang `PREPARED`.
5. Đối soát `UNKNOWN` bằng đọc lại chip (GET_STATUS; sau này counter/history); mâu thuẫn → `reconciliation_issues`.
6. PIN/PUK chỉ sống trong request, dạng `byte[]`, xoá sau khi gửi; không log, không lưu DB.

## 4. Đề xuất ISSUE_CARD (INS 01): `POST /api/v1/cards/issue` (Spec §6.5)

> **Chưa triển khai.** Đây là đề xuất (03/12) theo các quy tắc người dùng đưa ra: Backend sinh CardID, sinh viên nhập PIN, Backend sinh PUK và chỉ hiển thị một lần. Căn cứ: Contract §2 và §3.1–3.2; source Applet `LibraryApplet.issueCard`, `PinManager.readData/setupFromIssue`, `ProfileStore.saveIssueData`; schema `cards` và `card_operations`.

### 4.1 Applet thực sự làm gì (đọc source, chỉ đọc)

1. `requireBlank()`: thẻ không phải BLANK thì trả `6985`, không đọc dữ liệu.
2. `readData(131,131)`: nhận đúng 131 byte, gom nhiều đợt bằng `receiveBytes` (C-03 đã sửa trong source). Sai độ dài trả `6700`.
3. PIN 4–6 chữ số ASCII, PUK đúng 8 chữ số, phần đệm `pinSlot` phải là `00`. Sai trả `6A80`.
4. Trong **một** transaction Java Card: lưu CardID, PIN (3 lượt), PUK (5 lượt), sinh DEK và bọc bằng PIN/PUK, lưu policy, đặt counter = 0, mã hoá và lưu profile 100 byte. Cuối cùng chuyển state `00 → 01`. Lỗi giữa chừng thì thẻ vẫn BLANK.
5. Gọi `endSession()`: muốn đọc hồ sơ sau khi phát hành phải VERIFY_PIN.
6. **Applet không kiểm tra nội dung profile**, kể cả `birthDate`/`expiryDate` có phải BCD hợp lệ hay không. Profile được mã hoá như dữ liệu thô, nên Backend phải tự validate.

### 4.2 API đề xuất

Request (ADMIN, cần một card-session đang mở):
```json
{ "studentId": 12, "sessionId": "c1f0…", "initialPin": "<4–6 chữ số, sinh viên nhập>",
  "expiresOn": "2027-12-31", "idempotencyKey": "issue-12-<uuid>" }
```
Khác Spec §6.5: bỏ `cardUid` vì Backend sinh (OD-07), bỏ `initialPuk` vì Backend sinh, `policy` lấy mặc định của hệ thống (không nhận từ client ở v1).

Response 201 khi `SUCCEEDED`:
```json
{ "data": { "cardId": 41, "cardUid": "9F3A…", "issuanceStatus": "ISSUED", "operationStatus": "SUCCEEDED",
            "puk": "<8 chữ số, CHỈ trả trong response này>", "status": { "appletState": "ACTIVE", "pinTriesLeft": 3, "pukTriesLeft": 5 } } }
```
Header `Cache-Control: no-store`. Không log body request/response. `toString` của DTO che PIN/PUK.

### 4.3 Luồng (không giữ transaction MySQL qua APDU)

| Bước | Nơi | Chi tiết | Lỗi → kết quả |
|---|---|---|---|
| 0. Validate | Backend | PIN `^[0-9]{4,6}$`; `expiresOn` > hôm nay và mã hoá BCD được; idempotencyKey ≤ 80 ký tự | 400 `VALIDATION_FAILED`, không chạm DB hay thẻ |
| 1. Idempotency | MySQL (đọc) | Đã có `card_operations` với key này: trả lại trạng thái đã có, **không gửi APDU lại** và **không trả lại PUK** (vì không lưu) | — |
| 2. Kiểm tra thẻ | Thẻ | `sessions.use(sessionId)`: GET_STATUS phải `BLANK` với CardID `00×8` | Không BLANK: 409 `CARD_NOT_BLANK`, không ghi DB |
| 3. Chuẩn bị (TX1 ngắn) | MySQL | Student tồn tại, có `student_code`. Sinh CardID 8 byte bằng `SecureRandom`, loại `00×8`. INSERT `cards` (`PENDING`, `ACTIVE`, `expires_on`). INSERT `card_operations` (`ISSUE_CARD`, `PREPARED`, key). Commit | Không có student: 404. Đã có thẻ hiện hành (`uq_cards_current_student`, cả khi gọi đồng thời): 409 `CARD_ALREADY_EXISTS`. Trùng `uq_cards_card_uid` (xác suất 2⁻⁶⁴): sinh lại CardID, tối đa 3 lần |
| 4. IN_FLIGHT (TX2 ngắn) | MySQL | `status=IN_FLIGHT`, `started_at`. Commit **trước** khi gửi | Lỗi DB: không gửi APDU, operation vẫn `PREPARED`, card `FAILED` |
| 5. Sinh PUK + gửi | Backend + thẻ | PUK 8 chữ số bằng `SecureRandom`, mỗi chữ số lấy đều trong 0–9 (không dùng `nextInt() % 10^8`). Build `80 01 00 00 83 [131B]` bằng `withSensitiveData`, transmit, rồi wipe buffer PIN/PUK. **Không retry** | Xem bước 6 |
| 6a. `9000` | Thẻ | GET_STATUS cùng phiên: kỳ vọng `01 03 05 <CardID>` | Khớp: TX3 operation `SUCCEEDED`, card `ISSUED` + `issued_at` + snapshot `applet_state/pin/puk/last_synced_at`. Trả 201 kèm PUK |
| 6a′. `9000` nhưng GET_STATUS lỗi hoặc không khớp | — | Không chắc chắn | `UNKNOWN` (xem 6c) |
| 6b. SW ≠ `9000` | MySQL | Contract và source: lệnh lỗi không đổi thẻ | TX3 operation `FAILED` + `sw_hex`, card `FAILED` (cột generated giải phóng slot). `6985` → 409 (thẻ không còn blank), `6A80`/`6700` → 502 (lỗi encoder). PUK bị huỷ, không trả |
| 6c. Timeout/IO **sau khi gửi** (`POSSIBLY_DELIVERED`) | MySQL | Phiên thẻ bị huỷ (đã có trong `CardSessionManager`) | TX3 operation và card `UNKNOWN` (giữ slot, chặn phát hành trùng). Trả 202 `ISSUE_OUTCOME_UNKNOWN` **kèm PUK** và cảnh báo: thẻ có thể đã mang PUK này |
| 7. Đối soát UNKNOWN | Phiên mới | `POST /cards/{id}/reconcile-issue` (ADMIN): GET_STATUS | `ACTIVE` + đúng CardID: `RECONCILED`, card `ISSUED` (PUK đã trả ở bước 6c vẫn đúng). `BLANK`: `RECONCILED`, card `FAILED` (PUK vô hiệu, phát hành lại bằng key mới). CardID khác: ghi `reconciliation_issues`, không tự sửa |

Mỗi TX là `@Transactional` riêng (`REQUIRES_NEW`, hoặc bean riêng gọi từ service không có transaction), giống `CardSessionService` hiện tại.

### 4.4 PUK hiển thị một lần: rủi ro cần chấp nhận

- PUK không lưu MySQL, nên nếu **HTTP response bị mất** sau khi thẻ đã `ISSUED` thì PUK mất vĩnh viễn. Gửi lại cùng idempotencyKey chỉ trả trạng thái, không trả PUK. Hệ quả là thẻ dùng được nhưng không UNBLOCK được khi khoá PIN. Cách xử lý v1: thu hồi và phát hành thẻ mới (luồng REVOKE/REPLACE, chưa có). Cần Architect chấp nhận rủi ro này hoặc chọn phương án khác (ví dụ lưu PUK mã hoá có thời hạn, nhưng như vậy trái quy tắc "không lưu MySQL").
- Ở trường hợp UNKNOWN, Backend vẫn trả PUK (6c). Đây là cơ hội duy nhất để thủ thư ghi lại PUK nếu thẻ thực ra đã phát hành.

### 4.5 Mapping profile 100 byte

| Trường | Nguồn | Quy tắc |
|---|---|---|
| studentId 12B | `students.student_code` | ASCII, ≤ 12 byte, đệm `00`. Không ASCII hoặc quá dài: 422, không gửi |
| fullName 48B | `full_name` | UTF-8, cắt theo **byte** ở ranh giới ký tự (`ProfileCodec` đã làm), đệm `00` |
| birthDate 4B | `date_of_birth` | BCD `YYYYMMDD`. **NULL → `00000000`: chờ chốt (O-1)** |
| classDepartment 32B | `class_department` | UTF-8 cắt theo byte; NULL → toàn `00` |
| expiryDate 4B | request `expiresOn` | BCD; cũng lưu `cards.expires_on` |
| policy 8B | hằng hệ thống | `05 0E 07 D0 00 00 C3 50` |

### 4.6 Điểm tương thích phải xác nhận trước khi code

| # | Điểm | Hiện biết | Cách xác nhận |
|---|---|---|---|
| O-1 | `birthDate = 00000000` khi sinh viên chưa có ngày sinh | Source Applet **không kiểm tra** profile nên sẽ chấp nhận (bằng chứng tĩnh). Câu hỏi còn lại là ngữ nghĩa: Android hoặc GET_INFO decode `00000000` thế nào | Android Agent/Architect chốt "`00000000` = không có ngày sinh", hoặc bắt buộc nhập DOB trước khi phát hành (Backend trả 422) |
| O-2 | Nhận đủ 131 byte trên JCIDE (C-03) | Source có vòng `receiveBytes`; Oracle #6 PASS (T=1); JCIDE thương lượng T=1. **Chưa chạy trên JCIDE** | Cách không đổi thẻ: gửi `ISSUE-BAD-PAD` (131 byte, đệm PIN sai) lên thẻ BLANK. Applet nhận đủ 131 byte rồi mới kiểm đệm, nên kỳ vọng `6A80`. Nếu nhận thiếu sẽ là `6700`. Lệnh bị từ chối trước `beginTransaction`, thẻ vẫn BLANK (xác nhận lại bằng GET_STATUS). **Cần người dùng cho phép** vì đây là INS ghi, dù bị từ chối |
| O-3 | ISSUE thành công thật trên JCIDE | Không đảo ngược được: thẻ thành ACTIVE, chỉ Terminate → Run (cài lại) mới về BLANK | Người dùng đồng ý và chấp nhận cài lại applet sau test |
| O-4 | PUK một lần (4.4) | — | Architect |
| O-5 | Mã lỗi mới `CARD_NOT_BLANK`, `CARD_ALREADY_EXISTS`, `ISSUE_OUTCOME_UNKNOWN` | Liên quan OD-04 | Android + Backend |
| O-6 | Ghi chú Contract §3.1 "chưa kiểm pinSlot padding" đã cũ: source hiện **đã** kiểm (Oracle #3 `6A80`) | — | Applet Agent cập nhật Contract nếu cần (Backend không sửa Contract) |

## 5. Kế hoạch VERIFY_PIN (INS 20) + GET_INFO (INS 30) (Spec §6.4, §9.2)

- `POST /card-sessions/{id}/verify-pin {pin}` → `{verified, pinTriesLeft?}`. Không log body, không lưu PIN.
- `GET /card-sessions/{id}/profile` → GET_INFO trên **cùng** kết nối; decode 100B (Oracle #8 so khớp đủ 100 byte).

| SW | Xử lý | Bằng chứng Oracle |
|---|---|---|
| VERIFY `9000` | `{verified:true}` | #7 |
| VERIFY `63Cx` | 422 `CARD_PIN_INCORRECT` + `triesLeft=x`; không tự gửi lại | #86–87 |
| VERIFY `6983` | 409 `CARD_PIN_BLOCKED`; GET_STATUS phân biệt `02` / `03` | #88, #102 |
| VERIFY `6700` / `6A80` | 422 (PIN sai định dạng — Backend validate trước nên không nên xảy ra) | #17–18 |
| GET_INFO `6982` | 409 `CARD_PIN_NOT_VERIFIED` (phiên đã reset/hết hạn) | #73, #81 |
| GET_INFO `6983` | thẻ destroyed | #101 |
| Mất phản hồi sau VERIFY | Phiên bị huỷ; mở phiên mới, GET_STATUS để biết `pinTriesLeft`; không gửi lại PIN tự động | — |

VERIFY_PIN không thuộc CHECK `chk_operations_type` ⇒ không ghi `card_operations` (không đổi schema); chỉ đồng bộ snapshot tries từ GET_STATUS.

## 6. Bằng chứng Applet (Oracle, chưa phải JCIDE)

`APPLET_IMPLEMENTATION_STATUS.md` (17:18): 9 INS — Built CAP 2.2.2 (SHA-256 `E47B202B…F468`), **Tested: Oracle T=1 PASS**, Integrated: chưa. Backend đã đưa 4 response GET_STATUS thật (#5, #9, #89, #100) vào `CardGatewayTest`. Lưu ý Applet: ở state `03`, `pinTriesLeft` là lượt thật của OwnerPIN (có thể ≠ 0) — Backend dựa vào `state`, không suy từ tries.

## 7. Cần chốt / cần Applet Agent hoặc người dùng

1. ~~Bật PC/SC trong JCIDE + PoC SELECT/GET_STATUS~~: PASS 03/12.
2. Chạy lại phần ghi của bộ vector Oracle trên **JCIDE/JAVACOS** (đã có T=1, ATR, instance AID `F04C49420001`).
3. C-03 (131 byte trên JCIDE): xem §4.6 O-2, có cách kiểm tra không đổi thẻ, chờ người dùng cho phép.
4. **OD-07:** người dùng đã định hướng Backend sinh CardID bằng `SecureRandom` (§4.3 bước 3); Spec §6.5 cần cập nhật.
5. PIN do sinh viên nhập; PUK do Backend sinh và hiển thị một lần. Rủi ro mất PUK khi mất response: §4.4 (O-4).
6. `birthDate = 00000000`: Applet không kiểm tra nên chấp nhận về kỹ thuật; chờ chốt ngữ nghĩa (§4.6 O-1).
7. **OD-01 / §10:** JCIDE cho một thẻ ảo mỗi reader → chưa có cách giữ nhiều thẻ độc lập; ISSUE cho nhiều sinh viên phụ thuộc PoC này.
8. **OD-04:** tên ErrorCode (Backend `INVALID_CREDENTIALS`, `CARD_NOT_PRESENT`… vs Spec đề xuất `AUTH_INVALID_CREDENTIALS`, `CARD_INSTANCE_UNAVAILABLE`…) cần Android + Backend chốt.
