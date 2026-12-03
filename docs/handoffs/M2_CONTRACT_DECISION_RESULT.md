# M2A — CONTRACT REVIEW & DECISION HANDOFF

> **Ngày:** 2026-12-03 · **Trạng thái contract:** `REST_API_CONTRACT_M2_DRAFT.md` = **DRAFT, chưa freeze**. **M2 CHƯA PASS.**
> 13 quyết định M2-D1…D13 = **PENDING PROJECT LEAD APPROVAL**. Backend không tự duyệt quyết định nào.
> Lượt này **chỉ đọc và đối chiếu**: không sửa code, không sửa contract M2, không đổi schema/APDU Contract, không restart Backend, không dùng JCIDE, không gửi APDU nào.

## 1. Xác nhận file

| Mục | Kết quả |
|---|---|
| `C:\Users\Acer\IdeaProjects\SmartLibrary\docs\contracts\REST_API_CONTRACT_M2_DRAFT.md` | **Tồn tại**, 16.564 byte, đã commit trong `9c5f591` (local, không push), working tree sạch |
| Source M2 | Cùng commit `9c5f591`: `card/issue/*`, `CardSessionService.verifyPin/profile`, `CardSessionController`, `CardIssueController` |
| Test M2 | 200 chạy · 192 pass · 0 fail · 8 skip (Simulator opt-in). Toàn bộ bằng **FakeApduTransport**, chưa có REST E2E trên JCIDE |
| Backend đang chạy | PID 41540 = bản **trước** M2 (`ab5b207`). **4 endpoint M2 chưa có trên server đang chạy.** Không restart trong lượt này |

## 2. Đối chiếu contract ↔ Master Spec ↔ APDU Contract ↔ source

### 2.1 Độ phủ của contract (kiểm từng mục với source)

| Mục | issue | reconcile | verify-pin | profile |
|---|---|---|---|---|
| Method + path | ✅ | ✅ | ✅ | ✅ |
| Role + SecurityConfig | ✅ ADMIN | ✅ ADMIN | ✅ ADMIN (`/card-sessions/**`) | ✅ ADMIN |
| Session ownership (phiên người khác → 404) | ✅ `sessions.readerName` trước mọi APDU | ✅ qua `sessions.use` | ✅ | ✅ |
| Request JSON khớp record | ✅ `IssueCardRequest` | ✅ `ReconcileIssueRequest` | ✅ `VerifyPinRequest` | không body |
| Response JSON khớp record | ✅ `IssueCardResponse` (14 field) | ✅ cùng DTO | ✅ `VerifyPinResponse` (5 field) | ✅ `CardProfileResponse` (8 field) |
| HTTP status + ErrorCode | ✅ (§1.3) | ✅ (§2) | ✅ (§3) | ✅ (§4) |
| Replay / UNKNOWN | ✅ bảng §1.4 | ✅ | không áp dụng (không ghi) | không áp dụng |

**Mẫu JSON trong contract lấy từ test Fake** (giá trị thật của code, thẻ giả). Chưa có mẫu từ JCIDE.

### 2.2 Sai lệch / thiếu sót tìm thấy (chưa sửa: giữ nguyên contract theo yêu cầu)

| # | Vị trí | Chi tiết | Mức |
|---|---|---|---|
| A-1 | Contract §1.3 dòng `CARD_NOT_BLANK` "không ghi journal" | Đúng với kiểm tra fail-fast. Nhưng nếu thẻ đổi trạng thái giữa lần kiểm đầu và lần guard trong unit ISSUE (race), operation đã được tạo → `FAILED NOT_SENT`, có `details.operationId` | Nhỏ |
| A-2 | Contract §1.1 `expiresOn` "sau hôm nay (UTC)" | Code kiểm hai lớp: `@Future` (múi giờ máy, ICT) trả `fieldErrors`; kiểm trong service (UTC, +10 năm) chỉ có `message`, không có `fieldErrors`. Có thể lệch quanh nửa đêm | Nhỏ |
| A-3 | Contract §1.2 | Khi replay: `chip = null`, `truncatedFields = []`. Contract mới nói rõ phần `truncatedFields` | Nhỏ |
| A-4 | **Master Spec §4.2 + §4.3**: "DTO response không có … PIN/PUK", "không gửi ngược PIN/PUK" | **Response ISSUE trả `puk`**: mâu thuẫn trực tiếp với Spec. Hệ quả của việc Backend tự sinh PUK (M2-D2) | **Lớn** |
| A-5 | **Master Spec §6.5 + §9.3 bước 1**: request có `initialPuk`, "Admin … nhập PIN/PUK ban đầu" | Backend tự sinh PUK, request **không** có `puk` | **Lớn** |
| A-6 | **Master Spec §7.4**: "trả validation error có ý nghĩa, không cắt lén dữ liệu" | Backend **cắt** họ tên/lớp quá dài và báo `truncatedFields` (không lén, nhưng vẫn cắt và ghi lên chip) | **Trung bình** |
| A-7 | Master Spec §6.5: request có `cardUid`, `policy` | Backend sinh `cardUid`, policy cố định | Trung bình (M2-D1, D6) |
| A-8 | Master Spec §5.5: `POST /reconciliation/cards/{cardId}/check` (P1) | Backend làm `POST /cards/operations/{operationId}/reconcile` | Trung bình (M2-D10) |
| A-9 | Master Spec §4.3 đề xuất `CARD_PUK_BLOCKED` | Backend dùng `CARD_DESTROYED` | Nhỏ (M2-D9) |
| A-10 | Master Spec §5.3/§5.6: verify-pin/profile "Session owner/ADMIN", STUDENT "own card + session" | Chỉ ADMIN chủ phiên | Trung bình (M2-D12) |
| A-11 | APDU Contract | Khớp: INS, Lc `83`, offset 131 B, profile 100 B, `Le=64`, `Le=0B`, BCD, policy `050E07D00000C350`, SW `63Cx/6982/6983/6985/6A80`. Applet (source hiện tại) cho GET_STATUS chạy trên thẻ DESTROYED, nên `CARD_DESTROYED` đạt được | ✅ |

