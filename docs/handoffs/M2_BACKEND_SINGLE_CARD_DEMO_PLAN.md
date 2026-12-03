# M2B.3 — Kế hoạch demo một thẻ ảo trên database `smart_library` hiện có

> **Ngày:** 2026-12-03 (ICT). **Loại:** kế hoạch, chỉ đọc. **Không** thay đổi dữ liệu, schema hay trạng thái thẻ.
> Lượt này không gửi APDU nào, không mở card session, không tạo sinh viên, không ISSUE.
> **Quyết định Project Lead (M2B.3):** dùng một JCIDE/JAVACOS Simulator với một thẻ ảo tại một thời điểm, trên DB `smart_library` hiện có. Không tạo DB, schema hay bảng mới, không xoá dữ liệu. Mỗi lần phát hành lại sau khi JCIDE được khởi tạo về BLANK sẽ dùng **một hồ sơ sinh viên giả mới, chưa từng có thẻ**. Đây là giới hạn của môi trường demo, không phải thiết kế quản lý thẻ production.

## 1. Runtime và contract

| Mục | Giá trị |
|---|---|
| Backend DEV | PID **221996** (khởi động 19:18:55), jar build từ commit **`6ca55a2`** (M2 v1.0). HEAD hiện tại `7d8a96e` chỉ thêm tài liệu, không đổi code |
| REST Contract | `docs/contracts/REST_API_CONTRACT_M2_APPROVED.md`, **v1.0 APPROVED/FROZEN** (M2-D1..D13) |
| Database | MySQL DEV `smart_library`. Hibernate `ddl-auto=validate` đã pass khi khởi động, nên các cột entity (gồm `cards.current_student_id`) tồn tại đúng kiểu |
| Cách kiểm tra lượt này | REST `GET` bằng tài khoản ADMIN. Không dùng client MySQL vì không có `DB_PASSWORD` trong lượt này; Backend không cần mật khẩu này để đọc qua API |

## 2. Kết quả kiểm tra DB hiện tại (chỉ đọc, 2026-12-03 ~19:5x ICT)

| Truy vấn (ADMIN) | Kết quả |
|---|---|
| `GET /api/v1/cards?size=100` | **0 thẻ** (`totalElements: 0`) |
| `GET /api/v1/cards?issuanceStatus=UNKNOWN` | 0 |
| `GET /api/v1/students?size=200` | **2 sinh viên**: `id=2 DEV0001` (có tài khoản STUDENT `userId=4`), `id=3 E2E1203A` (không có tài khoản) |
| `GET /api/v1/students/2/cards`, `/students/3/cards` | đều `[]` |
| `GET /api/v1/students?keyword=M2DEMO` | 0, nên mã đề xuất ở §4 còn trống |
| `card_operations` | **0**. `card_operations.card_id` là `NOT NULL` + FK tới `cards`, và `cards` đang trống |

Kết luận:
- Hiện **không có** dữ liệu thẻ cũ nào trong `smart_library`. Các lượt trước (M1/M2A) chỉ chạy integration test trên DB `smart_library_test`, M2B.1 chỉ đọc.
- Thẻ JCIDE `F102030405060708` (fixture Applet, ACTIVE) **không có** dòng trong `cards`.
- Không có gì cần dọn dẹp, và cũng không được dọn.

## 3. Ràng buộc chống phát hành trùng

Nguồn: `smart_library_full.sql`, entity `Card`, `IssueJournal` và `CardIssueService`.

