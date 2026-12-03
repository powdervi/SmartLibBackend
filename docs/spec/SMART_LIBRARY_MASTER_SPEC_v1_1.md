# SMART LIBRARY — TÀI LIỆU THIẾT KẾ & HỢP ĐỒNG TÍCH HỢP DÙNG CHUNG

> **Mã tài liệu:** SL-SPEC-001  
> **Phiên bản tài liệu:** 1.0 — *baseline để review, chưa phải toàn bộ giao thức đã được kiểm thử/frozen*  
> **Phiên bản tài liệu:** **1.1** (2026-12-03) — v1.0 + 13 quyết định M2 (M2-D1…D13) đã được Project Lead duyệt. Nội dung v1.0 được **giữ nguyên làm lịch sử**; chỗ thay đổi có khối `[M2 v1.1 — ĐÃ DUYỆT]` ngay sau đoạn gốc. Danh sách đầy đủ: **§16 Change Log**. Hợp đồng REST chi tiết: Backend `docs/contracts/REST_API_CONTRACT_M2_APPROVED.md` (M2 v1.0, FROZEN). APDU Contract **không đổi**.  
> **Ngày tổng hợp:** 02/12/2026 (Asia/Ho_Chi_Minh)  
> **Đối tượng đọc:** Thành viên Android, Spring Boot, Java Card; AI coding agents; người review/test.  
> **Ngôn ngữ:** Tiếng Việt; tên API/class/enum/field theo tiếng Anh.

## CÁCH DÙNG VÀ NGUYÊN TẮC KHÔNG ĐƯỢC BỎ QUA

**Đọc phần quy tắc, mục 0–4 trước khi code.** Sau đó đọc kỹ phần công việc: API (mục 4–6), Database (mục 7 và Phụ lục B), Java Card (mục 8 và Phụ lục A), luồng nghiệp vụ (mục 9), Simulator (mục 10), kế hoạch/test (mục 11–12) và quyết định mở (mục 14).

**Mục lục nhanh:**

| Chương | Nội dung |
|---|---|
| 0–1 | Tổng quan, Admin/Student và phạm vi chức năng |
| 2–3 | Kiến trúc, nguồn dữ liệu, quy tắc nghiệp vụ |
| 4–6 | Basic Auth, HTTP REST API Catalog, DTO mẫu |
| 7 | Database ERD, data dictionary, enums, data formatting |
| 8 | APDU tổng quan + 17 INS + SW |
| 9–10 | Sequence workflows, giao dịch UNKNOWN, nhiều thẻ ảo |
| 11–15 | Roadmap, coding standards, test, change control, open decisions, onboarding Agent |
| Phụ lục A | Toàn bộ APDU Contract v1.0 |
| Phụ lục B | Toàn bộ MySQL DDL 10 bảng v1.1 |
| Phụ lục C | APDU Test Checklist |

**Ký hiệu mức độ chắc chắn:**

- **[CHỐT]**: quyết định kiến trúc của nhóm đã xác lập trong quá trình thiết kế; không tự đổi.
- **[BASELINE]**: hợp đồng kỹ thuật đã soạn để cùng triển khai, **chưa được tất cả thành viên và Simulator xác nhận**. Code không được âm thầm phá vỡ; cần test và phê duyệt trước khi ghi `[CHỐT]`.
- **[ĐỀ XUẤT]**: thiết kế REST endpoint, DTO, bảng phụ hoặc chính sách để nhóm review; **không phải endpoint đã tồn tại**.
- **[HIỆN TRẠNG SOURCE]**: bằng chứng từ source đã cung cấp, tại thời điểm rà soát; không đồng nghĩa build/test/integration pass.
- **[CẦN KIỂM CHỨNG]**: chưa có bằng chứng triển khai, còn thiếu thông số hoặc có xung đột giữa tài liệu và code.

**Quy tắc nguồn sự thật (source of truth):**
1. Quyết định mới được nhóm phê duyệt, có ghi nhận thay đổi.
2. Tài liệu master hiện hành và APDU Contract khi đã được cùng nhóm xác nhận.
3. Code/source và schema **thực tế đang chạy** để xác định tình trạng triển khai (không tự xem nó là thiết kế đúng).
4. `thiet-ke-he-thong.pdf` là nguồn yêu cầu nghiệp vụ và use case quan trọng.
5. `Đặc tả phân tích chi tiết_Thẻ thư viện thông minh.docx` là **tài liệu cũ, chỉ tham khảo** đối với nội dung chưa được xác nhận độc lập.

**Không được:** tự thay đổi AID/INS/offset/SW; dùng mock và báo đã tích hợp; coi một row MySQL là một chip ảo; lưu PIN/PUK/DEK/KEK vào CSDL/log; trả dữ liệu chip bảo vệ trước PIN; coi transaction MySQL có thể rollback commit trên card; tự viết lại yêu cầu theo suy đoán. Các thay đổi ảnh hưởng contract phải có quyết định, version, cập nhật test của **cả Backend & Applet**.

**Tình trạng đầu vào khi soạn tài liệu:** SQL schema 10 bảng đã được người dùng chạy/tạo theo thông tin cung cấp, **chưa kiểm tra live `SHOW CREATE TABLE` trong MySQL của người dùng**. Applet ZIP có 9/17 handler, **chưa xác nhận tất cả hoạt động qua test**. API Spring Boot dưới đây là kế hoạch **chưa kiểm chứng trạng thái code**. Đội Android cần audit source để xác định màn hình nào đã có, mock hay thật.

---

## 0. TÓM TẮT NHANH DÀNH CHO NGƯỜI MỚI / AGENT

**Dự án:** Hệ thống thư viện thông minh dùng thẻ Java Card mô phỏng, không có reader vật lý/NFC trong kiến trúc hiện tại.

**Một Android App**, role `ADMIN` (thủ thư) và `STUDENT` (sinh viên), triển khai bằng **Java + XML Views**. Android chỉ gọi Spring Boot qua **REST/JSON**. **Spring Boot Modular Monolith**, Spring Security **HTTP Basic Auth** (không JWT), MySQL 10 bảng. Backend chứa `CardGateway`, `VirtualCardManager` và transport APDU; kết nối Simulator rồi gửi APDU đến `LibraryApplet`. Applet quản lý PIN/PUK, dữ liệu chip và transaction bên chip.

**Milestone Backend gần nhất:** HTTP Basic `/auth/me`, quản lý user/student, dữ liệu card trong MySQL; chứng minh transport SELECT → GET_STATUS; sau đó ISSUE_CARD, VERIFY_PIN, GET_INFO/SET_INFO, CHANGE_PIN/UNBLOCK, GET_PHOTO/SET_PHOTO.

**Milestone Applet:** audit/chỉnh những phần lệch Contract, test 9 handler hiện tại, viết 8 handler còn thiếu; chứng minh đúng 17 INS và test lỗi.

**Luồng demo cốt lõi tương lai:** Admin mở Card Reader → chọn thẻ ảo → SELECT → GET_STATUS → phát hành/xác thực → mượn/trả/nạp/phạt → receipt/counter → MySQL → đối soát.

**Chỉ tiêu bắt buộc:** mỗi CardID ánh xạ được **một trạng thái thẻ ảo độc lập**. Giải pháp cụ thể phải được kiểm chứng trên JCIDE/JAVACOS/Simulator, chưa chốt transport hay persistence.

---

## 1. PHẠM VI SẢN PHẨM, VAI TRÒ VÀ YÊU CẦU

### 1.1 Vai trò

| Vai trò | Quyền và giới hạn |
|---|---|
| `ADMIN` / Thủ thư | Quản lý người dùng/độc giả/sách; vận hành Card Reader; phát hành thẻ, xử lý mượn/trả, tiền, PUK, thu hồi, đối soát. Không có quyền bỏ qua PIN/PUK do Applet yêu cầu. |
| `STUDENT` / Sinh viên | Đăng nhập, xem dữ liệu **của chính mình** từ MySQL: thẻ, hồ sơ, catalog, sách mượn, lịch sử, số dư/nợ đã đồng bộ; đổi PIN qua đúng thẻ ảo nếu được phép. Không được xem hồ sơ sinh viên khác. |
| `Java Card Applet` | Không phải user/role HTTP. Xác thực PIN/PUK và thi hành các lệnh trên chip theo APDU. |

### 1.2 Chức năng Admin — mã theo tài liệu thiết kế mới

| ID | Nhóm | Chức năng mục tiêu | Nơi chịu trách nhiệm chính |
|---|---|---|---|
| A01 | Tài khoản | Đăng nhập thủ thư | Android + Spring Security + `users` |
| A02 | Độc giả | Thêm/sửa/tìm độc giả | Backend + `students` |
| A03 | Độc giả | Xem độc giả, thẻ, sách mượn, tiền đã đồng bộ | Backend + DB |
| A04 | Tài khoản | Bật/khóa quyền truy cập Android | Backend + `users` |
| B01 | Thẻ | Chọn/gắn thẻ ảo vào reader demo | Backend `VirtualCardManager` |
| B02 | Thẻ | Phát hành thẻ với PIN, PUK, hồ sơ, policy | Applet `ISSUE_CARD`, Backend điều phối |
| B03 | Thẻ | GET_STATUS trước PIN: CardID/state/tries | Applet + Backend |
| B04 | Thẻ | VERIFY_PIN trên đúng phiên thẻ | Applet |
| B05 | Thẻ | UNBLOCK bằng PUK, đặt PIN mới | Applet |
| B06 | Thẻ | RENEW_CARD bằng **PUK 8 số** | Applet (chưa có handler trong ZIP cũ) |
| B07 | Thẻ | Thu hồi thẻ ở Backend, chặn giao dịch | DB `cards`,`card_revocations` |
| B08 | Thẻ | Lịch sử trên chip khi đã PIN | Applet `GET_HISTORY` (chưa có) |
| C01–C05 | Hồ sơ | Lưu/đọc/sửa hồ sơ; ghi/đọc ảnh JPEG theo chunk | Applet + Backend |
| D01–D05 | Sách | CRUD đầu sách, bản sao, tồn kho/đang mượn | Backend + DB |
| E01–E02 | Mượn/trả | Kiểm tra hai phía, PIN, receipt, sổ mượn | Backend + Applet (chưa có BORROW/RETURN) |
| F01–F05 | Ví | Nạp tiền, trả nợ, xem balance/history/receipt | Backend + Applet (chưa đủ handler) |
| G01–G05 | Đối soát | Nhật ký, counter, số dư/nợ, cảnh báo, thu hồi | Backend + DB + GET_HISTORY |

### 1.3 Chức năng Student — mã theo tài liệu thiết kế mới

| ID | Chức năng | Nguồn dữ liệu, quy tắc |
|---|---|---|
| U01 | Login/logout Android | HTTP Basic; logout là xóa credential phía Android; server không cấp JWT/session |
| U02 | Trang chủ | MySQL: trạng thái gần nhất, lượng sách, hạn gần nhất, nợ |
| U03 | Hồ sơ của tôi | MySQL; truy cập `/me`, không tin `studentId` do client tùy chọn |
| U04 | Thẻ điện tử | MySQL bản đồng bộ; ghi rõ `lastSyncedAt` nếu hiển thị tình trạng chip |
| U05 | Tìm sách | MySQL catalog, bản sao khả dụng |
| U06 | Sách đang mượn | MySQL `loans` và `book_copies` |
| U07 | Lịch sử mượn/trả | MySQL `loans` và `card_transactions` |
| U08 | Số dư/nợ | Giá trị DB đồng bộ gần nhất, không coi là chip live |
| U09 | Giao dịch/biên nhận | MySQL `card_transactions` theo chính chủ |
| U10 | Đổi PIN thẻ | Applet `CHANGE_PIN` trên phiên thẻ ảo của chính mình, không sửa mật khẩu `users` |

### 1.4 Phạm vi không làm ở giai đoạn hiện tại

- Android không trực tiếp truyền APDU; không NFC, không reader vật lý; không WebSocket kết nối Android → Simulator.
- Không JWT/OAuth2; dùng HTTP Basic Authentication.
- Không chữ ký số trên receipt; bản hiện tại có 37-byte receipt, không tự quảng cáo chống chối bỏ hoặc bảo mật production.
- Không tự xây dựng đầy đủ nghiệp vụ mượn/trả/ví Backend trước khi Applet hỗ trợ lệnh tương ứng.

---

## 2. KIẾN TRÚC HỆ THỐNG & RANH GIỚI TRÁCH NHIỆM

```mermaid
flowchart TB
    Admin[ADMIN] --> Android[Android App — Java/XML]
    Student[STUDENT] --> Android
    Android <-->|HTTPS REST JSON + HTTP Basic| BE[Spring Boot Modular Monolith]
    BE <--> DB[(MySQL 10 tables)]
    BE --> CardSvc[Card / Loan / Wallet Services]
    CardSvc --> GW[CardGateway: encode/send/decode APDU]
    GW --> VM[VirtualCardManager: thẻ ảo, phiên, reader]
    VM --> Transport[CardTransport — chưa chốt provider cụ thể]
    Transport <-->|APDU| Simulator[Java Card Simulator]
    Simulator --> Applet[LibraryApplet]
```

### 2.1 Android — Java/XML [CHỐT]

- Một ứng dụng, điều hướng theo `role` từ `/auth/me` (không tin role tự nhập ở client).
- Activity/Fragment/ViewModel/Repository/Retrofit tùy code hiện trạng; UI & networking không chứa raw APDU; chỉ gọi API Backend.
- Card Reader là **UI mô phỏng thao tác**; trạng thái thẻ phải xuất phát từ Backend/Simulator, không lấy từ nút chuyển màn hình hoặc mock.
- Tách API DTO và màn hình. Xử lý loading, empty, error, UNKNOWN (giao dịch chưa rõ kết quả) và timeout.

### 2.2 Spring Boot — Modular Monolith [CHỐT]

Các module logic: `auth`,`user`,`student`,`card`,`book`,`loan`,`wallet`,`transaction`,`reconciliation`,`common`. Bên trong module chia `controller`, `dto`, `service`, `repository`, `entity`, `mapper` khi phù hợp. Không nhất thiết tạo mọi package rỗng.

- **Controller**: HTTP/validation/authorization, không ghép byte APDU.
- **Service**: điều phối nghiệp vụ, xác nhận ownership và trạng thái.
- **Repository/MySQL**: tài khoản, hồ sơ server, tồn kho, phiếu mượn, audit/receipt.
- **CardGateway**: APDU codec + map SW + bảo vệ bí mật.
- **VirtualCardManager**: ánh xạ CardID → phiên/Simulator/chip ảo độc lập; quản lý select, connect, cleanup.
- **ReconciliationService**: đối soát receipt/counter/ledger và UNKNOWN.

### 2.3 Java Card — Classic Applet [CHỐT VỀ TRÁCH NHIỆM]

- `LibraryApplet` xử lý dispatch 17 INS; `PinManager`, `KeyManager`, `ProfileStore`, `PhotoStore` hiện có trong source đã cung cấp.
- Có thể bổ sung `BorrowManager`, `WalletManager`, `HistoryManager`, `ReceiptBuilder` nếu làm rõ SRP, tránh God Class.
- Lưu PIN/PUK, DEK/KEK bọc, dữ liệu chip, chính sách, books đang mượn, balance/debt, counter/history; tự thi hành điều kiện liên quan đến chip.
- Dùng `JCSystem`/`OwnerPIN`/`APDU`, tuân thủ Java Card API trên target; không code API Java SE không hỗ trợ.

### 2.4 Chiến lược dữ liệu theo nguồn gốc

| Thực thể/trạng thái | **Nguồn quản lý** | Ghi chú |
|---|---|---|
| Login username/password hash/role | MySQL `users` | Không liên quan PIN thẻ |
| Student master profile | MySQL `students` | Có bản hồ sơ mã hóa trên chip khi issue/update |
| Catalog/BookCopy/tình trạng mượn | MySQL `books`,`book_copies`,`loans` | Chip chứa danh sách 5 bản sao hiện đang mượn; phải đối soát |
| Thẻ được cấp, thu hồi, CardID, lần sync cuối | MySQL `cards` | Card metadata, không phải chip vật lý |
| Trạng thái sống của PIN/PUK/lượt thử | Applet | DB chỉ lưu **snapshot** `applet_state`, `pin_tries_left`, `puk_tries_left` khi đã đọc |
| PIN, PUK, DEK, KEK | Applet / nhập liệu phiên ngắn hạn | Không lưu plaintext vào MySQL hoặc log |
| Số dư/nợ thực tại thời điểm chip cập nhật | Applet | DB `last_balance_vnd`, `last_debt_vnd` là bản sync gần nhất |
| Counter gốc & history ring 30 | Applet | `last_counter` và `card_transactions` là sổ phía server |
| Revoked/lost | Backend DB | Không có INS REVOKE; kiểm tra trước nghiệp vụ |