A-4, A-5, A-6 là lý do chính để **issue/reconcile phải chờ duyệt** (§5).

## 3. Làm rõ các điểm ưu tiên

### 3.1 Backend hay Admin sinh PUK?
- **Master Spec:** Admin nhập (§6.5 `initialPuk`, §9.3 bước 1), và response không trả PUK (§4.2, §4.3).
- **Code hiện tại:** Backend sinh (`PukGenerator`, `SecureRandom`) và trả trong response. Đây là đề xuất cũ D-2 của Backend, **chưa từng được duyệt**.
- **Hệ quả:** khi Backend sinh PUK, người duy nhất biết PUK là người nhận response. Mất response thì mất PUK. `PukEscrow` sinh ra chỉ để vá rủi ro này.

### 3.2 "Hiển thị một lần" khác gì "replay trong RAM 10 phút"?

| | Hiển thị đúng một lần (`puk-replay-window=0`) | Replay RAM 10 phút (mặc định hiện tại) |
|---|---|---|
| PUK rời Backend | 1 lần, trong response 201 | 201, và mỗi lần retry cùng key hoặc reconcile thành công trong 10 phút |
| Mất response | **Mất PUK vĩnh viễn** | Retry cùng key trong 10 phút → nhận lại (`REPLAY`) |
| PUK nằm ở đâu | Chỉ trên chip + màn hình Android | Thêm: RAM JVM (`char[]`, xoá khi hết hạn, khi FAILED, khi shutdown); không MySQL, không log |
| Ai nhận lại | — | Chỉ ADMIN đã phát hành (so `actorUserId`) |
| Rủi ro | Mất PUK do mạng | PUK nằm 10 phút trong RAM (heap dump/debugger); ADMIN bị lộ mật khẩu Basic trong 10 phút → lộ PUK |

### 3.3 Mất PUK khi Backend restart hoặc quá 10 phút
- `PukEscrow` chỉ ở RAM. Restart hoặc quá 10 phút → `pukDelivery=UNAVAILABLE`, **không có cách lấy lại**.
- Thẻ vẫn ACTIVE, đăng nhập bằng PIN bình thường. Nhưng nếu PIN bị khoá thì **UNBLOCK không làm được**, và **RENEW_CARD không làm được** (cần PUK).
- Quy trình khắc phục duy nhất hiện có về lý thuyết là thu hồi thẻ và phát hành thẻ mới. **Chưa có API revoke**, và chính sách thu hồi/cấp lại là OD-06 (Project Lead).
- Nếu chọn PUK do client nhập/sinh (§4, M2-D2 đề xuất), vấn đề này biến mất, vì client biết PUK **trước** khi gửi.

### 3.4 DOB null: `00000000` hay bắt buộc DOB?
- Schema cho phép `students.date_of_birth NULL`. Master Spec không quy định trường hợp rỗng.
- Applet source không validate BCD ngày sinh (không có code parse DOB), nên `00000000` sẽ được lưu nguyên và trả nguyên.
- **Chưa kiểm trên JCIDE:** lần ISSUE thật của Applet dùng DOB `20041203`.
- Backend decode `00000000` thành `null` (test). Chi tiết ở M2-D4.