| Ràng buộc | Tác dụng |
|---|---|
| `students.uq_students_student_code` + kiểm tra `STUDENT_CODE_ALREADY_EXISTS` (409) | MSSV duy nhất. `POST /students` chuẩn hoá MSSV (trim + UPPERCASE) |
| `cards.current_student_id` (generated STORED) = `student_id` khi `management_status='ACTIVE'` **và** `issuance_status IN ('PENDING','ISSUED','UNKNOWN')`, ngược lại `NULL`; kèm **`UNIQUE uq_cards_current_student`** | Mỗi sinh viên có **tối đa 1 thẻ hiện hành**. Thẻ `FAILED`, `REVOKED` hoặc `REPLACED` không chiếm suất |
| `cards.uq_cards_card_uid` + `chk_cards_uid_hex` (`^[0-9A-F]{16}$`) | CardID duy nhất toàn bảng. Backend sinh bằng SecureRandom 8 byte và kiểm tra trùng trước khi ghi (M2-D1) |
| `card_operations.uq_operations_idempotency` | Mỗi `idempotencyKey` chỉ ứng với một operation. Gửi lại cùng key là **replay** (200, `replayed=true`), không gửi APDU lần hai |
| `CardIssueService.issueNew` | Lần lượt kiểm tra: `expiresOn` → sinh viên tồn tại → profile mã hoá được (422) → session tồn tại và thuộc đúng ADMIN đó → `studentHasCurrentCard` (409 `STUDENT_ALREADY_HAS_CARD`) → GET_STATUS phải BLANK (409 `CARD_NOT_BLANK`). **Chỉ sau tất cả** mới ghi journal. `IssueJournal.prepare` kiểm tra lại suất trong cùng transaction, unique index chặn race |
| Claim theo `idempotencyKey` trong RAM | Chặn hai request đồng thời cùng key (409 `CARD_OPERATION_IN_PROGRESS`). Chỉ đúng khi có **một** instance Backend |

> Unique index `uq_cards_current_student` trên DB live **chưa được đọc trực tiếp** từ `information_schema` trong lượt này (không có DB password). Hibernate validate chỉ xác nhận cột, không xác nhận index. Project Lead hoặc người giữ mật khẩu có thể xác nhận bằng SQL chỉ đọc ở §8.1 trước E2E.

## 4. Hồ sơ sinh viên giả đề xuất (CHƯA tạo, chờ Project Lead cho phép)

| Field | Giá trị đề xuất | Kiểm tra |
|---|---|---|
| `studentCode` | **`M2DEMO01`** | 8 byte ASCII. Thoả `POST /students` (`^[A-Za-z0-9]{4,12}$`, không cho phép `-`) và ISSUE (ASCII in được, 1..12 byte). Hiện chưa tồn tại |
| `fullName` | **`Sinh Viên Demo Phát Hành`** | 27 byte UTF-8 sau NFC (≤ 48). Tên rõ ràng là giả, không phải người thật |
| `dateOfBirth` | **`2005-03-15`** | Trong khoảng 1900-01-01..hôm nay. `@Past` OK |
| `classDepartment` | **`Demo M2 CNTT`** | 12 byte (≤ 32) |
| `avatarUrl` | bỏ trống | — |
| Tài khoản STUDENT | **Không cần.** `POST /cards/issue` chỉ cần `studentId`. ISSUE không đọc `users`, nên tạo/liên kết tài khoản là việc khác | — |

Lệnh tạo, **chỉ chạy khi Project Lead cho phép**, bằng ADMIN:

```http
POST /api/v1/students
Content-Type: application/json

{"studentCode":"M2DEMO01","fullName":"Sinh Viên Demo Phát Hành","dateOfBirth":"2005-03-15","classDepartment":"Demo M2 CNTT"}
```

- Kết quả mong đợi: **201**, ghi lại `data.id` (gọi là `S`). 409 `STUDENT_CODE_ALREADY_EXISTS` nghĩa là mã đã bị dùng; chuyển sang `M2DEMO02`.
- Mỗi lần khởi tạo lại JCIDE sau đó dùng mã kế tiếp: `M2DEMO02`, `M2DEMO03`, …

**Body phải gửi UTF-8.** Trên Windows nên gửi từ file UTF-8 hoặc từ Android, không gõ thẳng tiếng Việt vào `curl` trong `cmd`. Sau khi tạo, kiểm tra `GET /students/{S}` trả đúng `fullName` có dấu.

## 5. Backend tạo `cards` và `card_operations` thế nào khi Android gọi `POST /api/v1/cards/issue`

Request (contract §1): `{idempotencyKey, sessionId, studentId, pin, puk, expiresOn}`.
- PIN 4–6 chữ số, do sinh viên nhập.
- PUK đúng 8 chữ số, do app ADMIN sinh.
- `expiresOn` phải sau hôm nay và không quá 10 năm (giờ Asia/Ho_Chi_Minh).