**Ba trạng thái khác nhau:** `users.status` (khóa tài khoản Android) ≠ `cards.management_status` (thu hồi/thay thế thẻ) ≠ `cards.applet_state` (blank/active/PIN blocked/destroyed). Không gộp.

**Hai mã khác nhau:** `cards.id` là PK số BIGINT của MySQL; `cards.card_uid` là **CardID 8 byte dưới dạng 16 ký tự hex IN HOA**. `books.id` cũng khác `book_copies.copy_code` (8 byte mã bản sao).

---

## 3. QUY TẮC NGHIỆP VỤ BẮT BUỘC

### 3.1 Vòng đời tài khoản và thẻ

- `users.role`: `ADMIN`,`STUDENT`; `users.status`: `ACTIVE`,`LOCKED`,`DISABLED` theo schema hiện tại.
- Sinh viên có thể được tạo hồ sơ **chưa có tài khoản** (`students.user_id NULL`); một user được liên kết tối đa một student.
- Một student có thể có nhiều `cards` trong lịch sử; database dùng generated column để chặn nhiều thẻ còn đang `ACTIVE` (bao gồm `PENDING`,`ISSUED`,`UNKNOWN`) cho cùng student.
- Card issue cần thẻ ảo **blank thật** và lệnh `ISSUE_CARD` trả `9000`; không đánh dấu `ISSUED` chỉ vì INSERT MySQL thành công.
- Applet `state`: `00 BLANK`, `01 ACTIVE`, `02 PIN_BLOCKED`, `03 DESTROYED`. `GET_STATUS` được phép trước PIN và mục tiêu trả cả `03`; code ZIP cũ cần sửa trường hợp destroyed.
- Revocation chỉ ghi MySQL, chặn nghiệp vụ qua Backend. Xử lý thẻ cũ/new khi có khoản mượn đang mở là **quyết định nghiệp vụ chưa chốt** (xem mục 15).

### 3.2 PIN/PUK và phạm vi dữ liệu trước/sau PIN

- PIN 4–6 chữ số ASCII, sai 3 lần khóa; PUK đúng 8 chữ số ASCII, sai 5 lần destroyed theo contract baseline.
- `VERIFY_PIN` dùng để mở quyền đọc/ghi dữ liệu chip; **không phải** đăng nhập HTTP Basic.
- **Trước PIN trong Card Reader:** chỉ lấy từ Applet `GET_STATUS` gồm `CardID`, `state`, `pinTries`, `pukTries`. Tên/MSSV có thể do **Backend** tìm theo CardID trong MySQL. Không hiển thị loans/balance/debt như dữ liệu **đọc trực tiếp chip** trước VERIFY.
- **Sau PIN:** có thể gọi `GET_INFO`,`GET_PHOTO`,`GET_BORROWED`,`GET_HISTORY`,`GET_BALANCE` theo khả năng handler.
- Android STUDENT đã đăng nhập có thể xem snapshot MySQL (loans/wallet/history) không cần PIN, nhưng UI phải phân biệt dữ liệu server so với “đọc trực tiếp từ chip”.
- `CHANGE_PIN`: PIN cũ + mới; `UNBLOCK`: PUK + PIN mới; `RENEW_CARD`: **PUK**, KHÔNG PIN.
- `BORROW`,`RETURN`,`TOPUP`,`PAY_FINE`: sau mỗi lần thành công phải xóa phiên xác thực chip, giao dịch sau nhập lại PIN. Reset/deselect cũng xóa quyền đọc theo quy tắc thiết kế.

### 3.3 Mượn/trả, ví và counter [BASELINE theo Contract]

- Mượn: chip active và chưa hết hạn; max **5** cuốn; không có sách quá hạn; nợ phạt không vượt **50.000 VND**; không trùng bản sao. Backend còn kiểm tra copy sẵn, card không revoked.
- Loan default **14 ngày**, theo timestamp UTC từ Backend và policy đã ghi trên card.
- Phạt trả trễ: `lateDays=max(0, ceil((returnTime-dueAt)/86400))`; `fine=lateDays * 2.000 VND` theo policy. Trừ balance trước; phần thiếu tăng debt.
- Topup: amount > 0; balance không quá **5.000.000 VND**; **không** tự trả debt.
- Pay fine: `0 < amount ≤ balance` và `≤ debt`.
- History: 30 bản ghi vòng, 16 byte/bản ghi, newest first; counter giao dịch thành công tăng liên tục theo contract; failure không sửa business state/counter.
- Time request do Backend cấp, Applet không có clock tin cậy; chống thời gian lùi theo timestamp trước đó.
- Sửa cùng lúc dữ liệu persistent nghiệp vụ/history/counter phải có transaction nguyên tử trên chip, nhưng phải giới hạn commit capacity.

### 3.4 Bất biến MySQL

- Một `copy_code` duy nhất; một bản sao chỉ có một loan **chưa trả** (`loans.active_copy_id` unique generated).
- `card_transactions(card_id,counter_value)` unique, chống ghi trùng receipt.
- `card_operations.idempotency_key` unique; **không** có nghĩa được retry APDU ghi tự do.
- Dùng trạng thái giữ copy `RESERVED` với `reserved_by_operation_id` và `reserved_until` khi xử lý borrow; nếu kết quả APDU UNKNOWN thì không tự trả AVAILABLE trước khi xác minh.
- Liên kết `loans.student_id` (người chịu trách nhiệm) và `loans.card_id` (thẻ đã dùng); xử lý cấp lại thẻ phải có policy riêng.

---

## 4. HỢP ĐỒNG HTTP VÀ BẢO MẬT

### 4.1 Authentication [CHỐT]

**Spring Security HTTP Basic + BCrypt, KHÔNG JWT, KHÔNG token refresh.**

1. Android người dùng nhập username/password, gọi `GET /api/v1/auth/me` với `Authorization: Basic base64(username:password)`.
2. Spring Security tra `users`, kiểm tra bcrypt, `status=ACTIVE`, phân quyền.
3. Thành công `200` trả user profile/role, Android điều hướng theo role.
4. Các request bảo vệ **tiếp tục gửi Basic credentials**. Không phải token được cấp từ `/auth/me`.
5. Logout phía Android xóa/không gửi credentials, xóa auth cache và thông tin phiên UI; **không có endpoint logout server** trong thiết kế hiện tại.
6. HTTP Basic chỉ Base64, **bắt buộc HTTPS** nếu đi qua mạng. Ở môi trường demo localhost phải ghi nhận giới hạn và không mở cleartext cho production. Mobile lưu secret an toàn hoặc yêu cầu nhập lại; không plaintext SharedPreferences.

**Phân quyền:** endpoint Admin chỉ `ADMIN`; endpoint `/me` dựa vào identity server và ownership. Mật khẩu HTTP Basic ≠ PIN/PUK chip; khóa account không tự khóa thẻ; khóa PIN không tự khóa account.

### 4.2 REST API conventions [ĐỀ XUẤT cần Android+Backend duyệt]

- Base URL: `/api/v1`. JSON UTF-8. Date-only `YYYY-MM-DD`; datetime ISO-8601 UTC (`...Z`) và timestamps đọc/ghi DB UTC.
- Path `{id}` của resource là PK MySQL **số**; hex `cardUid`/`copyCode` là 16 ký tự uppercase. `sessionId` do Backend cấp (UUID/string opaque), không phải CardID.
- Tên field JSON dùng `camelCase`, enums dùng `UPPER_SNAKE_CASE` hoặc dạng schema hiện tại.
- GET truy vấn thông thường dùng pagination `page,size,sort`, size cap ở Backend; không request body trong GET.
- POST/PATCH có bean validation; tránh trả JPA Entity; DTO response không có `password_hash`/PIN/PUK/cipher key.
- Success dùng HTTP 200/201/204 đúng trường hợp; errors dùng 400/401/403/404/409/422/500/503/504 nếu phù hợp, không bọc mọi lỗi trong 200.
- **Response envelope còn phải thống nhất** giữa Android/Backend: ở đây dùng **ví dụ đề xuất** `{ "data": ... }` thành công, `{ "error": {"code","message","requestId"} }` thất bại. Nếu dự án đã có BaseResponse khác thì chọn một mẫu và cập nhật doc + tests trước triển khai.
- Phân biệt 401 (chưa xác thực/Basic sai) với 403 (đã xác thực nhưng không đủ quyền); 404 không lộ dữ liệu người khác; 409 cho conflict; APDU SW được ánh xạ sang error code ổn định.
- `X-Idempotency-Key` hoặc trường `idempotencyKey` bắt buộc với thao tác chip **ghi**, nhất quán với `card_operations.idempotency_key`; phía Backend phải de-duplicate và xác minh trạng thái UNKNOWN trước khi quyết định gửi lại.

> **[M2 v1.1 — ĐÃ DUYỆT 2026-12-03]** M2-D8: `idempotencyKey` nằm trong **JSON body** (không dùng header `X-Idempotency-Key`). M2-D13: envelope lỗi có thêm `error.details` (object, bỏ khi rỗng, không chứa bí mật) và `error.fieldErrors`.

- Không có REST endpoint raw APDU public cho Android; chỉ endpoint nghiệp vụ đã được phân quyền và kiểm tra đầu vào.

### 4.3 Error contract — ví dụ đề xuất

```json
{
  "error": {
    "code": "CARD_PIN_NOT_VERIFIED",
    "message": "Vui lòng xác thực PIN trên thẻ",
    "requestId": "c6d2d0f4"
  }
}
```

Mã đề xuất: `AUTH_INVALID_CREDENTIALS`, `AUTH_ACCOUNT_DISABLED`, `FORBIDDEN`, `STUDENT_NOT_FOUND`, `STUDENT_CODE_EXISTS`, `CARD_NOT_FOUND`, `CARD_REVOKED`, `CARD_INSTANCE_UNAVAILABLE`, `CARD_NOT_ISSUED`, `CARD_PIN_NOT_VERIFIED`, `CARD_PIN_BLOCKED`, `CARD_PUK_BLOCKED`, `CARD_EXPIRED`, `CARD_OPERATION_UNKNOWN`, `CARD_APDU_INVALID`, `BOOK_COPY_UNAVAILABLE`, `LOAN_LIMIT_REACHED`, `DEBT_LIMIT_EXCEEDED`, `INVENTORY_CONFLICT`, `RECONCILIATION_REQUIRED`.

**Bảo mật:** không gửi ngược PIN/PUK, không phản hồi full APDU có bí mật. Tên ErrorCode cụ thể cần Backend/Android cùng chốt.

> **[M2 v1.1 — ĐÃ DUYỆT 2026-12-03]** M2-D9: giữ ErrorCode/HTTP status hiện hành của Backend (danh sách trong REST contract M2 §0.2), gồm `CARD_DESTROYED` thay cho tên đề xuất `CARD_PUK_BLOCKED`; lỗi PIN dùng 409/422, **không dùng 401/403**. Response ISSUE **không chứa PIN/PUK** (M2-D2).

---

## 5. API CATALOG — BẢN THIẾT KẾ MỤC TIÊU (KHÔNG PHẢI INVENTORY CODE ĐÃ CÓ)

Các endpoint bên dưới là **[ĐỀ XUẤT]** từ use cases đã chốt. Nếu Backend Agent đã triển khai tên khác, phải đối chiếu `method, path, request DTO, response DTO, role` và chốt chính thức trước khi Android tích hợp. `P0`: giai đoạn đầu; `P1`: lõi đồ án; `P2`: mở rộng hoàn chỉnh.

### 5.1 Authentication / User

| Priority | Method | Endpoint | Role | Hành vi/contract |
|---|---|---|---|---|
| P0 | GET | `/auth/me` | AUTH | Basic credentials → thông tin ID, username, role, status, studentId nếu có |
| P0 | POST | `/users` | ADMIN | Tạo user, hash password bằng BCrypt, không public admin signup |
| P0 | PATCH | `/users/{id}/status` | ADMIN | Khóa/mở tài khoản theo enum thực tế |
| P1 | GET | `/users` | ADMIN | Danh sách/pagination tài khoản |

**Không có** `POST /auth/login`, `/auth/refresh`, `/auth/logout` trong thiết kế Basic Auth này.

### 5.2 Students

| Priority | Method | Endpoint | Role | Hành vi/contract |
|---|---|---|---|---|
| P0 | POST | `/students` | ADMIN | Tạo hồ sơ student, unique studentCode |
| P0 | GET | `/students` | ADMIN | Filter theo studentCode/fullName, page/sort |
| P0 | GET | `/students/{id}` | ADMIN | Xem chi tiết từ DB |
| P0 | PATCH | `/students/{id}` | ADMIN | Sửa trường được phép; không đổi card UID bằng API này |
| P0 | GET | `/students/me` | STUDENT | Hồ sơ student của user hiện tại; không nhận tùy ý studentId |

### 5.3 Cards / Card Reader / Session

| Priority | Method | Endpoint | Role | Hành vi/contract |
|---|---|---|---|---|
| P0 | GET | `/cards` | ADMIN | Tra cứu metadata thẻ trong MySQL |
| P0 | GET | `/cards/{cardId}` | ADMIN / STUDENT owner | CardID, status/snapshot, student; kiểm tra ownership |
| P0 | GET | `/students/{id}/cards` | ADMIN | Thẻ theo sinh viên và lịch sử cấp |
| P0 | GET | `/cards/{cardId}/operations` | ADMIN | Card operations, không chứa secret |
| P0 | GET | `/virtual-readers` | ADMIN | Danh sách reader/slot thực nếu transport cung cấp; **chưa xác minh simulator** |
| P0 | POST | `/card-sessions` | ADMIN / STUDENT owner khi được phép | Chọn đúng reader/virtual-card; tạo session opaque có expiry/ownership |
| P0 | GET | `/card-sessions/{sessionId}/status` | Session owner/ADMIN | SELECT nếu cần + GET_STATUS; cardUid/state/tries từ chip, time đọc |
| P0 | DELETE | `/card-sessions/{sessionId}` | Session owner/ADMIN | Deselect/cleanup theo thực tế; không coi xóa session DB là rút thẻ thật |
| P0 | POST | `/cards/issue` | ADMIN | ISSUE_CARD thật, persist operation + metadata; không DB-only fake issue |
| P0 | POST | `/card-sessions/{sessionId}/verify-pin` | Session owner/ADMIN | VERIFY_PIN, không log PIN; trả kết quả/tries, không trả PIN |
| P0 | GET | `/card-sessions/{sessionId}/profile` | Session owner/ADMIN | GET_INFO sau PIN; parse UTF-8/BCD 100 B |
| P1 | PATCH | `/card-sessions/{sessionId}/profile` | ADMIN | SET_INFO 84 B; quyền PIN cần thỏa |
| P1 | POST | `/card-sessions/{sessionId}/change-pin` | Session owner/ADMIN | CHANGE_PIN (old + new), không sửa password login |
| P1 | POST | `/card-sessions/{sessionId}/unblock` | ADMIN | PUK + PIN mới; không cần PIN cũ |
| P1 | GET | `/card-sessions/{sessionId}/photo` | Session owner/ADMIN | GET_PHOTO chunk và ghép ảnh, sau PIN |
| P1 | PUT | `/card-sessions/{sessionId}/photo` | ADMIN | Ảnh JPEG <=3072 B sau nén; upload chunk đúng APDU |
| P1 | POST | `/card-sessions/{sessionId}/renew` | ADMIN | RENEW_CARD PUK + expiry (handler còn thiếu) |
| P1 | POST | `/cards/{cardId}/revoke` | ADMIN | Thu hồi tại DB, không có lệnh REVOKE trên chip |

