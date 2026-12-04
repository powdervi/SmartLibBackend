# M3-PIN-B2 — Môi trường Backend cho CHANGE_PIN E2E

> **Thời điểm kiểm tra:** 2026-12-04, 16:21–16:24 (ICT).
> **Kết luận:** **READY** để Project Lead tổ chức CHANGE_PIN E2E, kèm các điều kiện ở §7.
> Lượt này **không** CHANGE_PIN, **không** VERIFY, **không** gửi PIN/PUK, **không** ISSUE, **không** reset JCIDE, **không** sửa `cards`/`card_operations`. **E2E chưa chạy, chưa PASS.**

## 1. Backend đang chạy

| Mục | Giá trị |
|---|---|
| Instance cũ | PID **36976**, IntelliJ (cha `idea64.exe` PID 5832), JDK 21, khởi động 14:39:51, chạy từ `target/classes`. Instance này có **trước** code M3: `POST …/change-pin` trả 404 `RESOURCE_NOT_FOUND`, tức là chưa có route |
| Dừng / chạy lại | Người dùng bấm **Stop → Run** cấu hình `SmartLibraryApplication` trong IntelliJ. Không dùng `Stop-Process`. Instance cũ đã thoát |
| Instance hiện tại | PID **43448**, cha `idea64.exe` (5832), `C:\Program Files\Java\jdk-21\bin\java.exe`, khởi động **16:21:52** |
| Source | nhánh **`m3-change-pin` @ `993c3bf`**, working tree sạch. IntelliJ build lại `target/classes` lúc 16:21:51, ngay trước khi khởi động |
| Run Configuration | `SmartLibraryApplication` (Spring Boot). Có `DB_PASSWORD` (giá trị không ghi ở đây) và `SMARTLIB_PCSC_ENABLED=true`. **Không có** biến bootstrap ADMIN. Lưu trong `.idea/`, đã bị gitignore loại trừ |
| Cổng 8080 | **Chỉ PID 43448** LISTEN (IPv4 và IPv6) |
| File PID cũ | `logs/backend-dev.pid` = 221996 là bản M2 của ngày 03/12, **đã cũ, không dùng**. Instance IntelliJ không ghi file PID |
| Log | Chỉ hiện ở **console Run của IntelliJ**, không ghi `logs/backend-dev.log` (file này dừng lúc 12:30) |

## 2. REST smoke test (không mở card session, không gửi PIN)

| Request | HTTP | Kết quả |
|---|---|---|
| `GET /api/v1/auth/me` không credentials | **401** | `AUTHENTICATION_REQUIRED` |
| `GET /api/v1/auth/me` ADMIN | 200 | `dev.admin`, ADMIN, ACTIVE |
| `POST /api/v1/card-sessions/00000000-0000-0000-0000-000000000000/change-pin` ADMIN, body `{}` | **400** | `VALIDATION_FAILED`, `fieldErrors`: `newPin` và `oldPin` "must not be null". **Route đã được đăng ký**, request dừng ở validation, không có APDU |
| Như trên nhưng không có body | 400 | `MALFORMED_REQUEST` |
| change-pin bằng STUDENT | **403** | `ACCESS_DENIED` |
| change-pin không credentials | 401 | `AUTHENTICATION_REQUIRED` |

Kết quả khớp đúng thiết kế M3-PIN-B1.

## 3. MySQL `smart_library`

- Cổng 3306 LISTEN (PID 7136).
- Backend kết nối được; HikariPool và Hibernate `validate` chạy bình thường.
- Mọi kiểm tra đều qua REST ADMIN, chỉ đọc. Lượt này không ghi gì.

| `cards.id` | `card_uid` | Sinh viên | issuance / management | `current` | Phát hành (ICT) | Operation |
|---|---|---|---|---|---|---|
| **2** | **`82335DBD1E26390E`** | id 5, `M2DEMO02`, "Sinh Viên Demo Lần Hai" | **ISSUED / ACTIVE** | true | 2026-12-04 14:53:51 | op 2 `ISSUE_CARD` **SUCCEEDED**, SW 9000, actor `dev.admin` |
| 1 | `63919D6BCCF77C08` | id 4 | ISSUED / ACTIVE | true | 2026-12-03 21:36:10 | — |