1. **Validate, chưa ghi DB:** kiểm tra lần lượt như §3. Mọi lỗi ở bước này trả 4xx và **không** tạo dòng nào.
2. **Transaction 1 (`prepare`):** INSERT `cards` (`student_id=S`, `card_uid` = CardID mới 16 hex, `issuance_status='PENDING'`, `management_status='ACTIVE'`, `expires_on`). Dòng này chiếm suất hiện hành của `S`. Cùng transaction đó INSERT `card_operations` (`operation_type='ISSUE_CARD'`, `status='PREPARED'`, `idempotency_key`, `actor_user_id`=ADMIN).
3. **Một exclusive unit PC/SC:**
   - GET_STATUS, phải vẫn BLANK;
   - **Transaction 2:** `status='IN_FLIGHT'`, `started_at`, commit **trước** khi gửi;
   - **ISSUE_CARD đúng một lần**;
   - GET_STATUS đọc lại.
4. **Transaction 3, theo bằng chứng:**
   - SW **9000** và đọc lại thấy CardID khớp: operation `SUCCEEDED` (`sw_hex='9000'`, `completed_at`); card `ISSUED` (`issued_at`, cập nhật `applet_state`, `pin_tries_left`, `puk_tries_left`, `last_synced_at`). Trả **201**.
   - SW khác 9000: operation `FAILED` (`sw_hex`, `failure_reason`), card `FAILED`, giải phóng suất. 6985 trả 409 `CARD_NOT_BLANK`, các SW khác trả `CARD_COMMAND_REJECTED`.
   - Chưa gửi được: operation `FAILED` với `failure_reason` bắt đầu bằng `NOT_SENT:`, card `FAILED`.
   - Đã gửi nhưng không có SW: operation **`UNKNOWN`**, card **`UNKNOWN`**, **giữ suất**. Trả 409 `CARD_OPERATION_UNKNOWN` kèm `details.operationId`. **Không gửi lại.** Chỉ xử lý bằng `POST /cards/operations/{id}/reconcile`, và chỉ chuyển thành `RECONCILED`/`ISSUED` khi chip báo không phải BLANK **và** đúng CardID.

PIN và PUK không được lưu ở đâu. Chúng bị xoá khỏi bộ nhớ sau request; không log, không có trong response hay `failure_reason`.

## 6. Xác nhận sinh viên mới chưa có thẻ PENDING/ISSUED/UNKNOWN trước khi phát hành

Không cần mật khẩu DB, dùng ADMIN:
- `GET /api/v1/students/{S}/cards` phải trả `[]`, hoặc chỉ thẻ có `current=false` (FAILED/REVOKED/REPLACED).
- `GET /api/v1/cards?studentId={S}` cho kết quả tương tự.

Bất kỳ thẻ nào có `current=true` (PENDING, ISSUED hoặc UNKNOWN với management ACTIVE) đều chặn ISSUE với 409 `STUDENT_ALREADY_HAS_CARD`. Khi đó **dùng sinh viên mới khác**, không sửa dòng cũ. Backend vẫn tự kiểm tra lại điều này trước khi ghi (§3), nên bước này chủ yếu để biết trước kết quả.

## 7. Dữ liệu thẻ cũ có chặn phát hành cho sinh viên mới không?

**Không.**
- Hiện `cards` đang trống (§2).
- Kể cả khi đã có thẻ từ các lượt demo trước:
  - suất hiện hành tính **theo từng `student_id`**, nên thẻ của sinh viên khác không ảnh hưởng `S`;
  - CardID mới được sinh ngẫu nhiên và kiểm tra trùng với mọi `card_uid` cũ, nên không va chạm;
  - `idempotencyKey` mới (UUID) không trùng key cũ.
- Thẻ cũ chỉ chặn **chính sinh viên** của nó: dòng PENDING, ISSUED hoặc UNKNOWN đang ACTIVE. Đây là lý do mỗi lần cần một sinh viên giả mới.

## 8. Checklist một lần Android E2E ISSUE_CARD

Điều kiện trước: Backend PID 221996 (hoặc một instance duy nhất build từ `6ca55a2`), chỉ một bên dùng reader, JCIDE đã được **Applet/Project Lead** khởi tạo về **BLANK**. Backend **không** reset hay terminate JCIDE.