> **[M2 v1.1 — ĐÃ DUYỆT 2026-12-03]**
> - M2-D12: ở M2, `/card-sessions/**` (gồm verify-pin, profile) **chỉ ADMIN**, chỉ chủ phiên thao tác; STUDENT chưa dùng card session.
> - M2-D10: thêm `POST /cards/operations/{operationId}/reconcile` (ADMIN, P0) — giải quyết ISSUE `UNKNOWN` bằng GET_STATUS, không gửi lệnh ghi; không xác minh được đúng thẻ thì giữ `UNKNOWN`.
| P1 | GET | `/card-sessions/{sessionId}/borrowed` | Session owner/ADMIN | GET_BORROWED sau PIN (handler còn thiếu) |
| P1 | GET | `/card-sessions/{sessionId}/history` | Session owner/ADMIN | GET_HISTORY, P1=page 0/1 (handler còn thiếu) |
| P1 | GET | `/card-sessions/{sessionId}/balance` | Session owner/ADMIN | GET_BALANCE (handler còn thiếu) |

**Thận trọng:** các API session gắn thẻ ảo là thiết kế ứng dụng, không chứng minh JCIDE có API quản lý nhiều thẻ. `sessionId`/TTL/ràng buộc CardID cần PoC.

### 5.4 Catalog / Loans

| Priority | Method | Endpoint | Role | Hành vi/contract |
|---|---|---|---|---|
| P1 | GET | `/books` | AUTH | Catalog, tìm kiếm và filter |
| P1 | GET | `/books/{id}` | AUTH | Chi tiết sách, số lượng bản sao khả dụng |
| P1 | POST | `/books` | ADMIN | Tạo đầu sách |
| P1 | PATCH | `/books/{id}` | ADMIN | Cập nhật đầu sách |
| P1 | GET | `/book-copies` | ADMIN | Quản lý bản sao theo trạng thái |
| P1 | POST | `/books/{id}/copies` | ADMIN | Tạo copy, unique copyCode 8 B hex |
| P1 | PATCH | `/book-copies/{id}` | ADMIN | Cập nhật copy status theo nghiệp vụ |
| P1 | POST | `/loans/precheck` | ADMIN | Kiểm tra dữ liệu MySQL trước khi gọi chip; KHÔNG thay thế kiểm tra trong Applet |
| P1 | POST | `/loans/borrow` | ADMIN | Chọn session/card/copy, VERIFY_PIN đã hợp lệ, gửi BORROW, nhận receipt, ghi DB |
| P1 | POST | `/loans/{loanId}/return` | ADMIN | Trả đúng copy, PIN, RETURN, receipt, cập nhật DB |
| P1 | GET | `/loans` | ADMIN | Tìm kiếm/đối soát loans |
| P1 | GET | `/loans/{loanId}` | ADMIN / owner | Chi tiết loan |
| P1 | GET | `/students/me/loans` | STUDENT | Sách đang mượn/lịch sử từ MySQL; hỗ trợ filter |

### 5.5 Wallet / Transaction / Reconciliation

| Priority | Method | Endpoint | Role | Hành vi/contract |
|---|---|---|---|---|
| P1 | GET | `/students/me/wallet` | STUDENT | Balance/debt snapshot server + lastSyncedAt |
| P1 | POST | `/wallet/topups` | ADMIN | Session, amountVnd, PIN valid, TOPUP, receipt |
| P1 | POST | `/wallet/fine-payments` | ADMIN | PAY_FINE, receipt |
| P1 | GET | `/students/me/transactions` | STUDENT | Nhật ký đã đồng bộ của chính student |
| P1 | GET | `/transactions` | ADMIN | Nhật ký giao dịch |
| P1 | GET | `/transactions/{id}` | ADMIN / owner | Chi tiết receipt và trạng thái đối soát (không secret) |
| P1 | GET | `/reconciliation/issues` | ADMIN | Cảnh báo counter, balance/debt, unknown |
| P1 | POST | `/reconciliation/cards/{cardId}/check` | ADMIN | Đọc dữ liệu chip, đối soát DB; yêu cầu PIN nếu đọc protected |
| P1 | POST | `/reconciliation/issues/{id}/resolve` | ADMIN | Xác nhận xử lý theo quy trình, audit actor/time |

### 5.6 Authorization matrix tổng quát

| Resource | ADMIN | STUDENT |
|---|---|---|
| Account create/status, student CRUD | Allow | Deny |
| `/auth/me` | Self | Self |
| `/students/me` | Theo quyền nếu gắn student | Self |
| Card catalog/card detail | All | Own cards only |
| Card issue, PUK unblock/renew, revoke | Allow + chip safeguards | Deny |
| Card status/PIN/profile | Theo session và quyền | Own card + session, dữ liệu chip sau PIN |
| Books catalog | Allow | Read-only |
| Borrow/return/topup/pay-fine | Operate with card PIN | Không tự gọi quy trình admin theo thiết kế quầy |
| Own loans/wallet/transactions | Admin search | Own only |
| Reconciliation | Allow | Deny |

**Các API chưa được code từ tài liệu này; trạng thái triển khai cần thu thập từ Backend Agent.**

---

## 6. REST DTO — VÍ DỤ ĐỀ XUẤT, ĐỂ AGENT ĐỒNG BỘ TRƯỚC KHI CODE

### 6.1 Basic Auth → GET /auth/me

```http
GET /api/v1/auth/me HTTP/1.1
Authorization: Basic <BASE64_OF_USERNAME_COLON_PASSWORD>
Accept: application/json
```

```json
{
  "data": {
    "id": 21,
    "username": "sv20231234",
    "role": "STUDENT",
    "status": "ACTIVE",
    "studentId": 14
  }
}
```

Không có JWT/token. Giá trị Basic giả chỉ minh họa, không ghi credential thật trong tài liệu hoặc log.

### 6.2 Tạo sinh viên

```http
POST /api/v1/students
Content-Type: application/json
Authorization: Basic <REDACTED>
```

```json
{
  "studentCode": "20231234",
  "fullName": "Nguyễn Văn A",
  "dateOfBirth": "2005-02-11",
  "classDepartment": "CNTT01"
}
```

```json
{
  "data": {
    "id": 14,
    "studentCode": "20231234",
    "fullName": "Nguyễn Văn A",
    "dateOfBirth": "2005-02-11",
    "classDepartment": "CNTT01",
    "userId": null
  }
}
```

### 6.3 Card session / GET_STATUS

**ĐỀ XUẤT** `POST /card-sessions`:

```json
{
  "cardId": 100,
  "readerKey": "reader-demo-1"
}
```

```json
{
  "data": {
    "sessionId": "opaque-session-id",
    "cardId": 100,
    "cardUid": "F04C123456789ABC",
    "connectionStatus": "CONNECTED"
  }
}
```

`GET /card-sessions/{sessionId}/status`:

```json
{
  "data": {
    "cardUid": "F04C123456789ABC",
    "appletState": "ACTIVE",
    "pinTriesLeft": 3,
    "pukTriesLeft": 5,
    "readAt": "2026-12-02T08:00:00Z"
  }
}
```

**Chỉ trả dữ liệu chip nếu lệnh SELECT/GET_STATUS đã chạy thật**. Nếu reader không online, phải trả lỗi tương ứng; không tạo dữ liệu GET_STATUS giả từ DB.

### 6.4 VERIFY_PIN / GET_INFO

`POST /card-sessions/{sessionId}/verify-pin`:

```json
{ "pin": "1234" }
```

Response minh họa:

```json
{ "data": { "verified": true } }
```

PIN không được trả về, không log request body, không cache trong DB. `GET /card-sessions/{sessionId}/profile` chỉ thành công nếu đúng phiên đã xác thực.

> **[M2 v1.1 — ĐÃ DUYỆT 2026-12-03]** Response verify-pin là superset: `{verified, cardUid, appletState, pinTriesLeft, verifiedAt}`. PIN sai → 422 `CARD_PIN_INCORRECT` + `details.pinTriesLeft`.

### 6.5 ISSUE_CARD

**ĐỀ XUẤT** `POST /cards/issue`, phải chốt cụ thể với Android và simulator trước implement:

```json
{
  "studentId": 14,
  "sessionId": "blank-card-session-id",
  "cardUid": "F04C123456789ABC",
  "initialPin": "1234",
  "initialPuk": "87654321",
  "expiresOn": "2027-12-31",
  "policy": {
    "maxBooks": 5,
    "loanDays": 14,
    "finePerDayVnd": 2000,
    "debtThresholdVnd": 50000
  },
  "idempotencyKey": "opaque-key-from-client"
}
```

Response **chỉ sau applet success**:

```json
{
  "data": {
    "cardId": 100,
    "cardUid": "F04C123456789ABC",
    "issuanceStatus": "ISSUED",
    "managementStatus": "ACTIVE"
  }
}
```

**Cần xác minh** nguồn sinh `cardUid`, quy trình tạo bản ghi `cards` trước APDU, session gắn blank card và xử lý mất phản hồi. `idempotencyKey` chống HTTP request trùng nhưng không thay thế trạng thái applet.

> **[M2 v1.1 — ĐÃ DUYỆT 2026-12-03]** Request/response ISSUE đã chốt (thay ví dụ trên):
>
> ```json
> { "idempotencyKey": "<UUID>", "sessionId": "…", "studentId": 14,
>   "pin": "1234", "puk": "56473829", "expiresOn": "2030-12-31" }
> ```
>
> - M2-D1: không có `cardUid` — Backend sinh `SecureRandom` 8 byte, kiểm trùng DB.
> - M2-D2: `pin` do sinh viên nhập (4–6 số); `puk` 8 số do **Android (luồng ADMIN) sinh an toàn**, thủ thư chịu trách nhiệm lưu giữ; tên field là `pin`/`puk` (không phải `initialPin`/`initialPuk`). Response **không** có PUK.
> - M2-D3: Backend không giữ PUK trong RAM để replay.
> - M2-D6: không có `policy` trong request — Backend quản lý, mặc định `05 0E 07D0 0000C350`, cấu hình phía server.
> - M2-D7: `expiresOn` bắt buộc, sau hôm nay và ≤ hôm nay + 10 năm theo **Asia/Ho_Chi_Minh**.
> - Response: `operationId, operationStatus, cardId, cardUid, studentId, issuanceStatus, managementStatus, expiresOn, issuedAt, replayed, chip`.

### 6.6 Borrow (khi Applet đã có handler)

```json
{
  "sessionId": "opaque-session-id",
  "studentId": 14,
  "bookCopyId": 55,
  "idempotencyKey": "opaque-operation-key"
}
```

Không nhét PIN vào mọi body nếu dùng cơ chế session verified; tuy nhiên Backend phải bảo đảm xác thực chip còn hiệu lực **đúng session**, **đúng card**, **đúng operation**. Không có cách chứng minh duy trì session sau reset mà không hỏi chip.

Response minh họa:

```json
{
  "data": {
    "loanId": 321,
    "cardTransactionId": 501,
    "bookCopyCode": "0000000000012345",
    "borrowedAt": "2026-12-02T08:00:00Z",
    "dueAt": "2026-12-16T08:00:00Z",
    "reconciliationStatus": "MATCHED"
  }
}
```

`reconciliationStatus` chỉ được MATCHED sau khi Backend đối soát đủ, không mặc định từ `9000` đơn thuần. Nếu APDU có thể đã commit nhưng mất response, dùng `UNKNOWN` và không tự động retry.

---

## 7. DATABASE — SCHEMA v1.1 (10 BẢNG)

**Nguồn:** `smart_library_full.sql` đã được tạo trong công việc thiết kế. **Đây là DDL thiết kế đính kèm trong Phụ lục B, không phải kết quả introspection MySQL live.** Người dùng đã cho biết tạo đủ 10 bảng; Agent Backend phải chạy `SHOW CREATE TABLE` để kiểm tra schema đã áp dụng có đúng không trước khi mapping JPA. Không tự `DROP`/`ALTER` ngầm.

### 7.1 ERD logic

```mermaid
erDiagram
  users ||--o| students : "has_account"
  students ||--o{ cards : "has_history"
  students ||--o{ loans : "owes"
  cards ||--o{ loans : "used_at_borrow"
  books ||--o{ book_copies : "contains"
  book_copies ||--o{ loans : "loan_history"
  cards ||--o{ card_operations : "operates"
  users ||--o{ card_operations : "actor"
  cards ||--o{ card_transactions : "receipts"
  card_operations ||--o| card_transactions : "result"
  cards ||--o| card_revocations : "revoked"
  cards ||--o{ reconciliation_issues : "issues"
```

### 7.2 Data dictionary — thực thể & ràng buộc

| Bảng | Khóa & cột trọng tâm | Ràng buộc / ý nghĩa |
|---|---|---|
| `users` | `id`, `username`, `password_hash`, `role`, `status`, `last_login_at`, timestamps | Username UNIQUE; role ADMIN/STUDENT; status ACTIVE/LOCKED/DISABLED; bcrypt hash |
| `students` | `id`, `user_id` nullable, `student_code`, `full_name`, `date_of_birth`, `class_department`, `avatar_url`, timestamps | StudentCode UNIQUE; user_id UNIQUE nullable FK users; hồ sơ trước tài khoản được |
| `cards` | `id`, `student_id`, `card_uid`, `issuance_status`, `management_status`, `applet_state`, tries, `expires_on`, `last_counter`, `last_balance_vnd`, `last_debt_vnd`, sync dates | CardUID 16 hex uppercase UNIQUE; student FK; trạng thái snapshot; generated `current_student_id` chặn hai current cards |
| `card_operations` | `id`, `idempotency_key`, `card_id`, `actor_user_id`, `operation_type`, `status`, `sw_hex`, `book_copy_code`, `amount_vnd`, timestamps | Idempotency UNIQUE, actor/card FK; trạng thái PREPARED/IN_FLIGHT/SUCCEEDED/FAILED/UNKNOWN/RECONCILED |
| `books` | `id`, `isbn`, `title`, `author`, `category`, `publisher` | Đầu sách; không đồng nhất với copy |
| `book_copies` | `id`, `book_id`, `copy_code`, `status`, `reserved_by_operation_id`, `reserved_until` | CopyCode UNIQUE; AVAILABLE/RESERVED/BORROWED/LOST/DAMAGED; check reservation |
| `loans` | `id`, `student_id`, `card_id`, `book_copy_id`, borrow/return operation IDs, `borrowed_at`, `due_at`, `returned_at`, `fine_vnd` | `active_copy_id` generated UNIQUE bảo đảm một loan mở/copy; composite FK đảm bảo card thuộc student |
| `card_transactions` | `id`, `card_id`, `operation_id`, `counter_value`, type, `transacted_at`, `amount_vnd`, balances, `receipt_raw BINARY(37)`, `reconciliation_status` | `(card_id,counter_value)` UNIQUE; receipt 37B, counter chip; reconciliation PENDING/MATCHED/MISMATCHED/GAP |
| `card_revocations` | `card_id` PK, `revoked_by_user_id`, `reason`, `revoked_at` | Mỗi card ghi một bản thu hồi (không làm lịch sử multi-revoke) |
| `reconciliation_issues` | `id`, `card_id`, `operation_id`, `issue_type`, `status`, expected/observed counters, resolvedBy/time | Cảnh báo GAP/REPLAY/BALANCE/DEBT/UNKNOWN..., status OPEN/INVESTIGATING/RESOLVED |

**Cột quan trọng đúng theo SQL:** `cards.card_uid` **không phải** `cardId` dạng integer; `loans.student_id` **và** `loans.card_id` cùng lưu để giữ trách nhiệm mượn khi đổi thẻ. `card_operations` lưu metadata thao tác, không lưu body chứa PIN/PUK; `card_transactions.receipt_raw` đúng 37B (không bao gồm SW).

### 7.3 Các enum/value theo schema SQL v1.1