### 3.5 CardID uniqueness
- 8 byte `SecureRandom`, loại `00×8`, kiểm `existsByCardUid` tối đa 5 lần trước khi INSERT. `uq_cards_card_uid` là chốt cuối (race → 409 `DATA_CONFLICT`, không gửi APDU).
- Không trùng với thẻ đã có trên chip ngoài DB? Backend chỉ kiểm MySQL. Thẻ test `F102030405060708` của Applet **không có** dòng trong `cards`. Với 64 bit ngẫu nhiên, xác suất sinh trùng là không đáng kể. ISSUE cũng chỉ ghi lên thẻ BLANK, nên không ghi đè thẻ khác.

### 3.6 Chính sách UNKNOWN / NOT_SENT / FAILED

| Kết cục | Bằng chứng | Thẻ | Slot sinh viên | Được thử lại? |
|---|---|---|---|---|
| `SUCCEEDED` | SW 9000 | đã phát hành | giữ | — |
| `FAILED REJECTED` | SW ≠ 9000 (Contract: lệnh lỗi không đổi trạng thái) | không đổi | giải phóng | Có, **key mới** |
| `FAILED NOT_SENT` | transport báo `NOT_SENT`, hoặc lỗi trước khi `transmit` | không đổi | giải phóng | Có, key mới |
| `UNKNOWN` | đã có thể tới thẻ, không có SW | **không biết** | giữ (chặn thẻ thứ hai) | **Không.** Chỉ reconcile bằng GET_STATUS |

Request chết giữa chừng: `PREPARED` → `FAILED NOT_SENT`, `IN_FLIGHT` → `UNKNOWN` (ở lần replay hoặc reconcile kế tiếp). ISSUE_CARD **không bao giờ** được gửi lần hai cho cùng operation (test đếm APDU).

### 3.7 Endpoint reconcile mới
- Cần vì Master Spec §9.3 bước 6 yêu cầu đối soát UNKNOWN bằng GET_STATUS, nhưng §5.3 không có endpoint cho việc này. §5.5 chỉ có `/reconciliation/cards/{cardId}/check` (P1, tổng quát).
- Giới hạn: mọi thẻ BLANK đều báo CardID `0000000000000000`, nên Backend **không phân biệt được hai thẻ BLANK**. Muốn kết luận "không áp dụng" phải có `sameCardConfirmed=true` từ ADMIN. Xác nhận sai (thẻ khác) → hệ thống ghi FAILED trong khi thẻ thật có thể đã ACTIVE ("thẻ mồ côi"). Thẻ mồ côi này vẫn có CardID duy nhất trong DB (dòng FAILED giữ `card_uid`), nên không ai phát hành trùng CardID.

### 3.8 VERIFY_PIN / GET_INFO trên thẻ ACTIVE chưa có dòng `cards` trong MySQL?
**Có, Backend làm được.** Đã kiểm trong source và test:
- `POST /card-sessions` không cần `cardId`. Tra MySQL theo CardID chỉ để điền `status.cardId/studentId` (`null` nếu không có).
- `verifyPin` và `profile` (`CardSessionService.onBoundCard`) **không đọc MySQL**. Chúng chỉ dùng GET_STATUS, VERIFY_PIN, GET_INFO trên chip.
- `CardPinIntegrationTest` (8/8 PASS) dùng đúng CardID `F102030405060708` và **không tạo dòng `cards`**.
- Thực tế: thẻ ACTIVE của Applet đọc được qua REST, với điều kiện (1) Backend đã restart bản M2, (2) có PIN của thẻ test (Applet đã che trong báo cáo), (3) reader được giao. Mỗi lần nhập sai PIN trừ một lượt.
- **Câu hỏi bổ sung cho Project Lead (Q-A, ngoài 13 mục):** có nên chặn đọc thẻ "lạ" (không có trong MySQL) không?
  - Hiện tại cho phép, để chẩn đoán và đọc thẻ test.
  - Phương án khác: trả 409 `CARD_NOT_REGISTERED`, hoặc thêm `registered: false` trong response.
  - Backend đề xuất: giữ cho phép cho tới khi có revoke/đối soát.

### 3.9 Bảo mật PIN/PUK và hồ sơ bảo vệ