Thẻ 1 **không** phải thẻ đang có trên JCIDE. Đây là "thẻ ma" sau khi khởi tạo lại JCIDE, đã được tính trước trong `M2_BACKEND_SINGLE_CARD_DEMO_PLAN.md` §10. Thẻ này không ảnh hưởng CHANGE_PIN trên thẻ 2.

## 4. Đọc thẻ thật (READ ONLY)

Người dùng xác nhận reader rảnh (Android đã Eject, không tool nào giữ handle) trước khi gửi APDU.

| Mục | Giá trị |
|---|---|
| `GET /virtual-readers` | `JAVACOS Virtual Contact Reader 0`: `cardPresent=true`, `configured=true`. Reader contactless 1 không có thẻ |
| Mở session | 16:23:45, **201** (0,52 s), session `01946b05-…`. Chỉ có SELECT và GET_STATUS |
| **CardUID** | **`82335DBD1E26390E`** |
| **Trạng thái chip** | **ACTIVE**, **PIN 3 lượt**, PUK 5 lượt |
| Backend đối chiếu MySQL | `status.cardId = 2`, `status.studentId = 5` |

## 5. Đối chiếu thẻ với `cards`

| Điều kiện cho CHANGE_PIN | Kết quả |
|---|---|
| CardUID chip = `cards.card_uid` | ✅ `82335DBD1E26390E` = thẻ 2 |
| `issuance_status = ISSUED` | ✅ |
| `management_status = ACTIVE` | ✅ |
| Chip ACTIVE, PIN chưa khoá | ✅ PIN 3/3 |

Vậy change-pin trên thẻ này sẽ **qua bước kiểm tra MySQL**, không gặp `CARD_NOT_REGISTERED` hay `CARD_NOT_ACTIVE`. Blocker §6.1 của M3-PIN-B1 đã được giải quyết bằng thẻ do Android phát hành lúc 14:53.

## 6. Giải phóng reader

| Bước | Kết quả |
|---|---|
| `DELETE /card-sessions/01946b05-…` (16:23:46) | **204** |
| `GET …/status` trên session đã xoá | 404 |
| Mở lại session read-only (16:23:55) | **201**: reader dùng được ngay, vẫn `82335DBD1E26390E` ACTIVE |
| Đóng session kiểm tra | **204** |

Reader **đã được giải phóng**. Backend hiện **không giữ session nào**. Mỗi session chỉ gửi SELECT và GET_STATUS.

## 7. READY / BLOCKED

**READY**, với các điều kiện sau. Project Lead và Android cần bảo đảm:

| # | Điều kiện |
|---|---|
| R1 | Backend PID 43448 (`m3-change-pin` @ `993c3bf`) vẫn là **instance duy nhất** trên 8080. Không bấm Run thêm lần nữa trong IntelliJ khi instance này còn chạy |
| R2 | Người phát hành thẻ 2 lúc 14:53 (Android E2E ISSUE) **biết PIN hiện tại**. Không thử đoán PIN |
| R3 | Chuẩn bị PIN mới (4–6 số, khác PIN cũ) và ghi lại ở nơi an toàn ngoài repo |
| R4 | Kịch bản chạy một lần: Insert → `change-pin` (200, `pinTriesLeft=3`) → `profile` → Eject → Insert → VERIFY bằng **PIN mới** (200) → Eject. **Không** thử PIN cũ |
| R5 | Không tự retry. Nếu gặp `CARD_PIN_CHANGE_UNKNOWN` hay `CARD_PIN_INCORRECT` thì **dừng** và báo Project Lead |
| R6 | Chỉ một bên dùng reader tại một thời điểm |
| R7 | Sau E2E: xem console IntelliJ, phải có 0 PIN, 0 `CARD_COMMUNICATION_FAILED` và không có WARN/ERROR ngoài dự kiến; kiểm tra lại reader đã được giải phóng |

Rủi ro còn lại:
- UNKNOWN chưa được ghi vào `card_operations` (M3-PIN-B1 §6.2).
- Mỗi lần PIN cũ sai mất 1 lượt.
- Hết lượt thì chưa có UNBLOCK.

**Không tuyên bố CHANGE_PIN E2E PASS.** Kết quả E2E sẽ do lượt chạy thật xác nhận.