- `users.role = ADMIN|STUDENT`.
- `users.status = ACTIVE|LOCKED|DISABLED`.
- `cards.issuance_status = PENDING|ISSUED|FAILED|UNKNOWN`.
- `cards.management_status = ACTIVE|REVOKED|REPLACED`.
- `card_operations.operation_type = ISSUE_CARD|CHANGE_PIN|UNBLOCK|SET_INFO|SET_PHOTO|RENEW_CARD|BORROW|RETURN|TOPUP|PAY_FINE`.
- `card_operations.status = PREPARED|IN_FLIGHT|SUCCEEDED|FAILED|UNKNOWN|RECONCILED`.
- `book_copies.status = AVAILABLE|RESERVED|BORROWED|LOST|DAMAGED`.
- `card_transactions.transaction_type = BORROW|RETURN|TOPUP|PAY_FINE|RENEW_CARD`.
- `card_transactions.reconciliation_status = PENDING|MATCHED|MISMATCHED|GAP`.
- `reconciliation_issues.issue_type = COUNTER_GAP|COUNTER_REPLAY|BALANCE_MISMATCH|DEBT_MISMATCH|UNKNOWN_OPERATION|CARD_STATUS_MISMATCH`.
- `reconciliation_issues.status = OPEN|INVESTIGATING|RESOLVED`.

**Không tự sửa enums trong DB:** nếu cần thêm giá trị, gửi migration cho review trước.

### 7.4 Data formatting / conversion

| Dữ liệu | Android ↔ Backend | Backend ↔ DB | Backend ↔ Applet |
|---|---|---|---|
| `cardUid` | Chuỗi 16 hex uppercase, ví dụ `F04C123456789ABC` | `cards.card_uid CHAR(16)` | 8B raw, không phải ASCII hex 16B |
| `bookCopyCode` | Chuỗi 16 hex uppercase | `book_copies.copy_code CHAR(16)` | 8B raw |
| `studentCode` | String, tối đa giới hạn schema 12 ký tự; contract profile 12 **byte ASCII** | `VARCHAR(12)` | Profile 12B ASCII padded `00` (cần validate non-ASCII) |
| Full name/class | String Unicode UTF-8 | `VARCHAR` UTF8MB4 | name 48B UTF-8, class 32B UTF-8, pad `00`; cắt theo byte an toàn |
| Birth/expiry | `YYYY-MM-DD` | `DATE` | BCD `YYYYMMDD`, 4B |
| Timestamp | ISO-8601 UTC | `DATETIME(3)` UTC | uint32 Unix seconds UTC 4B BE |
| Money | Integer VND, API nên dùng JSON integer (không float) | `BIGINT UNSIGNED` | 4B BE uint32; history 3B uint24, validate overflow |
| Counter | Số nguyên không âm | `BIGINT UNSIGNED` | uint32 4B BE |
| Photo | JPEG binary / multipart tuỳ API được chốt | `students.avatar_url` ảnh UI (không phải bản chip) | JPEG max 3072B theo chunk 240B, encrypted in Applet |

**Lưu ý quan trọng:** `full_name` trong MySQL 150 ký tự không đồng nghĩa ghi được lên chip (48 **byte** UTF-8). Backend phải kiểm tra giới hạn chip ở bước issue/update và trả validation error có ý nghĩa, không cắt lén dữ liệu hoặc làm hỏng UTF-8. `student_code` contract yêu cầu ASCII 12 byte nhưng schema `VARCHAR(12)` có thể chứa non-ASCII; validate ở Backend.

> **[M2 v1.1 — ĐÃ DUYỆT 2026-12-03]** M2-D5: họ tên > 48 byte hoặc lớp/khoa > 32 byte UTF-8 (sau chuẩn hoá **Unicode NFC**) → **HTTP 422** `CARD_PROFILE_NOT_ENCODABLE` với `fieldErrors`, **không tự cắt**. M2-D4: ngày sinh **bắt buộc và hợp lệ** trước khi phát hành; không ghi `00000000` trong M2.

### 7.5 Migration và integrity

- SQL gốc `CREATE DATABASE smart_library`, InnoDB, utf8mb4; 10 `CREATE TABLE` trong Phụ lục B.
- Schema **đã tạo thủ công** theo trao đổi: không chạy lại Flyway V1/V2/V3 lên chính DB đó gây trùng bảng; có kế hoạch baseline migration hoặc môi trường mới.
- Không để Hibernate `ddl-auto=update` tự sửa live DB; dùng `validate`, review DDL/schema diff.
- Tất cả constraint đã có trong SQL sẽ được DB đảm bảo; Service còn phải enforce business rule, transaction & ownership.
- Trường `card_uid` chỉ phải lưu CardID do hệ thống phát hành/đọc thực tế; không tự generate rồi coi như chip đã tồn tại.

---

## 8. APDU — TỔNG QUAN ĐỂ TÍCH HỢP (CHI TIẾT Ở PHỤ LỤC A)

**APDU Contract v1.0** đã được soạn từ source JCIDE và đặc tả cũ, trạng thái **[BASELINE]**, chưa được đông cứng sau tests. **Đọc đầy đủ Phụ lục A** trước khi code `CardGateway` hoặc Applet.

### 8.1 Identifiers và command framing

```text
Package AID: F0 4C 49 42 00
Applet AID : F0 4C 49 42 00 01      (6 bytes)
SELECT     : 00 A4 04 00 06 F0 4C 49 42 00 01
CLA        : 80
Short APDU : CLA INS P1 P2 [Lc Data] [Le]
SW success : 90 00
```

**AID** trên là từ `TheThuVien.jcproj` trong source ZIP; cần kiểm tra **instance AID** được cài thật khi debug. **Không dùng** AID PinDemo `F01234567801` hay AID cũ `F04C49424341524401` cho CardGateway mới.

### 8.2 Danh sách lệnh, quyền và trạng thái source đã rà soát

| INS | Lệnh | Request Data | Response Data | Bảo vệ | ZIP cũ |
|---|---|---|---|---|---|
| `01` | ISSUE_CARD | 131B initial data | 0 | Blank only | Có handler |
| `04` | GET_STATUS | 0 | 11B | Trước PIN | Có; destroyed khác contract |
| `20` | VERIFY_PIN | 4–6B ASCII PIN | 0 | Mở phiên | Có |
| `24` | CHANGE_PIN | oldLen+oldPin+newLen+newPin | 0 | PIN/phiên | Có |
| `2C` | UNBLOCK | PUK8+newLen+newPin | 0 | PUK | Có |
| `30` | GET_INFO | 0 | 100B | PIN | Có |
| `31` | SET_INFO | 84B | 0 | PIN | Có |
| `32` | GET_PHOTO | P1P2 block index | <=240B | PIN | Có |
| `33` | SET_PHOTO | P1P2 block index+chunk <=240B | 0 | PIN | Có |
| `34` | RENEW_CARD | 12B | Receipt37B | PUK | Chưa có |
| `40` | BORROW | 12B | Receipt37B | PIN | Chưa có |
| `42` | RETURN | 12B | Receipt37B | PIN | Chưa có |
| `44` | GET_BORROWED | 0 | 0–80B | PIN | Chưa có |
| `46` | GET_HISTORY | P1 page 0/1 | 0–240B | PIN | Chưa có |
| `50` | TOPUP | 8B | Receipt37B | PIN | Chưa có |
| `52` | PAY_FINE | 8B | Receipt37B | PIN | Chưa có |
| `54` | GET_BALANCE | 0 | 8B | PIN | Chưa có |

**9/17** chỉ là số handler đã được nhìn thấy trong ZIP gốc; nó không khẳng định đã pass test hay source hiện tại không đổi.

### 8.3 Layouts byte-level bắt buộc

- `ISSUE_CARD` `Data[0..130]`: `CardID8`, `pinLength1`, `pinSlot6`, `PUK8`, `policy8`, `profile100`.
- `GET_STATUS` `Response[0..10]`: `state1`, `pinTries1`, `pukTries1`, `CardID8`.
- `GET_INFO` profile 100B: `studentId12`, `fullName48`, `birthDateBCD4`, `classDepartment32`, `expiryBCD4`.
- `SET_INFO` 84B: `fullName48 + birthDateBCD4 + classDepartment32`.
- `GET_BORROWED`: `n * 16B` với mỗi record `bookCopyId8 + borrowedAt4 + dueAt4`, max5.
- `GET_HISTORY`: `n*16B`, mỗi record `type1 + bookCopyId8 + timestamp4 + amount3`, page 0/1, max30.
- `GET_BALANCE`: `balance4 + debt4`.
- Receipt 37B: `cardId8 + type1 + bookCopyId8 + timestamp4 + amount4 + balanceAfter4 + debtAfter4 + counterAfter4`.
- Photo: logical payload `[imageLength2 + jpegBytes N]`; N<=3072; chunk <=240B, indices 0..12.
- Multi-byte unsigned BE; CardID/BookCopyID là raw bytes, không phải decimal.

### 8.4 Status Word và trách nhiệm xử lý

| SW | Ý nghĩa | Backend/Android hành động |
|---|---|---|
| `9000` | Thành công | Parse đúng data length/type |
| `63Cx` | PIN/PUK sai, còn x lần | Hiển thị tries, tuyệt đối không auto retry PIN |
| `6982` | Chưa xác thực PIN | Yêu cầu VERIFY_PIN |
| `6983` | PIN blocked/destroyed | GET_STATUS để phân biệt (sau khi Applet sửa destroyed) |
| `6985` | Trạng thái/chức năng không hợp lệ | Báo lỗi nghiệp vụ |
| `6901`–`6906` | Hết hạn, đủ 5, nợ, quá hạn, trùng sách, vượt số dư | **Contract mục tiêu** cho lệnh chưa có |
| `6A80` | Data/format/thời gian không hợp lệ | Backend input validation, không thử lại vô hạn |
| `6A84` | Ảnh quá lớn/không đủ bộ nhớ | Kiểm tra JPEG, capacity |
| `6A86` | Sai P1/P2 | Sửa encode/index |
| `6A88` | Không tìm thấy ảnh/record | Trả đúng ngữ cảnh |
| `6700` | Độ dài sai | Sửa APDU encode |
| `6D00`/`6E00` | INS/CLA không hỗ trợ | Xác minh version/contract |
| `6A82` (SELECT) | Không thấy applet AID | Kiểm tra install/instance/reader |
| `6F00` | Lỗi không xác định | Debug Applet, không retry lệnh ghi mù |

**SW thất bại không tạo receipt giao dịch thành công.** Với timeout không có SW sau lệnh có khả năng ghi, lưu `UNKNOWN` và đối soát trước retry.

### 8.5 Mối quan tâm còn mở của APDU Contract

- `GET_STATUS` khi destroyed: source cũ chặn; baseline yêu cầu đọc được.
- `PinManager.readData()` cũ giả định `setIncomingAndReceive()` nhận đủ một lần; cần nhận nhiều đợt và bảo vệ buffer.
- Validation P1/P2 cần nhất quán; `GET_HISTORY` dùng P1=0/1 và P2=00.
- Receipt `Le=25` 37 byte ở command case-4 cần test trên JCIDE/JAVACOS.
- Counter/receipt/history/atomicity của 8 handler còn thiếu chưa được kiểm nghiệm.
- AES-CBC/KDF 100 vòng SHA-256 và wrapping chưa đạt chứng minh bảo mật production; ghi nhận giới hạn đồ án.

---

## 9. LUỒNG NGHIỆP VỤ & TRANSACTION END-TO-END

### 9.1 Login

```mermaid
sequenceDiagram
  participant U as Android
  participant BE as Spring Boot/Security
  participant DB as MySQL
  U->>BE: GET /auth/me + HTTP Basic
  BE->>DB: Find user + BCrypt check + account status
  DB-->>BE: User + Role
  alt hợp lệ
    BE-->>U: 200 UserView (no credential)
  else sai/locked
    BE-->>U: 401
  end
```

Không có APDU trong bước login Android.

### 9.2 Card Reader (trước/sau PIN)

```mermaid
sequenceDiagram
  participant U as Android Card Reader
  participant BE as Spring Boot CardService
  participant DB as MySQL
  participant G as CardGateway/Simulator
  U->>BE: POST /card-sessions
  BE->>G: Select correct virtual card + SELECT AID
  BE->>G: GET_STATUS (INS 04)
  G-->>BE: cardId, state, tries + SW
  BE->>DB: Lookup student by CardID
  BE-->>U: state, tries, CardID + optional student name from DB
  Note over U: Chưa đọc trực tiếp profile/loans/balance của chip
  U->>BE: POST /sessions/{id}/verify-pin
  BE->>G: VERIFY_PIN (INS 20)
  G-->>BE: 9000 or SW error
  U->>BE: GET /sessions/{id}/profile
  BE->>G: GET_INFO (INS 30)
  G-->>BE: protected profile
  BE-->>U: profile DTO
```

### 9.3 Issue Card

1. Admin chọn hồ sơ student + **thẻ ảo BLANK thật**, nhập PIN/PUK ban đầu (không lưu chúng).
2. Backend kiểm tra account/permission, card/session mapping và student không có current card khác, policy/profile byte-length.
3. Backend trong transaction DB **ngắn** tạo metadata/card operation `PREPARED` (nếu schema/vòng đời cho phép), commit.
4. Backend chuyển `IN_FLIGHT`, gọi `ISSUE_CARD` ngoài transaction DB kéo dài.
5. Nếu `9000`: update `cards.issuance_status=ISSUED`, operation success; nếu SW failure: FAILED; nếu mất phản hồi: `UNKNOWN`, không issue lại ngay.
6. Nếu UNKNOWN: đọc GET_STATUS / kiểm tra CardID/instance để xác minh rồi mới quyết định cập nhật DB.

**Cần duyệt:** ai sinh CardID, thẻ BLANK được chọn thế nào, có hỗ trợ nhiều thẻ riêng, đồng bộ hồ sơ/ảnh ở bước nào.

> **[M2 v1.1 — ĐÃ DUYỆT 2026-12-03]**
> - Bước 1: **sinh viên nhập PIN**; **Android (ADMIN) sinh PUK** 8 số an toàn, thủ thư lưu giữ (M2-D2). Backend không lưu, không log, không trả lại PIN/PUK.
> - Bước 2: thêm kiểm DOB hợp lệ (M2-D4), byte-length → 422 (M2-D5), `expiresOn` theo Asia/Ho_Chi_Minh (M2-D7), GET_STATUS = BLANK.
> - Bước 5: `NOT_SENT` lưu là `FAILED` + `failure_reason` bắt đầu `NOT_SENT:` (M2-D11, không đổi schema).
> - Bước 6: reconcile theo `operationId` (M2-D10). Chỉ thẻ **không BLANK** báo đúng CardID của operation mới chuyển `RECONCILED`; thẻ BLANK/khác → giữ `UNKNOWN`, không giải phóng slot sinh viên, không ISSUE lần hai.
> - CardID: Backend sinh (M2-D1).

### 9.4 Borrow — tránh race condition và split-brain

1. ADMIN chọn student/card/session, quét copy; Backend lock/validate `book_copies` (sẵn, chưa revoked), ghi `card_operations.PREPARED`, giữ copy `RESERVED` với expiry hợp lệ, commit ngắn.
2. Sinh viên xác thực PIN trên **đúng thẻ/đúng session**, Backend gửi `VERIFY_PIN`.
3. Backend gửi `BORROW` APDU. Applet kiểm tra policy; atomic commit borrowed/history/counter, trả receipt 37B.
4. Backend kiểm tra receipt CardID/type/copy/counter, ghi `card_transactions`, loan, copy BORROWED và cập nhật snapshot, commit MySQL.
5. Nếu APDU thất bại chắc chắn: rollback reservation bằng workflow an toàn, không ghi loan.
6. Nếu timeout/no SW: operation `UNKNOWN`, không giải phóng RESERVED/không retry BORROW cho đến khi đối soát.
7. Khi commit DB thất bại **sau chip success**, dùng receipt/operation recovery, không giả định `@Transactional` rollback chip.

### 9.5 Return, Topup, Pay Fine

- RETURN: tìm loan/copy đang mượn ở DB và chip, PIN, RETURN, lấy receipt tính fine/balance/debt, DB cập nhật loan/copy/ledger.
- TOPUP: Admin xác nhận nhận tiền trước khi gửi lệnh; PIN; APPLET thay đổi balance → receipt; Backend ghi kết quả (quy trình xử lý tiền mặt UNKNOWN cần policy).
- PAY_FINE: PIN; APPLET trừ balance và debt → receipt; Backend cập nhật ledger.
- Mọi lệnh ghi thành công theo Contract đều xóa PIN session, giao dịch kế tiếp VERIFY lại.
- Với lỗi chưa rõ kết quả, **không tự động gọi lại** lệnh ghi để tránh double borrow/topup/pay.