| Mục | Hiện trạng | Rủi ro còn lại |
|---|---|---|
| PIN trong request | `char[]`, xoá sau dùng, `toString` che, lỗi validation không echo (test) | Bộ đệm HTTP/Jackson có thể còn bản sao ngắn hạn. Dev dùng HTTP cleartext `10.0.2.2` (Spec §4.1: production bắt buộc HTTPS) |
| PIN/PUK trong APDU | `CommandApdu` `sensitive` + `wipe()`; log chỉ in INS/độ dài | — |
| PUK lưu trữ | Không MySQL, không log; RAM ≤ 10 phút | §3.2 |
| PUK trong response | `Cache-Control: no-store`; DTO `toString` che | **Trái Spec §4.2/§4.3** (A-4) |
| Hồ sơ bảo vệ | Chỉ trả sau VERIFY 9000 trên **cùng phiên**. Chưa verify → không gửi GET_INFO. Thẻ trả `6982` → xoá cờ. Profile không log. Spring Security thêm header no-cache mặc định | Cờ `pinVerified` ở RAM. Chip vẫn là nơi quyết định |
| Log | Test `OutputCaptureExtension`: log không chứa PIN/PUK | — |

### 3.10 Giới hạn một instance
- `PukEscrow` và claim idempotency (`inProgress`) nằm trong RAM của **một** JVM. Card session cũng vậy, và reader PC/SC vốn chỉ gắn với một máy.
- Hai instance Backend sẽ có hai rủi ro:
  - (a) Hai request cùng key ở hai node: `uq_operations_idempotency` vẫn chặn INSERT thứ hai (409 `DATA_CONFLICT`), nhưng một request có thể đánh dấu `PREPARED/IN_FLIGHT` của node kia là "bỏ dở" → sai FAILED/UNKNOWN.
  - (b) Node khác không có PUK để replay.
- Kiến trúc hiện tại là một máy Backend gắn một reader, nên đây là giới hạn được ghi nhận, không phải lỗi hiện tại. Nếu sau này cần nhiều instance: dùng lease/claim trong DB, và bỏ escrow (xem M2-D2/D3).

## 4. Bảng quyết định M2-D1 … M2-D13

> Tất cả: **Trạng thái = PENDING PROJECT LEAD APPROVAL.** "Đề xuất" là khuyến nghị của Backend, không phải quyết định.

### M2-D1 — Nguồn sinh và tính duy nhất của CardID (OD-07, D-1)
| Mục | Nội dung |
|---|---|
| Vấn đề | Ai sinh CardID 8 byte; đảm bảo duy nhất thế nào |
| Master Spec | OD-07 mở; §6.5 ví dụ client gửi `cardUid` nhưng ghi "cần xác minh nguồn sinh" |
| Backend đang làm | `SecureRandom` 8 B, loại `00×8`, kiểm DB 5 lần + `uq_cards_card_uid`; client không gửi |
| Thay thế | (a) Client gửi `cardUid`; (b) tuần tự / prefix cơ sở (`F1…`) |
| Ưu/nhược | Ngẫu nhiên: không lộ số lượng thẻ, không phụ thuộc client, xác suất trùng không đáng kể. (a): client có thể gửi trùng hoặc đoán được. (b): dễ đọc nhưng lộ số lượng và cần bộ đếm DB |
| Đề xuất | Giữ phương án hiện tại |
| Ảnh hưởng | Android: không gửi `cardUid`, đọc từ response. Backend: không đổi. Applet: không đổi (nhận 8 B raw) |
| Trạng thái | PENDING PROJECT LEAD APPROVAL |

### M2-D2 — Ai cung cấp PIN và PUK ban đầu (D-2)
| Mục | Nội dung |
|---|---|
| Vấn đề | PIN: sinh viên nhập (thống nhất). PUK: Backend sinh hay Admin/Android cung cấp |
| Master Spec | §6.5 `initialPin` + `initialPuk` trong request; §9.3 "Admin … nhập PIN/PUK ban đầu (không lưu chúng)"; §4.2/§4.3 response **không** chứa PIN/PUK |
| Backend đang làm | Backend sinh PUK, trả trong response 201 (**trái Spec §4.2/§4.3, §6.5**) |
| Thay thế | (a) Admin gõ PUK 8 số; (b) **Android sinh PUK bằng `SecureRandom`, hiển thị cho sinh viên ghi lại, rồi gửi trong request**; (c) giữ Backend sinh |
| Ưu/nhược | (c): PUK mạnh, client đơn giản; nhưng mất response = mất PUK, cần escrow, trái Spec. (a): đúng Spec, client biết PUK trước khi gửi; nhưng người gõ có thể chọn PUK yếu/lặp. (b): đúng Spec, PUK mạnh, client biết trước nên không mất khi mất response; nhưng Android phải sinh và giữ PUK cho các lần retry cùng key |
| Đề xuất | **(b)**, kèm Backend validate 8 chữ số và từ chối mẫu yếu (8 chữ số giống nhau, dãy tăng/giảm). Chọn (b) thì bỏ được `PukEscrow` và `pukDelivery`, response không chứa PUK |
| Ảnh hưởng | Android: sinh và hiển thị PUK trước khi gửi, giữ cho retry, không lưu bền. Backend: thêm `puk` (`char[]`) vào request, bỏ escrow và `puk/pukDelivery` khỏi response (sửa nhỏ, có test). Applet: không đổi |
| Trạng thái | PENDING PROJECT LEAD APPROVAL |