| # | Bước | Mong đợi | ✔ |
|---|---|---|---|
| 0 | Project Lead cho phép tạo `M2DEMO01` và khởi tạo JCIDE về BLANK | có xác nhận | ☐ |
| 1 | ADMIN đăng nhập: `GET /auth/me` | 200, role ADMIN | ☐ |
| 2 | Tạo sinh viên (§4) | 201, ghi lại `S` | ☐ |
| 3 | `GET /students/{S}/cards` | `[]` | ☐ |
| 4 | Android: Insert, `POST /card-sessions` (timeout ≥ 10 s) | 201; `status.appletState` = **BLANK**, chưa có CardID đã phát hành, `cardId`/`studentId` null | ☐ |
| 5 | Sinh viên nhập PIN (4–6 số), app sinh PUK 8 số, tạo `idempotencyKey` UUID **một lần** và giữ lại | — | ☐ |
| 6 | `POST /cards/issue` **đúng một lần** (`expiresOn` ví dụ `2030-12-31`) | **201**, `operation.status=SUCCEEDED`, `card.issuanceStatus=ISSUED`, `card.cardUid` = 16 hex, `chip.state=ACTIVE`, PIN 3 / PUK 5 | ☐ |
| 6a | Nếu timeout hay mất mạng ở bước 6 | **gửi lại cùng body và cùng key**: sẽ là replay, không có APDU thứ hai. Nếu 409 `CARD_OPERATION_UNKNOWN`, gọi `POST /cards/operations/{id}/reconcile {sessionId}`. **Không** tạo key mới | ☐ |
| 7 | Log Backend | `ISSUE_CARD` (INS 01) gửi **1 lần**, SW **9000**, không có PIN/PUK | ☐ |
| 8 | Kiểm tra MySQL (§9) | card ISSUED/ACTIVE, `current=true`; operation SUCCEEDED, `swHex=9000` | ☐ |
| 9 | CardID MySQL = Applet | `cards.card_uid` = `cardUid` trong response bước 6 = GET_STATUS chip (bước 10) | ☐ |
| 10 | Android: Eject (`DELETE` session, 204), Insert lại (`POST /card-sessions`) | 201; ACTIVE; `cardUid` giống bước 6; `status.cardId` = id dòng `cards` | ☐ |
| 11 | `POST …/verify-pin` với PIN vừa đặt, **một lần** | 200, `verified=true`, `pinTriesLeft=3` | ☐ |
| 12 | `GET …/profile` | 200; `studentCode=M2DEMO01`, `fullName`, `birthDate=2005-03-15`, `classDepartment`, `expiryDate` khớp DB/request, `source=CHIP` | ☐ |
| 13 | Eject: `DELETE` session | 204; reader được giải phóng | ☐ |

Không được tự retry VERIFY khi PIN sai. Nếu bước 6 trả 409 `CARD_NOT_BLANK` hoặc `STUDENT_ALREADY_HAS_CARD`, dừng và báo lại, không thử sinh viên khác trên cùng lượt khi chưa hỏi.

### 8.1 SQL chỉ đọc xác nhận ràng buộc (tuỳ chọn, cần người giữ mật khẩu DB)

```sql
SELECT INDEX_NAME, COLUMN_NAME, NON_UNIQUE
  FROM information_schema.STATISTICS
 WHERE TABLE_SCHEMA='smart_library' AND TABLE_NAME='cards'
   AND INDEX_NAME IN ('uq_cards_current_student','uq_cards_card_uid');
SELECT COLUMN_NAME, GENERATION_EXPRESSION
  FROM information_schema.COLUMNS
 WHERE TABLE_SCHEMA='smart_library' AND TABLE_NAME='cards' AND COLUMN_NAME='current_student_id';
```

Mong đợi: hai index `NON_UNIQUE=0`, và biểu thức sinh cột khớp §3.

## 9. Kiểm tra MySQL sau ISSUE

**Qua REST (ADMIN, không cần mật khẩu DB):**
- `GET /api/v1/cards?studentId={S}`: đúng 1 thẻ; `cardUid` = response bước 6; `issuanceStatus=ISSUED`; `managementStatus=ACTIVE`; `current=true`; `expiresOn` đúng; `issuedAt` có giá trị; `synced.appletState=1` (ACTIVE), `pinTriesLeft=3`, `pukTriesLeft=5`.
- `GET /api/v1/cards/{cardId}/operations`: đúng 1 operation `ISSUE_CARD`; `status=SUCCEEDED`; `swHex=9000`; `failureReason=null`; `startedAt` ≤ `completedAt`; `actorUserId` = ADMIN.
- `GET /api/v1/cards?issuanceStatus=UNKNOWN` và `?issuanceStatus=PENDING`: đều 0.