### 9.6 Reconciliation

- So sánh `receipt.counterAfter` với `cards.last_counter` và lịch sử transaction server; kiểm tra số dư/nợ kỳ vọng. Không chỉ kiểm tra SW=9000.
- Counter không liên tục hoặc <= giá trị đã lưu → cảnh báo `COUNTER_GAP`/`COUNTER_REPLAY`.
- Balance/debt lệch → `BALANCE_MISMATCH`/`DEBT_MISMATCH`.
- UNKNOWN → giữ operation, tạo issue để thủ thư xử lý; khi có `GET_HISTORY` mới đối soát thêm, không xóa cảnh báo chỉ vì thao tác `GET_STATUS` thành công.

---

## 10. QUẢN LÝ NHIỀU THẺ ẢO — ĐIỂM CHƯA CHỐT PHẢI KIỂM CHỨNG

**[CẦN KIỂM CHỨNG, P0 trước khi issue cho nhiều sinh viên]**: JCIDE/JAVACOS/Oracle Simulator lựa chọn, đường truyền PC/SC hay socket và cách duy trì trạng thái độc lập chưa được xác nhận ở môi trường Backend.

**Yêu cầu bất biến:** Một thẻ ảo độc lập có Applet instance/state riêng; mọi SELECT/VERIFY/ISSUE/READ phải tác động vào cùng thẻ được chọn; không chia sẻ `OwnerPIN`, DEK, book list hoặc balance giữa các CardID khác nhau.

Backend chỉ được phép tạo `VirtualCardManager` production transport khi PoC chứng minh:

- Liệt kê/select đúng một virtual card/slot/container.
- SELECT Applet AID và GET_STATUS khớp CardID thực tế.
- A và B có trạng thái độc lập (PIN tries/balance/profile/counter).
- RESET/deselect/restart có hành vi giữ/xóa state đúng mô phỏng.
- Đóng session A không làm mất/chuyển trạng thái B; concurrency & locking được kiểm tra.
- Có chiến lược backup/persistence hợp lệ nếu Simulator restart, không tự coi row MySQL là khôi phục chip.

**Không tự thêm bảng `virtual_card_instances`** nếu chưa biết simulator mapping; có thể cần bổ sung schema sau PoC và migration được duyệt.

---

## 11. KẾ HOẠCH TRIỂN KHAI THEO MILESTONE

| Phase | Android | Backend | Applet | Exit criteria |
|---|---|---|---|---|
| 0 — Contract/Audit | Audit UI vs flow; báo mock | Inspect live 10 tables; Basic Auth plan | Audit source vs 17 INS | Matrix xung đột + quyết định phê duyệt |
| 1 — Identity | Login, role routing | HTTP Basic `/auth/me`, users, students CRUD | Không phụ thuộc | Security tests 401/403/ownership + Android login thật |
| 2 — Card PoC | Reader UI, GET_STATUS | `CardGateway`, transport, sessions | Fix GET_STATUS/readData/P1P2; test 9 handlers | SELECT+GET_STATUS đúng card, verify/getInfo thành công |
| 3 — Issue/Profile | Form issue/PIN/profile/photo | Issue + operations UNKNOWN, profile/photo | Stabilize ISSUE/PIN/PROFILE/PHOTO | Issue/verify/rename/upload on Simulator thật, DB đồng bộ |
| 4 — Borrow/Return | Borrow/return flow | Books,copies,loans/reservations | BORROW, RETURN, GET_BORROWED | Receipt/counter và inventory đồng bộ; race tests |
| 5 — Wallet/History | Balance, topup/fine, receipts | Ledger/reconciliation | TOPUP, PAY_FINE, GET_BALANCE, GET_HISTORY, RENEW | 17 INS test pass, UNKNOWN recovery, end-to-end demo |

Giai đoạn hiện tại: **Backend Agent bắt đầu Basic Auth + Student + Card metadata; Applet Agent audit và sửa 9 handler; Android Agent audit UI**. Không báo done chỉ dựa vào việc có class/method hoặc mock.

---

## 12. CHUẨN CODE, TEST & CI DÀNH CHO AGENT

### 12.1 Spring Boot coding conventions

Tham khảo project OrderManagement của nhóm (đọc source nếu repo/máy cho phép) như chuẩn về Controller mỏng, DTO Request/Response, Service/Repository, MapStruct, BusinessException/ErrorCode/GlobalExceptionHandler, transaction, pessimistic locking khi có race. **Không sao chép HTTP Basic từ ví dụ theo kiểu không kiểm tra account status; phải code status và ownership đúng.**

- Cấu trúc feature-first modular monolith; constructor injection; không dùng field injection cho dependencies.
- Không trả JPA Entity qua REST; MapStruct khi cần; không tạo interface vô nghĩa.
- Bean Validation + domain validation; error/status rõ; không lộ stacktrace.
- `@Transactional` giới hạn phạm vi DB; gọi APDU I/O ngoài transaction DB kéo dài. No N+1; pagination; DB constraints + row lock khi có race.
- Test JUnit5/Mockito/Spring Security Test; integration MySQL/Testcontainers nếu có; test builder/codec byte-level.
- Dùng git diff để review, không sửa code unrelated/secret/config phá môi trường.

### 12.2 Java Card coding conventions

- Không dùng Java SE APIs ngoài Java Card profile; kiểm tra khả năng API 2.2.2/JAVACOS.
- Validate `CLA/INS/P1/P2/Lc/Le`, buffer offset, chunk boundaries.
- Dữ liệu transient phải xóa theo session, không cấp phát persistent tùy tiện khi `process()`; tránh GC assumptions.
- Đảm bảo ownerPIN tries và reset/deselect, DEK/KEK không bị lộ qua log/persistent bản rõ.
- `JCSystem` transaction dùng có chủ đích, kiểm tra commit capacity; không dùng `arrayCopyNonAtomic` để mong rollback.
- Chạy golden APDU test vectors và negative tests, đặc biệt PUK/PIN blocked, ảnh chunk, reset/powerloss, counter.

### 12.3 Acceptance checklist tối thiểu

- [ ] Android/Backend cùng chốt method/path/DTO/role cho API đang code.
- [ ] Backend `GET /auth/me` 200 với Basic đúng; 401 không credential/sai/locked; STUDENT 403 ở admin APIs.
- [ ] CRUD students unique studentCode; ownership `/me` bảo vệ.
- [ ] JPA mappings khớp `SHOW CREATE TABLE`, không auto alter DB.
- [ ] SELECT AID và GET_STATUS byte 11B trên Simulator thật; đúng card ảo.
- [ ] ISSUE_CARD (131B) thành công, `GET_STATUS` active và MySQL ISSUED; không lưu PIN/PUK.
- [ ] VERIFY_PIN trước GET_INFO; trước PIN `6982`, sau PIN 100B; `GET_STATUS` được đọc trước PIN.
- [ ] Pin tries 3→2→1→0, unblock bằng PUK; destroyed GET_STATUS theo mục tiêu.
- [ ] PHOTO 1/240/241/3072B; reset giữa upload không tạo ảnh sai.
- [ ] Mượn/trả lock copy, 37B receipt, counter, reconcile, UNKNOWN timeout no blind retry.
- [ ] API không trả thông tin sinh viên khác, không log credentials/APDU secret.
- [ ] Unit+integration tests thực sự chạy và báo cáo pass/fail; demo thao tác thật không mock.

---

## 13. CHANGE CONTROL / QUY TRÌNH THAY ĐỔI HỢP ĐỒNG

**Mọi thay đổi API, schema, hoặc APDU phải đi theo bước:**

1. Tạo đề xuất với lý do: `ADR-YYYY-NNN` hoặc issue ở repo.
2. Ghi thay đổi cụ thể (old→new): API method/path/DTO; DB SQL migration; hoặc CLA/INS/offset/SW; ảnh hưởng Android/Backend/Applet.
3. Cung cấp backward compatibility plan, cập nhật test vectors/contract.
4. Ít nhất người phụ trách hai bên có liên quan review và chấp nhận.
5. Tăng version tài liệu, commit cùng source/tests; không chỉnh sửa contract âm thầm.

**Trường hợp còn mâu thuẫn:** ghi vào Open Decisions dưới đây, đánh dấu `BLOCKED` nếu ảnh hưởng triển khai. Không tự chốt bằng cách chọn một nguồn bất kỳ.

---

## 14. OPEN DECISIONS / RỦI RO CẦN CHỐT

| ID | Ưu tiên | Vấn đề / quyết định còn mở | Hành động |
|---|---|---|---|
| OD-01 | P0 | Simulator nào và CardTransport cụ thể, có nhiều thẻ ảo độc lập không? | Java Card + Backend PoC, ghi bằng chứng |
| OD-02 | P0 | Applet instance AID thực tế và `GET_STATUS destroyed` có khớp baseline? | Test JCIDE, sửa code/contract có review |
| OD-03 | P0 | Các lệnh APDU nhận nhiều đợt/chunk/Le trả receipt có hoạt động? | Golden/negative tests |
| OD-04 | P0 | HTTP Response envelope và path chính thức với Android Agent | API review, chốt DTO, OpenAPI |
| OD-05 | P0 | Schema MySQL live có đúng với SQL v1.1 không? | `SHOW CREATE TABLE`/schema diff, no data loss |
| OD-06 | P1 | Cấp lại thẻ khi còn active loans/debt trên thẻ cũ | Quy trình migrate/reconcile/khóa thẻ cũ |
| OD-07 | P1 | Nguồn sinh CardID 8 byte và quyền đổi/trùng CardID | Chốt khi issue PoC |
| OD-08 | P1 | Hạn thẻ, ngày xử lý late fine tính UTC hay timezone thư viện ở tầng hiển thị | Backend/QA chốt, không tự đổi timestamp chip |
| OD-09 | P1 | Khi timeout sau TOPUP hoặc BORROW, quy trình đối soát xác nhận kết quả | Thiết kế recovery/test, không auto retry |
| OD-10 | P1 | Chip KDF/CBC authenticity và card data tamper constraints | Đánh giá security; prototype limitations |
| OD-11 | P1 | Receipt `type=RENEW` có counter/amount như contract, `Le=25` case-4 | Applet + Backend test |
| OD-12 | P2 | Có cần bảng mapping `virtual_card_instances` sau PoC? | Chỉ migration khi có bằng chứng nhu cầu |

> **[M2 v1.1 — ĐÃ DUYỆT 2026-12-03]** OD-07 → **đã chốt** bởi M2-D1 (Backend sinh CardID). OD-08 → **đã chốt một phần** bởi M2-D7 (hạn thẻ kiểm theo Asia/Ho_Chi_Minh; late fine vẫn mở). OD-04 → envelope M2 đã chốt cho các endpoint M2 (M2-D13).

---

## 15. NGUỒN TÀI LIỆU, ĐƯỜNG DẪN & ONBOARDING AGENT

### 15.1 Các nguồn được dùng để lập bản này

| Nguồn | Vai trò | Trạng thái |
|---|---|---|
| `thiet-ke-he-thong.pdf` (11 trang) | Kiến trúc, usecases Admin A01–G05, Student U01–U10, simulator concerns | Yêu cầu thiết kế mới |
| `APDU_CONTRACT_SmartLibrary_v1.0.md` | AID, 17 INS, byte layouts, SW, open issues, tests | **BASELINE CHƯA FROZEN** — Phụ lục A chép nội dung đầy đủ |
| `The_Thu_Vien.zip` | 5 Java Card class + `.jcproj`, kiểm kê 9/17 handler | Source snapshot; không phải proof runtime |
| `smart_library_full.sql` v1.1 | Schema MySQL 10 bảng thực tế được thiết kế | Phụ lục B chép nguyên DDL; kiểm live trước dùng |
| `OrderManagement-review.zip` | Tham khảo coding quality backend | Không phải business spec Smart Library |
| `Đặc tả phân tích chi tiết_Thẻ thư viện thông minh.docx` | Tham khảo các chính sách/byte layout chưa được xác minh | **Nguồn cũ, không ưu tiên hơn quyết định mới** |

### 15.2 Bố trí trong Git repository

**Khuyến nghị** copy tài liệu này vào vị trí được mọi agent biết, ví dụ:

```text
SmartLibrary/
├── docs/
│   ├── SMART_LIBRARY_MASTER_SPEC_v1_0.md      <-- đọc đầu tiên
│   ├── apdu/APDU_CONTRACT_SmartLibrary_v1.0.md
│   ├── database/smart_library_full.sql
│   └── decisions/
├── android/   (nếu chung repo)
├── backend/
└── applet/
```

Nếu mỗi thành viên dùng **repo riêng**, copy cùng version tài liệu ở mỗi repo, quản lý revision/hash; không sửa độc lập ba bản. `AGENTS.md` ở repo tương ứng nên trỏ tới tài liệu này.

### 15.3 Prompt khởi tạo chuẩn cho Codex/AI Agent

> Bạn đang làm Smart Library. Trước mọi thay đổi, đọc đầy đủ `docs/SMART_LIBRARY_MASTER_SPEC_v1_0.md`, phần liên quan, APDU Contract và SQL schema. Phân biệt [CHỐT]/[BASELINE]/[ĐỀ XUẤT]/[CẦN KIỂM CHỨNG]. Đọc source hiện có, báo chỗ khác contract, không sửa âm thầm. Thực hiện chỉ trong phạm vi được giao, chạy build/test thực sự, và báo lại file đổi, API/INS liên quan, test pass/fail, blockers. Không ghi secret ra log và không làm thay đổi schema/hợp đồng mà chưa được duyệt.

**Lưu ý với Codex Terminal:** Resume hội thoại cũ bằng `codex resume`/`codex resume --last`; file master trong repo giúp phiên mới có context bền vững nhưng không tự đảm bảo tất cả code đã cập nhật đúng. Agent luôn cần `git diff`, source và tests để xác minh.

---

# PHỤ LỤC A — NGUYÊN VĂN APDU CONTRACT v1.0 (BASELINE, CHƯA FROZEN)

> Nội dung dưới đây được chép từ `APDU_CONTRACT_SmartLibrary_v1.0.md` đã lập trước đây, để file master **tự đủ thông tin** ngay cả khi agent không truy cập được Downloads/đường dẫn cục bộ. Nếu sửa, bắt buộc cập nhật cả file contract độc lập và phụ lục này theo cùng revision.

# SMART LIBRARY — APDU CONTRACT v1.0

**Ngày lập:** 2026-12-02  
**Trạng thái:** Bản chuẩn kỹ thuật đề xuất để nhóm xác nhận (baseline từ source + đặc tả), chưa chứng nhận đủ 17 lệnh chạy qua Simulator.  
**Nguồn đối chiếu:** `The_Thu_Vien.zip` (`LibraryApplet.java`, `PinManager.java`, `KeyManager.java`, `ProfileStore.java`, `PhotoStore.java`, `TheThuVien.jcproj`) và `Đặc tả phân tích chi tiết_Thẻ thư viện thông minh.docx` (mục 3, 5–9).

> **Quy tắc triển khai:** Phần **ĐÃ CÓ SOURCE** mô tả hành vi code hiện tại; phần **CHƯA CÓ SOURCE** là hợp đồng mục tiêu lấy từ đặc tả; các lựa chọn thêm được ghi **QUYẾT ĐỊNH V1 / CẦN ĐỒNG BỘ CODE**. Không gọi là `test pass` nếu chưa chạy APDU test trên JCIDE.

## 1. Định danh, thông điệp và định dạng chung