### M2-D3 — Cửa sổ replay PUK trong RAM
| Mục | Nội dung |
|---|---|
| Vấn đề | Có giữ PUK tạm để trả lại khi mất response không |
| Master Spec | Không có; §3.2/"Không được": không lưu PIN/PUK vào CSDL/log (RAM không bị cấm rõ) |
| Backend đang làm | RAM 10 phút, chỉ cho ADMIN phát hành; `0` = tắt |
| Thay thế | (a) `0` (một lần); (b) rút ngắn 2–5 phút; (c) bỏ hẳn nhờ M2-D2(b) |
| Ưu/nhược | Xem §3.2, §3.3, §3.10 |
| Đề xuất | Nếu duyệt M2-D2(b): **bỏ** (không cần). Nếu giữ M2-D2(c): giữ RAM nhưng rút xuống **5 phút** và ghi rõ quy trình mất PUK |
| Ảnh hưởng | Android: xử lý `REPLAY/UNAVAILABLE` (nếu còn). Backend: cấu hình hoặc xoá code. Applet: không |
| Trạng thái | PENDING PROJECT LEAD APPROVAL |

### M2-D4 — Ngày sinh rỗng (D-3)
| Mục | Nội dung |
|---|---|
| Vấn đề | Sinh viên chưa có DOB thì ghi gì vào 4 byte BCD |
| Master Spec | §7.4: BCD `YYYYMMDD`; không nói về rỗng. Schema cho NULL |
| Backend đang làm | `00000000`; đọc lại thành `null` |
| Thay thế | (a) Bắt buộc DOB hợp lệ trước khi phát hành (422); (b) giá trị giả `19000101` |
| Ưu/nhược | `00000000`: không chặn nghiệp vụ, dễ nhận biết; nhưng chưa kiểm trên JCIDE, và nếu sau này Applet validate BCD thì có thể lỗi. (a): dữ liệu chip luôn đầy đủ, nhưng chặn phát hành khi hồ sơ thiếu. (b): dữ liệu sai trông như thật, **không nên** |
| Đề xuất | `00000000`, điều kiện Applet Agent xác nhận (O-1) và Android hiển thị "chưa có". Nếu Applet không chấp nhận → (a) |
| Ảnh hưởng | Android: `birthDate` có thể `null`. Backend: không đổi (hoặc thêm 422 nếu chọn a). Applet: xác nhận không validate DOB |
| Trạng thái | PENDING PROJECT LEAD APPROVAL |

### M2-D5 — Văn bản quá dài / Unicode
| Mục | Nội dung |
|---|---|
| Vấn đề | Họ tên > 48 B, lớp > 32 B UTF-8; dạng Unicode |
| Master Spec | APDU §3.2 "cắt theo byte UTF-8"; **§7.4 "trả validation error có ý nghĩa, không cắt lén"** |
| Backend đang làm | NFC → cắt ở ranh giới ký tự → ghi chip + `truncatedFields` |
| Thay thế | (a) 422 `CARD_PROFILE_NOT_ENCODABLE` + tên trường + số byte; (b) cắt chỉ khi request có `allowTruncation: true` |
| Ưu/nhược | Hiện tại: không chặn, nhưng chip lưu tên khác MySQL và ADMIN chỉ biết sau khi đã ghi (không đảo ngược). (a): đúng §7.4, dữ liệu nhất quán; phải sửa hồ sơ hoặc viết tắt. (b): linh hoạt, nhưng thêm field |
| Đề xuất | **(a)** mặc định (đúng Spec); có thể bổ sung (b) sau. Giữ NFC (không đổi hiển thị, tiết kiệm byte) |
| Ảnh hưởng | Android: hiển thị lỗi theo trường. Có thể kiểm trước bằng số byte UTF-8 (không thay thế kiểm của Backend). Backend: sửa `IssueProfiles` (nhỏ). Applet: không |
| Trạng thái | PENDING PROJECT LEAD APPROVAL |

### M2-D6 — Policy mượn ghi lên thẻ
| Mục | Nội dung |
|---|---|
| Vấn đề | Client có được gửi `policy` không |
| Master Spec | §6.5 request có `policy`; APDU §3.1 mặc định `05 0E 07D0 0000C350` |
| Backend đang làm | Cố định mặc định, bỏ qua client |
| Thay thế | (a) Cho phép `policy` tuỳ chọn, validate range; (b) cấu hình server (`application.yaml`) |
| Ưu/nhược | Cố định: một chính sách cho mọi thẻ, Android không cần UI, tránh admin đặt sai. (a): đúng ví dụ Spec, nhưng mỗi thẻ có thể khác nhau, khó quản lý. (b): đổi được mà không đổi API |
| Đề xuất | Cố định, kèm (b): đọc từ cấu hình server, mặc định Spec |
| Ảnh hưởng | Android: không gửi `policy`. Backend: (b) thay đổi nhỏ. Applet: không |
| Trạng thái | PENDING PROJECT LEAD APPROVAL |