**SQL tương đương (chỉ đọc):**

```sql
SELECT id, student_id, card_uid, issuance_status, management_status, current_student_id,
       applet_state, pin_tries_left, puk_tries_left, expires_on, issued_at
  FROM cards WHERE student_id = :S;
SELECT id, operation_type, status, sw_hex, failure_reason, started_at, completed_at
  FROM card_operations WHERE card_id = :cardId;
```

Bảng `cards` không có cột PIN hoặc PUK. Xác nhận thêm bằng cách tìm chuỗi PIN/PUK đã dùng trong `logs/backend-dev.log`: phải ra 0 kết quả. Người giữ PIN tự chạy, không in PIN ra.

## 10. Hạn chế của môi trường một thẻ ảo

1. **Thẻ "ma" sau khi khởi tạo lại JCIDE.** Sau khi JCIDE bị reset/terminate về BLANK:
   - các thẻ đã phát hành trước đó **vẫn còn** trong MySQL (`ISSUED`/`ACTIVE`, `current=true`);
   - nhưng chúng **không còn tồn tại** trên instance thẻ ảo đang dùng;
   - đó là bản ghi lịch sử của demo, không phản ánh chip nào đang có.
2. **Sinh viên cũ không phát hành lại được.** Sinh viên có thẻ "ma" luôn bị 409 `STUDENT_ALREADY_HAS_CARD`. M2 **chưa có** API thu hồi hay thay thẻ (REVOKED/REPLACED). Không sửa tay MySQL. Vì vậy mỗi lần phát hành sau khi khởi tạo lại phải dùng một sinh viên giả mới.
3. **UNKNOWN giữ suất vĩnh viễn.** Nếu ISSUE kết thúc ở UNKNOWN rồi JCIDE bị reset trước khi reconcile, thì chip mới BLANK không chứng minh được gì (reconcile trả `CARD_MISMATCH`). Operation và thẻ sẽ ở UNKNOWN mãi và chiếm suất của sinh viên đó. Đây là đúng thiết kế M2-D10. Dùng sinh viên mới.
4. **Reconcile phải làm trước khi reset JCIDE.** Bằng chứng duy nhất nằm trên chip hiện tại.
5. **Chỉ một reader, một bên.** Android và Backend không dùng reader đồng thời. Chỉ chạy **một** instance Backend: claim idempotency nằm trong RAM, và restart Backend giữa chừng biến IN_FLIGHT thành UNKNOWN ở lần replay sau.
6. **Fixture `F102030405060708` sẽ mất** khi JCIDE được khởi tạo lại. Thẻ này không có dòng trong DB nên không để lại thẻ "ma". Cũng không tạo lại được qua `POST /students`, vì MSSV `PCSC-TEST-01` chứa `-`, regex không cho phép.
7. Dữ liệu demo nằm chung DB DEV `smart_library` với dữ liệu dev khác. Chấp nhận được theo quyết định M2B.3; nhận diện dữ liệu demo bằng tiền tố `M2DEMO`.

## 11. Điều kiện để Android thực hiện E2E ISSUE

| # | Điều kiện | Trạng thái |
|---|---|---|
| C1 | Backend một instance, build từ `6ca55a2`, PC/SC bật | ✅ PID 221996 |
| C2 | REST VERIFY/GET_INFO trên JCIDE thật đã PASS | ✅ M2B.1 |
| C3 | `cards`/`card_operations` không có dữ liệu chặn | ✅ 0/0 |
| C4 | Project Lead **cho phép tạo** sinh viên `M2DEMO01` (hoặc tự tạo) | ⏳ chờ |
| C5 | JCIDE được Applet/Project Lead khởi tạo về **BLANK**. Chấp nhận mất fixture `F102030405060708` | ⏳ chờ |
| C6 | Reader bàn giao cho Android, Backend không giữ session | ✅ hiện không có session mở |
| C7 | Android gửi đúng field contract v1.0: PUK 8 số tự sinh, `idempotencyKey` cố định cho mọi lần retry, không tự retry VERIFY | ⏳ Android xác nhận |
| C8 | (Tuỳ chọn) SQL §8.1 xác nhận unique index trên DB live | ⏳ |

Khi C4, C5 và C7 xong, Android có thể chạy checklist §8. **M2 E2E tổng thể chỉ được đánh dấu PASS sau khi §8 hoàn tất trên JCIDE thật.**