| Thuộc tính | Giá trị chốt ở v1.0 | Truy xuất |
|---|---|---|
| Package AID | `F0 4C 49 42 00` | `TheThuVien.jcproj` |
| Applet AID theo cấu hình source | **`F0 4C 49 42 00 01`** (6 byte) | `TheThuVien.jcproj` |
| Applet instance AID khi SELECT | Phải bằng AID cấu hình sau khi cài; xác minh bằng JCIDE / GlobalPlatform | Run/Install config |
| AID đề xuất trong đặc tả cũ | `F0 4C 49 42 43 41 52 44 01` (9 byte) — **KHÔNG dùng cho v1.0** | Đặc tả 8.1 |
| SELECT | `00 A4 04 00 06 F0 4C 49 42 00 01` | ISO 7816 SELECT by AID |
| CLA nghiệp vụ | `80` | `LibraryApplet.CLA_LIB` |
| P1/P2 | `00 00`, trừ photo index và history page | Đặc tả 8.2 |
| APDU | Short command APDU: `CLA INS P1 P2 [Lc Data] [Le]` | ISO 7816 / đặc tả 8.1 |
| Số nguyên 2/3/4 byte | Unsigned big-endian (dùng range check khi Java parse) | Đặc tả 8.1 |
| Mã thẻ / mã bản sao sách | 8 byte nguyên bản; lưu trong DB dạng hex 16 ký tự, không coi là số thập phân | Đặc tả 5.2 |
| PIN | ASCII `'0'..'9'`, dài 4–6 byte | Source & đặc tả |
| PUK | ASCII `'0'..'9'`, đúng 8 byte | Source & đặc tả |
| Thời gian | 4 byte Unix timestamp, giây UTC, big-endian | Đặc tả 8.1 |
| Ngày sinh / hạn thẻ | 4 byte BCD `YYYYMMDD` (vd 2027-12-31 → `20 27 12 31`) | Đặc tả 5.2 |
| Tiền | Số nguyên VND; 4 byte unsigned trong lệnh/biên nhận, 3 byte trong một bản ghi history | Đặc tả 5.2, 8.3 |
| SW thành công | `90 00` | Source & đặc tả 8.4 |
| Biên nhận | 37 byte dữ liệu + `90 00`; không sử dụng MAC tùy chọn 8 byte ở v1.0 | Đặc tả 8.3 |

**Không nhầm:** `Lc` là số byte Data *gửi đến thẻ*; `Le` là độ dài dữ liệu *mong đợi từ thẻ*. Lệnh đọc dạng case-2 chỉ có header 4 byte + `Le` (không gửi thêm một `Lc=00` trước `Le`). `90 00` là Status Word, không tính vào độ dài dữ liệu trả về.

### Các yêu cầu về trạng thái / phiên

- Blank (`00`): chưa phát hành, `ISSUE_CARD` được phép; `GET_STATUS` cũng được phép để kiểm tra tình trạng.
- Active (`01`): đã phát hành, PIN có lượt thử > 0.
- PIN blocked (`02`): trạng thái suy ra khi active nhưng số lượt thử PIN bằng 0; `UNBLOCK` dùng PUK vẫn phải dùng được.
- Destroyed (`03`): PUK sai hết 5 lần. **Quyết định v1.0:** `GET_STATUS` được phép trả `03` để UI phân biệt với khóa PIN; các nghiệp vụ còn lại trả `6983`. **Source hiện chặn cả GET_STATUS với `6983`, cần sửa.**
- `VERIFY_PIN` thành công mở phiên PIN và giải bọc DEK. `CHANGE_PIN`, `SET_INFO`, `SET_PHOTO` và các lệnh đọc được thiết kế không hủy phiên. `UNBLOCK` thành công kết thúc phiên, phải nhập PIN mới để đọc dữ liệu.
- **Sau** `BORROW`, `RETURN`, `TOPUP`, `PAY_FINE` thành công: xóa xác thực PIN + DEK tạm (FR-17). Lệnh ghi thất bại **không tự thay đổi** dữ liệu nghiệp vụ/counter. `RENEW_CARD` sử dụng PUK riêng, không dùng PIN; xóa DEK tạm trong luồng gia hạn.

## 2. Danh sách 17 lệnh — hợp đồng request/response

Quy ước trong bảng: `BE` = big-endian; `B` = byte; `N` = chiều dài; `R37` = receipt 37B. Trừ khi ghi khác, `P1=P2=00`, `CLA=80`. Status Word luôn đi cuối response.

| # | INS | Tên | Request `Data` / Lc | Response `Data` / Le gợi ý | PIN, phiên | Tình trạng ZIP |
|---:|:---:|---|---|---|---|---|
| 1 | `01` | `ISSUE_CARD` | `[CardID:8][PINlen:1][PINslot:6][PUK:8][Policy:8][Profile:100]` = **131B (`83`)** | Rỗng / không cần Le | Không, chỉ blank; kết thúc phiên | **Có handler** |
| 2 | `04` | `GET_STATUS` | Rỗng | `[state:1][pinLeft:1][pukLeft:1][CardID:8]` = **11B**, `Le=0B` | Không, không hủy phiên | **Có handler; cần sửa trạng thái destroyed** |
| 3 | `20` | `VERIFY_PIN` | `[PIN ASCII:4..6]`, `Lc=04..06` | Rỗng | Kiểm tra PIN; đúng mở phiên | **Có handler** |
| 4 | `24` | `CHANGE_PIN` | `[oldLen:1][oldPin:4..6][newLen:1][newPin:4..6]`, `Lc=10..14` | Rỗng | Cần VERIFY trước, không hủy phiên | **Có handler** |
| 5 | `2C` | `UNBLOCK` | `[PUK:8][newLen:1][newPin:4..6]`, `Lc=13..15` | Rỗng | PUK, không cần PIN; xóa phiên sau thành công | **Có handler** |
| 6 | `30` | `GET_INFO` | Rỗng | Hồ sơ **100B**, `Le=64` | Cần PIN, giữ phiên | **Có handler** |
| 7 | `31` | `SET_INFO` | `[name:48][dob:4][class:32]` = **84B (`54`)** | Rỗng | Cần PIN, giữ phiên | **Có handler** |
| 8 | `32` | `GET_PHOTO` | Rỗng; **P1P2 = chỉ số khối 16-bit BE `0000..000C`** | Tối đa **240B** mỗi khối; `Le=F0` | Cần PIN, giữ phiên | **Có handler** |
| 9 | `33` | `SET_PHOTO` | **P1P2 = chỉ số khối**, `Data` 1..240B; khối 0 bắt đầu `[imgLen:2]` | Rỗng | Cần PIN, giữ phiên | **Có handler** |
| 10 | `34` | `RENEW_CARD` | `[PUK:8][newExpiryBCD:4]` = **12B (`0C`)** | **R37**, `Le=25` | PUK, không dùng PIN | **CHƯA có handler** |
| 11 | `40` | `BORROW` | `[bookCopyId:8][timestamp:4]` = **12B (`0C`)** | **R37**, `Le=25` | Cần PIN; thành công xóa phiên | **CHƯA có handler** |
| 12 | `42` | `RETURN` | `[bookCopyId:8][timestamp:4]` = **12B (`0C`)** | **R37**, `Le=25` | Cần PIN; thành công xóa phiên | **CHƯA có handler** |
| 13 | `44` | `GET_BORROWED` | Rỗng | `n * 16B`, `n=0..5`, **0..80B**, `Le=50` | Cần PIN, giữ phiên | **CHƯA có handler** |
| 14 | `46` | `GET_HISTORY` | Rỗng; **quyết định v1:** P1 = page (`00` hoặc `01`), P2=`00` | `n * 16B`, `n=0..15`, **0..240B**, `Le=F0` | Cần PIN, giữ phiên | **CHƯA có handler; P1 cần lập trình đúng** |
| 15 | `50` | `TOPUP` | `[amountVnd:4][timestamp:4]` = **8B (`08`)** | **R37**, `Le=25` | Cần PIN; thành công xóa phiên | **CHƯA có handler** |
| 16 | `52` | `PAY_FINE` | `[amountVnd:4][timestamp:4]` = **8B (`08`)** | **R37**, `Le=25` | Cần PIN; thành công xóa phiên | **CHƯA có handler** |
| 17 | `54` | `GET_BALANCE` | Rỗng | `[balance:4][debt:4]` = **8B**, `Le=08` | Cần PIN, giữ phiên | **CHƯA có handler** |

**Đọc danh sách trả về:** `GET_BORROWED` và `GET_HISTORY` **không có byte count ở đầu**, theo đặc tả. Nếu `data.length == 0`, danh sách rỗng; nếu không thì `data.length` phải chia hết cho 16. Trả dữ liệu 0 byte có thể chỉ hiện `90 00`.

**Sửa ghi chú:** các giá trị `Le=25`, `Le=50`, `Le=F0` là cấu hình gửi lệnh ở phía CardGateway; phía Applet phải tôn trọng cơ chế truyền và thử nghiệm thực tế. Những lệnh chưa có source chưa thể khẳng định test pass.

## 3. Bố cục dữ liệu nhị phân

### 3.1 `ISSUE_CARD` (131B)

| Offset trong Data | Số byte | Trường | Định dạng |
|---:|---:|---|---|
| 0 | 8 | `cardId` | 8B raw |
| 8 | 1 | `pinLength` | 4..6 |
| 9 | 6 | `pinSlot` | PIN ASCII, đệm byte còn lại `00` |
| 15 | 8 | `puk` | ASCII 8 chữ số |
| 23 | 8 | `policy` | 1 maxBooks, 1 loanDays, 2 finePerDay, 4 debtThreshold |
| 31 | 100 | `profile` | Xem mục 3.2 |

Policy mặc định từ đặc tả: maxBooks=5, loanDays=14, finePerDay=2000, debtThreshold=50000 ⇒ **`05 0E 07 D0 00 00 C3 50`**. Số dư tối đa 5 triệu là chính sách cố định trên Applet, không có trong 8 byte này.

**Điểm kiểm thử:** `ISSUE_CARD` hiện code chỉ kiểm PIN/PUK đúng kiểu số, chưa kiểm pinSlot padding có thực sự `00`; nên bổ sung validator ở Backend và Applet.

### 3.2 `Profile` (100B)

| Offset | Byte | Trường | Định dạng |
|---:|---:|---|---|
| 0 | 12 | `studentId` | ASCII, đệm `00` |
| 12 | 48 | `fullName` | UTF-8, đệm `00` |
| 60 | 4 | `birthDate` | BCD `YYYYMMDD` |
| 64 | 32 | `classDepartment` | UTF-8, đệm `00` |
| 96 | 4 | `expiryDate` | BCD `YYYYMMDD` |

`SET_INFO` chỉ cập nhật 84 byte từ vị trí profile 12..95: `fullName48 + birthDate4 + classDepartment32`. MSSV và expiry **không** được thay qua SET_INFO. Backend phải cắt chuỗi theo **số byte UTF-8**, không phải số ký tự, để tránh cắt giữa một chuỗi byte UTF-8 nhiều byte.

### 3.3 `BorrowedRecord` (16B)

| Offset | Byte | Trường |
|---:|---:|---|
| 0 | 8 | `bookCopyId` (raw) |
| 8 | 4 | `borrowedAt` Unix seconds BE |
| 12 | 4 | `dueAt` Unix seconds BE |

Tối đa 5 bản ghi; bản ghi trống có ID 8 byte toàn `00` trong storage (response GET_BORROWED chỉ trả những bản ghi đang mượn).

### 3.4 `HistoryRecord` (16B)

| Offset | Byte | Trường |
|---:|---:|---|
| 0 | 1 | `type`: `01` BORROW, `02` RETURN, `03` TOPUP, `04` PAY_FINE, `05` RENEW_CARD |
| 1 | 8 | `bookCopyId` hoặc 8 byte `00` |
| 9 | 4 | `timestamp` Unix seconds BE |
| 13 | 3 | `amountVnd` unsigned 24-bit BE |

Lưu vòng **30 bản ghi**, trả **mới nhất trước**, 15 bản ghi mỗi trang (`P1=00/01` ở v1). **Lưu ý:** `amountVnd` trong history chỉ chứa tối đa 16.777.215; nếu nghiệp vụ tạo số tiền vượt ngưỡng, cần từ chối/giới hạn theo quy tắc đã thống nhất thay vì cắt mất byte.

### 3.5 `Receipt` (37B)

| Offset | Byte | Trường |
|---:|---:|---|
| 0 | 8 | `cardId` |
| 8 | 1 | `type` (`01..05`) |
| 9 | 8 | `bookCopyId` hoặc `0000000000000000` |
| 17 | 4 | `timestamp` Unix seconds BE |
| 21 | 4 | `amountVnd` unsigned BE |
| 25 | 4 | `balanceAfter` unsigned BE |
| 29 | 4 | `debtAfter` unsigned BE |
| 33 | 4 | `counterAfter` unsigned BE |

`BORROW`: amount=0; `RETURN`: amount=phí phạt; `TOPUP`: amount=tiền nạp; `PAY_FINE`: amount=tiền thanh toán; `RENEW_CARD`: amount=0. Đây là cách điền trường amount phù hợp với luồng đặc tả; Applet developer phải xác nhận trước khi chốt test golden vectors.

### 3.6 `GET_STATUS` (11B)

`state1 | pinTries1 | pukTries1 | cardId8`. `state=00` chưa phát hành, `01` active, `02` PIN blocked, `03` destroyed.

### 3.7 `Photo` (tối đa 3072B JPEG)

Dữ liệu logic cần truyền: `[imageLength:2B BE][jpegBytes: N]`, với `1 <= N <= 3072`. Chia thành khối tối đa 240B, số khối 1..13, chỉ số `0000..000C` trong P1/P2; khối 0 luôn chứa hai byte độ dài. Khi JPEG = 3072B, tổng payload=3074B ⇒ 12 khối × 240B + 1 khối 194B. Đọc GET_PHOTO ghép khối trả lại để lấy `imageLength + JPEG`. Khi upload chưa xong, ảnh không hợp lệ; cần gửi lại từ khối 0. Phía Android/Backend chịu trách nhiệm nén JPEG về ngưỡng này.

## 4. Status Word cần ánh xạ ở Backend

| SW | Ý nghĩa | Có trong source hiện tại? | Hướng xử lý Backend |
|---|---|---|---|
| `9000` | Thành công | Có | Parse data đúng độ dài, chuyển trạng thái nghiệp vụ |
| `63Cx` | PIN/PUK sai, còn `x` lượt | Có | Hiển thị lượt còn lại; không tự gửi lại |
| `6983` | PIN blocked / destroyed | Có | GET_STATUS để phân biệt sau khi sửa hành vi destroyed |
| `6982` | Chưa VERIFY_PIN | Có | Yêu cầu xác thực, không tự dùng PIN lưu sẵn |
| `6985` | Trạng thái/lệnh không cho phép | Có | Kiểm tra trạng thái, upload photo, issue trùng |
| `6901` | Thẻ hết hạn | **Chưa có**, theo đặc tả | Đề xuất luồng renew |
| `6902` | Đủ 5 sách | **Chưa có** | Chặn borrow |
| `6903` | Nợ phạt vượt ngưỡng | **Chưa có** | Chặn borrow |
| `6904` | Có sách quá hạn | **Chưa có** | Chặn borrow |
| `6905` | Đã mượn cùng bản sao | **Chưa có** | Chặn borrow |
| `6906` | Nạp vượt số dư tối đa | **Chưa có** | Không cập nhật ví |
| `6A80` | Dữ liệu không hợp lệ; thời gian lùi | Có một phần | Validation, chặn retry mù |
| `6A84` | Ảnh quá lớn / không đủ bộ nhớ | Có ở PhotoStore | Nén lại/kiểm tra lỗi môi trường |
| `6A86` | P1/P2 không hợp lệ | Có ở PhotoStore | Lỗi CardGateway hoặc page/index |
| `6A88` | Không tìm thấy ảnh/sách | Có ở PhotoStore; sách chưa có | Báo đúng ngữ cảnh |
| `6700` | Sai độ dài | Có | Lỗi serialization |
| `6D00` | INS không hỗ trợ | Có | Applet thiếu handler/sai INS |
| `6E00` | CLA không hỗ trợ | Có | Sai CLA |
| `6F00` | Lỗi không xác định | Theo nền tảng; có thể có | Log mã lỗi không kèm PIN/PUK, không tự retry giao dịch ghi |
| `6A82` | SELECT không tìm thấy AID | Theo môi trường SELECT | Kiểm tra install / instance AID / reader |

**Quy tắc API:** Một `SW != 9000` không được xem là biên nhận giao dịch thành công. Với lỗi kết nối mà không có SW, Backend phải coi trạng thái giao dịch là `UNKNOWN` nếu APDU ghi có thể đã được gửi đến thẻ.

## 5. Quy tắc nghiệp vụ phải được Applet + Backend thống nhất