### M2-D7 — Hạn thẻ `expiresOn`
| Mục | Nội dung |
|---|---|
| Vấn đề | Bắt buộc? Khoảng hợp lệ? Múi giờ? |
| Master Spec | §6.5 có `expiresOn`; OD-08 (UTC vs múi giờ thư viện) mở |
| Backend đang làm | Bắt buộc, > hôm nay UTC, ≤ +10 năm (A-2: `@Future` dùng múi giờ máy) |
| Thay thế | (a) Mặc định = hôm nay + N năm nếu vắng; (b) theo ngày "Asia/Ho_Chi_Minh" |
| Ưu/nhược | Bắt buộc: rõ ràng, nhưng Android phải có date picker. (a): tiện, nhưng ẩn giả định. (b): đúng ngày người dùng thấy, cần chốt OD-08 |
| Đề xuất | Bắt buộc. So "hôm nay" theo **Asia/Ho_Chi_Minh** (thống nhất cả hai lớp kiểm, sửa A-2). Trần +10 năm |
| Ảnh hưởng | Android: date picker, gửi `YYYY-MM-DD`. Backend: sửa nhỏ kiểm ngày. Applet: không (chưa kiểm hạn khi chưa có BORROW) |
| Trạng thái | PENDING PROJECT LEAD APPROVAL |

### M2-D8 — Idempotency key (D-6)
| Mục | Nội dung |
|---|---|
| Vấn đề | Body hay header; định dạng; phạm vi so khớp |
| Master Spec | §4.2 "`X-Idempotency-Key` **hoặc** trường `idempotencyKey`"; §6.5 field |
| Backend đang làm | Body, `^[A-Za-z0-9._:-]{8,80}$`, so ADMIN + `studentId` + `expiresOn` |
| Thay thế | Header `X-Idempotency-Key` |
| Ưu/nhược | Body: khớp §6.5, một chỗ cho mọi dữ liệu request. Header: quy ước HTTP phổ biến, nhưng Retrofit phải truyền riêng |
| Đề xuất | Giữ body; Android dùng UUID mới cho mỗi lần bấm "Phát hành", giữ nguyên khi retry |
| Ảnh hưởng | Android: sinh và giữ key. Backend: không. Applet: không |
| Trạng thái | PENDING PROJECT LEAD APPROVAL |

### M2-D9 — HTTP status và tên ErrorCode
| Mục | Nội dung |
|---|---|
| Vấn đề | Mã HTTP cho UNKNOWN, FAILED replay, lỗi PIN; tên mã |
| Master Spec | §4.2 danh sách status; §4.3 tên đề xuất (`CARD_PIN_NOT_VERIFIED`, `CARD_PIN_BLOCKED`, `CARD_PUK_BLOCKED`, `CARD_OPERATION_UNKNOWN`, `CARD_NOT_ISSUED`…); D-5: giữ tên Backend |
| Backend đang làm | UNKNOWN 502; replay FAILED 422; PIN sai 422 + `pinTriesLeft`; PIN khoá/chưa verify/chưa phát hành/destroyed 409; **không dùng 401/403** cho PIN; `CARD_DESTROYED` |
| Thay thế | (a) UNKNOWN → 202/409; (b) PIN sai → 401/403; (c) đổi `CARD_DESTROYED` → `CARD_PUK_BLOCKED` theo Spec |
| Ưu/nhược | 401/403 sẽ làm Android nhầm với hết phiên HTTP Basic (Android coi mọi 401 là hết phiên), **không nên**. 502 cho UNKNOWN: cổng ngoài (thẻ) không trả kết quả xác định. 202 gây hiểu nhầm là đã chấp nhận |
| Đề xuất | Giữ hiện tại; cân nhắc (c) cho khớp Spec |
| Ảnh hưởng | Android: switch theo `error.code`. Backend: (c) đổi tên enum (nhỏ). Applet: không |
| Trạng thái | PENDING PROJECT LEAD APPROVAL |