1. **Borrow**: active, thẻ chưa hết hạn, không có sách quá hạn, nợ ≤50.000đ, chưa mượn đủ 5 cuốn, chưa có cùng bookCopyId. `dueAt = timestamp + 14*86400` theo policy. Fail không đổi dữ liệu/counter.
2. **Return**: bản sao đang tồn tại trên thẻ; `lateDays = max(0, ceil((returnTime-dueAt)/86400))`, `fine = lateDays*finePerDay`; nếu `balance < fine`, balance→0 và phần còn thiếu cộng vào debt.
3. **Topup**: amount >0; balanceAfter ≤5.000.000đ, **không tự trừ nợ**.
4. **Pay Fine**: 0 < amount ≤ balance và ≤ debt.
5. **Chronology**: mỗi giao dịch có timestamp không nhỏ hơn timestamp giao dịch trước; `6A80` nếu lùi. Việc cung cấp timestamp do Backend đảm nhiệm; Applet không có đồng hồ tin cậy riêng.
6. **Atomicity**: cập nhật dữ liệu nghiệp vụ, history và counter trong **cùng** transaction trên Java Card; counter tăng 1 cho mỗi giao dịch ghi thành công theo đặc tả. Việc `RENEW_CARD` dùng counter được quy định ở mục 7.9.
7. **PIN per transaction**: sau `BORROW/RETURN/TOPUP/PAY_FINE` thành công, clear phiên; tiếp tục một giao dịch ghi phải VERIFY_PIN lại. Các lệnh đọc không tự hủy phiên.
8. **Revoked card**: nằm trong MySQL (bảng `ThuHoi`); Backend **từ chối trước khi gửi** giao dịch, vì hiện không có INS `REVOKE`.
9. **Không log bí mật**: tuyệt đối không log PIN/PUK, PIN mới, KEK, DEK; bật TLS ở đường Android↔Backend và bảo vệ đường Backend↔simulator. Đặc tả v1 không có secure messaging APDU trên chip, vì vậy đây chưa phải thiết kế đủ để bảo vệ PIN trên mọi đường truyền sản xuất.

## 6. Test vectors minh họa (không thay thế test thật)

Các câu lệnh bên dưới dùng **AID Applet thư viện thật trong source**, không dùng AID PinDemo. Chuỗi ví dụ cho thẻ vừa phát hành và PIN=1234 là giả định **chỉ dành cho test**.

| Mục tiêu | Command APDU (hex) | Response mục tiêu |
|---|---|---|
| SELECT | `00 A4 04 00 06 F0 4C 49 42 00 01` | `9000` |
| GET_STATUS (trước issue) | `80 04 00 00 0B` | `00 03 05 [8 byte zero] 9000` |
| VERIFY_PIN `1234` | `80 20 00 00 04 31 32 33 34` | `9000` nếu đã issue PIN đó |
| GET_INFO | `80 30 00 00 64` | `100B + 9000` sau VERIFY |
| CHANGE_PIN `1234`→`5678` | `80 24 00 00 0A 04 31 32 33 34 04 35 36 37 38` | `9000` nếu đủ điều kiện |
| UNBLOCK PUK `87654321`, PIN mới `5678` | `80 2C 00 00 0D 38 37 36 35 34 33 32 31 04 35 36 37 38` | `9000` nếu PUK đúng |
| GET_PHOTO khối 0 | `80 32 00 00 F0` | `0..240B + 9000`, hoặc `6A88` nếu chưa có |
| RENEW_CARD đến 2027-12-31 | `80 34 00 00 0C 38 37 36 35 34 33 32 31 20 27 12 31 25` | `37B + 9000` **sau khi implement** |
| BORROW copy 0000000000012345, 2026-11-19 00:00 UTC | `80 40 00 00 0C 00 00 00 00 00 01 23 45 6A FE 3C 00 25` | `37B + 9000` **sau implement** |
| RETURN cùng copy / time | `80 42 00 00 0C 00 00 00 00 00 01 23 45 6A FE 3C 00 25` | `37B + 9000` **sau implement** |
| GET_BORROWED | `80 44 00 00 50` | `0..80B + 9000` **sau implement** |
| GET_HISTORY page 0 | `80 46 00 00 F0` | `0..240B + 9000` **sau implement** |
| GET_HISTORY page 1 | `80 46 01 00 F0` | `0..240B + 9000` **sau implement** |
| TOPUP 100.000 VND / time | `80 50 00 00 08 00 01 86 A0 6A FE 3C 00 25` | `37B + 9000` **sau implement** |
| PAY_FINE 2.000 VND / time | `80 52 00 00 08 00 00 07 D0 6A FE 3C 00 25` | `37B + 9000` **sau implement** |
| GET_BALANCE | `80 54 00 00 08` | `8B + 9000` **sau implement** |

**Quan trọng:** Đặc tả gốc mục 8.5 ghi ví dụ BORROW không có `Le` cuối; ở v1.0 các lệnh trả biên nhận được đề xuất dùng `Le=25`. Cả hai dạng lệnh cần được **kiểm tra trên JCIDE**; phía Applet/Reader phải thống nhất cách xử lý case-3/case-4 và buffer, không được giả định mặc nhiên dạng cũ sẽ luôn trả được 37 byte. Tương tự RENEW/BORROW/RETURN có `Le` ở bảng là **quyết định tích hợp**, không phải mẫu đã chạy thành công.

## 7. Những việc phải sửa/xác minh trước khi gọi v1.0 là frozen

| ID | Vấn đề | Nguồn | Quyết định / hành động | Trách nhiệm |
|---|---|---|---|---|
| C-01 | 2 AID khác nhau | Source vs đặc tả 8.1 | **Dùng AID source `F04C49420001`**, test SELECT | Cả nhóm |
| C-02 | GET_STATUS trên destroyed trả `6983` thay vì state=`03` | LibraryApplet dòng 80 | **Chốt mục tiêu GET_STATUS trả 11B mọi state**, sửa dispatch | Applet |
| C-03 | `PinManager.readData()` chỉ gọi `setIncomingAndReceive()` một lần | PinManager 119–127 | Nhận nhiều đợt bằng `receiveBytes`, kiểm tra tổng bytes | Applet |
| C-04 | Page lịch sử trong P1/P2 chưa tách rõ | Đặc tả 8.2 | **Chốt P1=page, P2=00**, 0–1; thêm validate `6A86` | Applet & Backend |
| C-05 | Receipt 37B, 8 INS còn thiếu | LibraryApplet TODO | Triển khai đúng layout, clear PIN và counter nguyên tử | Applet |
| C-06 | `GET_PHOTO`/`SET_PHOTO` dài 240B và ảnh nhiều khối | PhotoStore | Test 1, 240, 241, 3072B + reset giữa upload | Applet & Backend |
| C-07 | 9/17 handler đã có nhưng chưa test tích hợp | Source | Golden tests + log chỉ ghi APDU mã hóa đã ẩn dữ liệu PIN/PUK | Applet |
| C-08 | Giao dịch ghi phát sinh không rõ kết quả khi mất phản hồi | Kiến trúc thẻ + MySQL | Status `UNKNOWN`, đọc history/counter trước khi retry, không retry mù | Backend |
| C-09 | Giới hạn 3 byte amount history (16,777,215) | Đặc tả 5.2 | Quy tắc overflow (từ chối `6A80`) và test | Applet |
| C-10 | Quy tắc `Le=25` cho receipt chưa có test | Đặc tả 8.2 vs 8.5 | Xác nhận case-4 APDU trên JCIDE; cập nhật test vectors nếu đổi | Applet & Backend |
| C-11 | Chưa chốt cách quản lý nhiều thẻ ảo & session | Thiết kế Backend | Nêu rõ reader/slot/session → instance/thẻ thực tế, tránh dùng chung một trạng thái | Backend |
| C-12 | AES-CBC chưa bảo đảm tính toàn vẹn; KDF 100 SHA-256 yếu trước tấn công ngoại tuyến | Source + đặc tả | Ghi nhận giới hạn security prototype; đánh giá MAC/AEAD/KDF trước dùng thực | Nhóm |
| C-13 | P1/P2 của các lệnh mặc định chưa được validate đồng nhất trong source | LibraryApplet, PinManager | Quyết định v1: phải bằng `0000`, trừ photo index / history page; lỗi `6A86` | Applet |

## 8. Quy trình tích hợp và điều kiện nghiệm thu

1. **Applet developer** xác nhận C-01..C-07, C-09..C-10, implement 8 INS còn thiếu, chạy các test golden và negative tests trên JCIDE.
2. **Backend developer** tạo `ApduTransport`/`CardGateway`, `ApduCodec`, `StatusWordMapper`, `ReceiptParser`, `CardSessionService`, `ReconciliationService` theo file này. Không đưa business details APDU lên Controller/Android.
3. **Cả nhóm** chạy end-to-end: SELECT → GET_STATUS → VERIFY_PIN → BORROW → nhận receipt → lưu MySQL → VERIFY lại → GET_BORROWED → RETURN → đối soát counter.
4. **Chỉ đóng băng (frozen) v1.0** khi `actual INS/offsets/SW == contract`, có test vector pass, các thay đổi được Applet/Backend cùng xác nhận.

**Phụ lục — Cần test tối thiểu:** PIN sai 1/2/3 lần; PUK sai 5 lần; GET_STATUS destroyed; ISSUE_CARD trùng; GET_INFO trước PIN; CHANGE_PIN rồi đọc lại hồ sơ; ảnh thiếu/mất khối; borrow trùng, đủ 5, hết hạn, nợ vượt 50k, sách quá hạn; RETURN không có sách; TOPUP >5m; PAY_FINE >nợ hoặc >số dư; history vòng 30; transaction power-loss; receipt độ dài 37B và counter liên tục; reset/deselect xóa session.


---

# PHỤ LỤC B — MYSQL DDL v1.1 (NGUYÊN VĂN THIẾT KẾ 10 BẢNG)

> DDL dùng để so sánh với `SHOW CREATE TABLE` từ MySQL thực tế, **không được chạy lại vào DB đã có 10 bảng**. Nếu tạo môi trường sạch, chọn **một** chiến lược schema initialization, không vừa chạy script full vừa chạy lại các migration tạo bảng.

```sql
-- SMART LIBRARY - MYSQL SCHEMA v1.1
-- Target: MySQL 8.0.16+ (recommended 8.0.30+), InnoDB, utf8mb4.
-- Dates/timestamps stored in UTC by the Spring Boot application.
-- Use this script ONLY on a NEW / EMPTY database (no DROP statements).
-- Execute this OR the three Flyway migrations; do not use both on same schema.
-- SQL file does not create user passwords or store Smart Card PIN/PUK.

CREATE DATABASE IF NOT EXISTS smart_library
  CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci;
USE smart_library;

-- =============================================================
-- V1: AUTH + STUDENTS + CARDS + CARD OPERATIONS (4 TABLES)
-- =============================================================

CREATE TABLE users (
    id BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    username VARCHAR(80) NOT NULL,
    password_hash VARCHAR(255) NOT NULL,
    role VARCHAR(16) NOT NULL,
    status VARCHAR(16) NOT NULL DEFAULT 'ACTIVE',
    last_login_at DATETIME(3) NULL,
    created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    updated_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
    PRIMARY KEY (id),
    UNIQUE KEY uq_users_username (username),
    CONSTRAINT chk_users_role CHECK (role IN ('ADMIN', 'STUDENT')),
    CONSTRAINT chk_users_status CHECK (status IN ('ACTIVE', 'LOCKED', 'DISABLED'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE students (
    id BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    user_id BIGINT UNSIGNED NULL,
    student_code VARCHAR(12) NOT NULL,
    full_name VARCHAR(150) NOT NULL,
    date_of_birth DATE NULL,
    class_department VARCHAR(120) NULL,
    avatar_url VARCHAR(512) NULL,
    created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    updated_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
    PRIMARY KEY (id),
    UNIQUE KEY uq_students_user_id (user_id),
    UNIQUE KEY uq_students_student_code (student_code),
    CONSTRAINT fk_students_user FOREIGN KEY (user_id) REFERENCES users(id) ON DELETE SET NULL
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE cards (
    id BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    student_id BIGINT UNSIGNED NOT NULL,
    card_uid CHAR(16) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    issuance_status VARCHAR(16) NOT NULL DEFAULT 'PENDING',
    management_status VARCHAR(16) NOT NULL DEFAULT 'ACTIVE',
    applet_state TINYINT UNSIGNED NULL,
    pin_tries_left TINYINT UNSIGNED NULL,
    puk_tries_left TINYINT UNSIGNED NULL,
    expires_on DATE NULL,
    issued_at DATETIME(3) NULL,
    last_counter BIGINT UNSIGNED NULL,
    last_balance_vnd BIGINT UNSIGNED NULL,
    last_debt_vnd BIGINT UNSIGNED NULL,
    last_synced_at DATETIME(3) NULL,
    created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    updated_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
    -- Generated NULL for old revoked/replaced cards: allows historical cards.
    -- One current active-or-pending card per student via UNIQUE and MySQL NULL behavior.
    current_student_id BIGINT UNSIGNED GENERATED ALWAYS AS (
        CASE WHEN management_status = 'ACTIVE'
              AND issuance_status IN ('PENDING','ISSUED','UNKNOWN')
             THEN student_id ELSE NULL END
    ) STORED,
    PRIMARY KEY (id),
    UNIQUE KEY uq_cards_card_uid (card_uid),
    UNIQUE KEY uq_cards_current_student (current_student_id),
    UNIQUE KEY uq_cards_id_student (id, student_id),
    KEY ix_cards_student (student_id),
    CONSTRAINT fk_cards_student FOREIGN KEY (student_id) REFERENCES students(id),
    CONSTRAINT chk_cards_issuance CHECK (issuance_status IN ('PENDING','ISSUED','FAILED','UNKNOWN')),
    CONSTRAINT chk_cards_management CHECK (management_status IN ('ACTIVE','REVOKED','REPLACED')),
    CONSTRAINT chk_cards_applet CHECK (applet_state IS NULL OR applet_state BETWEEN 0 AND 3),
    CONSTRAINT chk_cards_pin_tries CHECK (pin_tries_left IS NULL OR pin_tries_left <= 3),
    CONSTRAINT chk_cards_puk_tries CHECK (puk_tries_left IS NULL OR puk_tries_left <= 5),
    CONSTRAINT chk_cards_uid_hex CHECK (card_uid REGEXP '^[0-9A-F]{16}$'),
    CONSTRAINT chk_cards_counter CHECK (last_counter IS NULL OR last_counter <= 4294967295)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE card_operations (
    id BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    idempotency_key VARCHAR(80) NOT NULL,
    card_id BIGINT UNSIGNED NOT NULL,
    actor_user_id BIGINT UNSIGNED NOT NULL,
    operation_type VARCHAR(24) NOT NULL,
    status VARCHAR(16) NOT NULL DEFAULT 'PREPARED',
    sw_hex CHAR(4) CHARACTER SET ascii COLLATE ascii_bin NULL,
    book_copy_code CHAR(16) CHARACTER SET ascii COLLATE ascii_bin NULL,
    amount_vnd BIGINT UNSIGNED NULL,
    failure_reason VARCHAR(255) NULL,
    started_at DATETIME(3) NULL,
    completed_at DATETIME(3) NULL,
    created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    updated_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
    PRIMARY KEY (id),
    UNIQUE KEY uq_operations_idempotency (idempotency_key),
    KEY ix_operations_card_status (card_id, status, created_at),
    KEY ix_operations_actor (actor_user_id),
    CONSTRAINT fk_operations_card FOREIGN KEY (card_id) REFERENCES cards(id),
    CONSTRAINT fk_operations_actor FOREIGN KEY (actor_user_id) REFERENCES users(id),
    CONSTRAINT chk_operations_type CHECK (operation_type IN (
      'ISSUE_CARD','CHANGE_PIN','UNBLOCK','SET_INFO','SET_PHOTO',
      'RENEW_CARD','BORROW','RETURN','TOPUP','PAY_FINE')),
    CONSTRAINT chk_operations_status CHECK (status IN (
      'PREPARED','IN_FLIGHT','SUCCEEDED','FAILED','UNKNOWN','RECONCILED')),
    CONSTRAINT chk_operations_sw CHECK (sw_hex IS NULL OR sw_hex REGEXP '^[0-9A-F]{4}$'),
    CONSTRAINT chk_operations_copy CHECK (book_copy_code IS NULL OR book_copy_code REGEXP '^[0-9A-F]{16}$')
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

-- =============================================================
-- V2: BOOKS + COPIES + LOANS (3 TABLES)
-- =============================================================

CREATE TABLE books (
    id BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    isbn VARCHAR(20) NULL,
    title VARCHAR(255) NOT NULL,
    author VARCHAR(255) NULL,
    category VARCHAR(120) NULL,
    publisher VARCHAR(200) NULL,
    created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    updated_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
    PRIMARY KEY (id),
    KEY ix_books_title (title),
    KEY ix_books_isbn (isbn)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE book_copies (
    id BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    book_id BIGINT UNSIGNED NOT NULL,
    copy_code CHAR(16) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    status VARCHAR(16) NOT NULL DEFAULT 'AVAILABLE',
    reserved_by_operation_id BIGINT UNSIGNED NULL,
    reserved_until DATETIME(3) NULL,
    created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    updated_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
    PRIMARY KEY (id),
    UNIQUE KEY uq_copies_code (copy_code),
    KEY ix_copies_book_status (book_id, status),
    KEY ix_copies_reserved_until (status, reserved_until),
    CONSTRAINT fk_copies_book FOREIGN KEY (book_id) REFERENCES books(id),
    CONSTRAINT fk_copies_reservation FOREIGN KEY (reserved_by_operation_id) REFERENCES card_operations(id),
    CONSTRAINT chk_copies_status CHECK (status IN ('AVAILABLE','RESERVED','BORROWED','LOST','DAMAGED')),
    CONSTRAINT chk_copies_code CHECK (copy_code REGEXP '^[0-9A-F]{16}$'),
    CONSTRAINT chk_copies_reservation CHECK (
        (status = 'RESERVED' AND reserved_by_operation_id IS NOT NULL AND reserved_until IS NOT NULL)
        OR (status <> 'RESERVED' AND reserved_by_operation_id IS NULL AND reserved_until IS NULL)
    )
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE loans (
    id BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    student_id BIGINT UNSIGNED NOT NULL,
    card_id BIGINT UNSIGNED NOT NULL,
    book_copy_id BIGINT UNSIGNED NOT NULL,
    borrow_operation_id BIGINT UNSIGNED NULL,
    return_operation_id BIGINT UNSIGNED NULL,
    borrowed_at DATETIME(3) NOT NULL,
    due_at DATETIME(3) NOT NULL,
    returned_at DATETIME(3) NULL,
    fine_vnd BIGINT UNSIGNED NOT NULL DEFAULT 0,
    created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    updated_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
    active_copy_id BIGINT UNSIGNED GENERATED ALWAYS AS (
        CASE WHEN returned_at IS NULL THEN book_copy_id ELSE NULL END
    ) STORED,
    PRIMARY KEY (id),
    UNIQUE KEY uq_loans_one_active_copy (active_copy_id),
    UNIQUE KEY uq_loans_borrow_operation (borrow_operation_id),
    UNIQUE KEY uq_loans_return_operation (return_operation_id),
    KEY ix_loans_student_date (student_id, borrowed_at),
    KEY ix_loans_card_student (card_id, student_id),
    KEY ix_loans_copy (book_copy_id),
    CONSTRAINT fk_loans_student FOREIGN KEY (student_id) REFERENCES students(id),
    CONSTRAINT fk_loans_card_student FOREIGN KEY (card_id, student_id) REFERENCES cards(id, student_id),
    CONSTRAINT fk_loans_copy FOREIGN KEY (book_copy_id) REFERENCES book_copies(id),
    CONSTRAINT fk_loans_borrow_op FOREIGN KEY (borrow_operation_id) REFERENCES card_operations(id),
    CONSTRAINT fk_loans_return_op FOREIGN KEY (return_operation_id) REFERENCES card_operations(id),
    CONSTRAINT chk_loans_dates CHECK (due_at >= borrowed_at AND (returned_at IS NULL OR returned_at >= borrowed_at))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

-- =============================================================
-- V3: RECEIPTS + REVOCATION + RECONCILIATION (3 TABLES)
-- =============================================================

CREATE TABLE card_transactions (
    id BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    card_id BIGINT UNSIGNED NOT NULL,
    operation_id BIGINT UNSIGNED NULL,
    book_copy_id BIGINT UNSIGNED NULL,
    actor_user_id BIGINT UNSIGNED NULL,
    counter_value BIGINT UNSIGNED NOT NULL,
    transaction_type VARCHAR(16) NOT NULL,
    transacted_at DATETIME(3) NOT NULL,
    amount_vnd BIGINT UNSIGNED NOT NULL,
    balance_after_vnd BIGINT UNSIGNED NOT NULL,
    debt_after_vnd BIGINT UNSIGNED NOT NULL,
    receipt_raw BINARY(37) NOT NULL,
    reconciliation_status VARCHAR(20) NOT NULL DEFAULT 'PENDING',
    created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    PRIMARY KEY (id),
    UNIQUE KEY uq_transactions_card_counter (card_id, counter_value),
    UNIQUE KEY uq_transactions_operation (operation_id),
    KEY ix_transactions_card_date (card_id, transacted_at),
    KEY ix_transactions_copy (book_copy_id),
    CONSTRAINT fk_transactions_card FOREIGN KEY (card_id) REFERENCES cards(id),
    CONSTRAINT fk_transactions_operation FOREIGN KEY (operation_id) REFERENCES card_operations(id),
    CONSTRAINT fk_transactions_copy FOREIGN KEY (book_copy_id) REFERENCES book_copies(id),
    CONSTRAINT fk_transactions_actor FOREIGN KEY (actor_user_id) REFERENCES users(id),
    CONSTRAINT chk_transactions_type CHECK (transaction_type IN ('BORROW','RETURN','TOPUP','PAY_FINE','RENEW_CARD')),
    CONSTRAINT chk_transactions_status CHECK (reconciliation_status IN ('PENDING','MATCHED','MISMATCHED','GAP')),
    CONSTRAINT chk_transactions_counter CHECK (counter_value <= 4294967295)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE card_revocations (
    card_id BIGINT UNSIGNED NOT NULL,
    revoked_by_user_id BIGINT UNSIGNED NOT NULL,
    reason VARCHAR(500) NOT NULL,
    revoked_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    PRIMARY KEY (card_id),
    CONSTRAINT fk_revocations_card FOREIGN KEY (card_id) REFERENCES cards(id),
    CONSTRAINT fk_revocations_user FOREIGN KEY (revoked_by_user_id) REFERENCES users(id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE reconciliation_issues (
    id BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
    card_id BIGINT UNSIGNED NOT NULL,
    operation_id BIGINT UNSIGNED NULL,
    issue_type VARCHAR(32) NOT NULL,
    status VARCHAR(16) NOT NULL DEFAULT 'OPEN',
    expected_counter BIGINT UNSIGNED NULL,
    observed_counter BIGINT UNSIGNED NULL,
    details VARCHAR(1000) NULL,
    resolved_by_user_id BIGINT UNSIGNED NULL,
    resolved_at DATETIME(3) NULL,
    created_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    PRIMARY KEY (id),
    KEY ix_issues_card_status (card_id, status, created_at),
    CONSTRAINT fk_issues_card FOREIGN KEY (card_id) REFERENCES cards(id),
    CONSTRAINT fk_issues_operation FOREIGN KEY (operation_id) REFERENCES card_operations(id),
    CONSTRAINT fk_issues_resolver FOREIGN KEY (resolved_by_user_id) REFERENCES users(id),
    CONSTRAINT chk_issues_type CHECK (issue_type IN (
        'COUNTER_GAP','COUNTER_REPLAY','BALANCE_MISMATCH',
        'DEBT_MISMATCH','UNKNOWN_OPERATION','CARD_STATUS_MISMATCH')),
    CONSTRAINT chk_issues_status CHECK (status IN ('OPEN','INVESTIGATING','RESOLVED'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

-- Verify that all expected tables exist:
SHOW TABLES;
```

---

# PHỤ LỤC C — APDU TEST CHECKLIST (BASELINE)

# Smart Library — APDU Test Checklist v1.0

Mỗi ca chỉ đánh dấu `[x]` sau khi thực sự chạy trên JCIDE và lưu kết quả. `9/17 có handler` không đồng nghĩa test pass.

## A. Cài đặt / định danh
- [ ] A01. LOAD/INSTALL `library.cap` thành công, instance AID thực tế `F04C49420001`.
- [ ] A02. SELECT `00 A4 04 00 06 F0 4C 49 42 00 01` ⇒ `9000`.
- [ ] A03. SELECT AID khác ⇒ `6A82` hoặc mã lỗi chọn ứng dụng tương ứng.
- [ ] A04. Gửi CLA khác `80` ⇒ `6E00` sau khi đã SELECT.
- [ ] A05. Gửi INS khác bộ 17 lệnh ⇒ `6D00`.

## B. Phát hành + bảo mật
- [ ] B01. GET_STATUS thẻ mới ⇒ `00 03 05 + CardID8 + 9000` (11 byte).
- [ ] B02. ISSUE_CARD đủ 131 byte ⇒ `9000`, sau đó GET_STATUS state=01.
- [ ] B03. ISSUE_CARD lần 2 ⇒ `6985`.
- [ ] B04. VERIFY_PIN hợp lệ ⇒ `9000`; GET_INFO ⇒ 100B.
- [ ] B05. GET_INFO trước VERIFY ⇒ `6982`.
- [ ] B06. PIN sai lần 1/2/3 ⇒ `63C2`, `63C1`, `6983`.
- [ ] B07. PUK mở khóa thành công ⇒ `9000`; PIN mới verify được.
- [ ] B08. PUK sai 5 lần ⇒ destroyed; GET_STATUS trả state=03 sau khi sửa C-02.
- [ ] B09. CHANGE_PIN sai oldPin / newPin trùng / newPin không hợp lệ ⇒ SW đúng và không đổi dữ liệu.
- [ ] B10. CHANGE_PIN thành công ⇒ dữ liệu GET_INFO đọc được bằng PIN mới.
- [ ] B11. Deselect/reset ⇒ PIN session bị xóa; bộ đếm PIN sai không được hồi phục trái phép.

## C. Hồ sơ / ảnh
- [ ] C01. GET_INFO trả 100B đúng offsets MSSV, name, dob, class, expiry.
- [ ] C02. SET_INFO 84B thay name/dob/class nhưng giữ MSSV, expiry.
- [ ] C03. SET_PHOTO/GET_PHOTO ảnh nhỏ (<240B payload cả 2B length) ⇒ đúng bytes.
- [ ] C04. JPEG 3072B ⇒ 13 khối, khối cuối 194B.
- [ ] C05. Ảnh 3073B ⇒ `6A84`.
- [ ] C06. Truyền sai thứ tự khối / reset giữa upload ⇒ báo lỗi phù hợp, không coi ảnh chưa hoàn tất là valid.
- [ ] C07. Giao dịch truyền APDU nhiều đợt tới được applet, không cắt dữ liệu.

## D. Gia hạn và nghiệp vụ (chỉ test sau khi Applet có handler)
- [ ] D01. RENEW_CARD PUK đúng / date hợp lệ ⇒ expiry mới, receipt 37B, counter tăng.
- [ ] D02. BORROW 1 sách ⇒ borrowed record 16B, receipt 37B, PIN session clear.
- [ ] D03. BORROW trùng ⇒ `6905`; đã đủ 5 cuốn ⇒ `6902`.
- [ ] D04. BORROW thẻ hết hạn ⇒ `6901`; nợ vượt 50000 ⇒ `6903`; sách quá hạn ⇒ `6904`.
- [ ] D05. RETURN đúng hạn ⇒ fine 0, xóa sách, receipt 37B.
- [ ] D06. RETURN quá hạn ⇒ `ceil(days)*2000`; số dư/nợ cập nhật đúng.
- [ ] D07. RETURN sách không mượn ⇒ `6A88` và không đổi counter.
- [ ] D08. TOPUP amount hợp lệ ⇒ số dư tăng; vượt 5m ⇒ `6906`.
- [ ] D09. PAY_FINE amount > debt hoặc > balance ⇒ `6A80`.
- [ ] D10. GET_BALANCE trả 8B big-endian đúng.
- [ ] D11. GET_HISTORY page0/page1 trả record16B, newest-first, vòng tối đa 30.
- [ ] D12. Timestamp giao dịch lùi ⇒ `6A80`, không thay đổi state.
- [ ] D13. Giao dịch ghi thành công => yêu cầu PIN lại cho giao dịch tiếp theo.
- [ ] D14. Receipt parse đúng 8+1+8+4+4+4+4+4=37B, counter tăng đúng +1.
- [ ] D15. Mất nguồn/trình giả lập bị ngắt trong transaction => không còn dữ liệu nửa vời.

## E. Tích hợp Backend
- [ ] E01. CardGateway có thể SELECT, GET_STATUS, VERIFY_PIN và parse status.
- [ ] E02. PIN/PUK không xuất hiện trong log hoặc exception messages.
- [ ] E03. Unknown outcome khi APDU ghi mất response => không tự retry mù.
- [ ] E04. Receipt lưu vào MySQL với unique `(CardID, Counter)`.
- [ ] E05. Đối soát mismatch counter và balance/debt phát cảnh báo.
- [ ] E06. Thẻ bị thu hồi trong MySQL bị từ chối trước khi BORROW/RETURN.

---

## 16. CHANGE LOG

### v1.1 — 2026-12-03 — Quyết định M2 (Project Lead duyệt M2-D1…M2-D13)

Nguồn: `docs/handoffs/M2_CONTRACT_DECISION_RESULT.md` (đề xuất), duyệt bởi Project Lead; triển khai trong Backend, REST contract `REST_API_CONTRACT_M2_APPROVED.md` v1.0. APDU Contract v1.0 và schema MySQL v1.1 **không đổi**.

| ID | Cũ (v1.0) | Mới (v1.1) | Mục |
|---|---|---|---|
| M2-D1 | OD-07 mở; ví dụ client gửi `cardUid` | Backend sinh CardID `SecureRandom` 8 byte, kiểm trùng DB | §6.5, §9.3, §14 |
| M2-D2 | Admin nhập `initialPin`/`initialPuk` | Sinh viên nhập `pin` 4–6 số; Android (ADMIN) sinh `puk` 8 số an toàn, thủ thư lưu giữ; PUK trong request, **không** trong response | §6.5, §9.3 |
| M2-D3 | — | Không giữ/replay PUK trong RAM Backend | §6.5 |
| M2-D4 | Không quy định DOB rỗng | DOB bắt buộc hợp lệ; không ghi `00000000` | §7.4, §9.3 |
| M2-D5 | "không cắt lén" | Vượt 48/32 byte UTF-8 (NFC) → 422, không cắt | §7.4 |
| M2-D6 | `policy` trong request | Backend quản lý, mặc định APDU Contract, cấu hình server | §6.5 |
| M2-D7 | OD-08 mở | `expiresOn` bắt buộc, theo Asia/Ho_Chi_Minh, ≤ 10 năm | §6.5, §14 |
| M2-D8 | Header hoặc field | Field `idempotencyKey` trong body | §4.2 |
| M2-D9 | Mã đề xuất `CARD_PUK_BLOCKED`… | Giữ ErrorCode Backend gồm `CARD_DESTROYED`; không 401/403 cho PIN | §4.3 |
| M2-D10 | §9.3 bước 6 chưa có endpoint | `POST /cards/operations/{operationId}/reconcile`; không chứng minh được đúng thẻ → giữ UNKNOWN | §5.3, §9.3 |
| M2-D11 | Enum không có NOT_SENT | `FAILED` + `failure_reason` `NOT_SENT:`; không đổi schema | §9.3 |
| M2-D12 | "Session owner/ADMIN", STUDENT own card | M2: chỉ ADMIN, chỉ chủ phiên | §5.3 |
| M2-D13 | `{code,message,requestId}` | Thêm `error.details` (không bí mật) | §4.2 |

**Chưa nghiệm thu:** REST E2E M2 trên JCIDE thật chưa chạy; xem `M2_BACKEND_CONTRACT_FREEZE_RESULT.md`.

### v1.0 — 02/12/2026

Baseline ban đầu (nội dung gốc giữ nguyên trong tài liệu này).