### M2-D10 — Endpoint reconcile
| Mục | Nội dung |
|---|---|
| Vấn đề | Cách giải quyết ISSUE `UNKNOWN` |
| Master Spec | §9.3 bước 6 (GET_STATUS); §5.5 `POST /reconciliation/cards/{cardId}/check` (P1) |
| Backend đang làm | `POST /cards/operations/{operationId}/reconcile {sessionId, sameCardConfirmed}` |
| Thay thế | (a) Gộp vào `/reconciliation/cards/{cardId}/check` theo §5.5; (b) chỉ xử lý thủ công trong DB |
| Ưu/nhược | Hiện tại: gắn với operation cụ thể, chỉ đọc, idempotent, đã test. (a): khớp catalog Spec nhưng tổng quát hơn, chưa thiết kế phần receipt/counter. (b): không có UI, dễ sai, không audit |
| Đề xuất | Giữ endpoint hiện tại cho M2 (ISSUE). Khi làm §5.5, cho `/reconciliation/...` gọi lại cùng service. Bắt buộc `sameCardConfirmed` với thẻ BLANK |
| Ảnh hưởng | Android: màn hình "Đối soát" khi gặp 502 `CARD_OPERATION_UNKNOWN`. Backend: không đổi. Applet: không |
| Trạng thái | PENDING PROJECT LEAD APPROVAL |

### M2-D11 — Biểu diễn `NOT_SENT` trong DB
| Mục | Nội dung |
|---|---|
| Vấn đề | Schema `card_operations.status` không có `NOT_SENT` |
| Master Spec | §7.3 enum theo SQL v1.1 (`PREPARED, IN_FLIGHT, SUCCEEDED, FAILED, UNKNOWN, RECONCILED`) |
| Backend đang làm | `FAILED` + `failure_reason` bắt đầu `NOT_SENT:` (cũng `REJECTED:`, `NOT_APPLIED:`) |
| Thay thế | Thêm `NOT_SENT` vào CHECK constraint (đổi schema, migration) |
| Ưu/nhược | Hiện tại: không đổi schema; truy vấn cần `LIKE 'NOT_SENT:%'`. Thêm enum: rõ ràng nhưng phải đổi schema và review DDL |
| Đề xuất | Giữ hiện tại (không đổi schema). API trả `failureReason` để Android phân biệt |
| Ảnh hưởng | Android: đọc tiền tố `failureReason` nếu cần. Backend: không. Applet: không |
| Trạng thái | PENDING PROJECT LEAD APPROVAL |

### M2-D12 — Ai dùng card session (verify-pin/profile)
| Mục | Nội dung |
|---|---|
| Vấn đề | STUDENT có được mở phiên/đọc thẻ của mình |
| Master Spec | §5.3 "Session owner/ADMIN"; §5.6 STUDENT "Own card + session, dữ liệu chip sau PIN" |
| Backend đang làm | Chỉ ADMIN; phiên chỉ chủ phiên dùng |
| Thay thế | Cho STUDENT mở phiên khi CardID ∈ thẻ của chính mình (tra MySQL sau GET_STATUS) |
| Ưu/nhược | Hiện tại: đơn giản, khớp mô hình quầy (một reader ở quầy). Mở cho STUDENT: khớp §5.6, nhưng một reader chung cho mọi người, phải chặn thẻ không có trong DB (Q-A) |
| Đề xuất | Giữ ADMIN-only cho M2; xem lại khi có nhu cầu tự phục vụ |
| Ảnh hưởng | Android: màn Card Reader chỉ ở vai trò ADMIN. Backend: không. Applet: không |
| Trạng thái | PENDING PROJECT LEAD APPROVAL |

### M2-D13 — `error.details` trong envelope
| Mục | Nội dung |
|---|---|
| Vấn đề | Trả số liệu máy đọc (`pinTriesLeft`, `operationId`…) trong lỗi |
| Master Spec | §4.3 envelope `{code, message, requestId}`; OD-04 mở |
| Backend đang làm | Thêm `details` (bỏ khi rỗng, tương thích ngược, không chứa secret) |
| Thay thế | (a) Chỉ `message` (Android parse chuỗi); (b) trả 200 `{verified:false, pinTriesLeft}` cho PIN sai |
| Ưu/nhược | `details`: có kiểu, không phải parse. (a): mong manh. (b): mất ngữ nghĩa HTTP; UNKNOWN vẫn cần `operationId` |
| Đề xuất | Giữ `details` |
| Ảnh hưởng | Android: thêm `Map<String,Object> details` (hoặc field cụ thể) vào DTO lỗi chung. Backend: không. Applet: không |
| Trạng thái | PENDING PROJECT LEAD APPROVAL |

### Tóm tắt đề xuất của Backend

| ID | Đề xuất | Cần đổi code nếu duyệt đề xuất? |
|---|---|---|
| D1 | Giữ | Không |
| D2 | **Android sinh PUK, gửi trong request; response không trả PUK** | **Có** (Backend + Android) |
| D3 | Bỏ escrow (nếu D2 theo đề xuất) | Có (xoá) |
| D4 | `00000000` sau khi Applet xác nhận O-1 | Không |
| D5 | **422 thay vì cắt** | **Có** (nhỏ) |
| D6 | Cố định, đọc từ cấu hình | Nhỏ |
| D7 | Bắt buộc, theo ngày Asia/Ho_Chi_Minh | Nhỏ |
| D8 | Giữ body | Không |
| D9 | Giữ; cân nhắc `CARD_PUK_BLOCKED` | Tuỳ chọn |
| D10 | Giữ | Không |
| D11 | Giữ | Không |
| D12 | Giữ ADMIN-only | Không |
| D13 | Giữ | Không |

## 5. Android: tích hợp ngay hay chờ duyệt

| Phần | Trạng thái | Lý do |
|---|---|---|
| `error.details` trong DTO lỗi chung | **Làm ngay** | Tương thích ngược, không phụ thuộc quyết định lớn |
| `POST /card-sessions/{id}/verify-pin` | **Làm ngay (Retrofit + UI)**, có thể đổi tên mã nhỏ (D9) | Theo sát Spec §6.4 (superset `{verified:true,…}`); không có quyết định mở ảnh hưởng request/response |
| `GET /card-sessions/{id}/profile` | **Làm ngay** | Spec §6.4/§9.2; `birthDate` có thể null |
| Mã lỗi PIN (`CARD_PIN_INCORRECT`/`BLOCKED`/`NOT_VERIFIED`/`NOT_ISSUED`/`DESTROYED`) | Làm ngay, chú ý D9(c) | Chỉ có thể đổi tên `CARD_DESTROYED` |
| `POST /cards/issue` | **Chờ duyệt** D2, D3, D5, D7 (request/response sẽ đổi nếu duyệt đề xuất: thêm `puk`, bỏ `puk`/`pukDelivery` trong response, `truncatedFields` → 422) | A-4/A-5/A-6 trái Spec |
| `POST /cards/operations/{id}/reconcile` | **Chờ duyệt** D10 | Endpoint ngoài Spec |
| Chạy thật với server | **Chờ** Backend restart bản M2 (lượt sau, khi được yêu cầu) | Server PID 41540 chưa có endpoint M2 |
| Thử thật VERIFY/profile trên thẻ `F102030405060708` | Chờ reader được giao + PIN thẻ test từ Applet Agent | §3.8 |

## 6. Hướng dẫn Android Agent (READ-ONLY)

1. Đọc trực tiếp từ Backend repository, **không copy, không sửa**:
   - `C:\Users\Acer\IdeaProjects\SmartLibrary\docs\contracts\REST_API_CONTRACT_M2_DRAFT.md`: 4 endpoint, JSON, ErrorCode;
   - `C:\Users\Acer\IdeaProjects\SmartLibrary\docs\contracts\REST_API_CONTRACT_CURRENT.md`: envelope, auth, card session M1;
   - `C:\Users\Acer\IdeaProjects\SmartLibrary\docs\handoffs\M2_CONTRACT_DECISION_RESULT.md`: file này, mục 5.
2. Nguồn sự thật cho DTO là source Backend ở commit `9c5f591`. Nếu cần đối chiếu: `cardgateway/dto/VerifyPinRequest|VerifyPinResponse|CardProfileResponse.java`, `card/issue/IssueCardRequest|IssueCardResponse|ReconcileIssueRequest.java`, `exception/ErrorCode.java`, `common/api/ApiError.java`.
3. Không ghi vào repository Backend. Mọi thay đổi Android nằm trong repository Android (`C:\Users\Acer\AndroidStudioProjects\BookLibarary2`) do Android Agent tự quản. Backend Agent không sửa repository đó.
4. PIN/PUK: dùng `char[]`/`CharArray` nếu được, không log, không lưu SharedPreferences, không đưa vào crash report. Xoá màn hình PUK khi rời đi.
5. Khi contract đổi sau khi Project Lead duyệt, Backend sẽ cập nhật file DRAFT và ghi phiên bản. Android so lại trước khi freeze DTO.

## 7. Trạng thái

| Mục | Trạng thái |
|---|---|
| Contract M2 | DRAFT, **không freeze**, không sửa trong lượt này |
| 13 quyết định | **PENDING PROJECT LEAD APPROVAL** (+ câu hỏi bổ sung Q-A §3.8) |
| M2 | **NOT PASS**: chưa duyệt, chưa REST E2E thật |
| Hành động lượt này | Chỉ đọc source/spec + viết báo cáo này. Không restart, không JCIDE, không APDU, không đổi schema/APDU Contract/Android repo |
