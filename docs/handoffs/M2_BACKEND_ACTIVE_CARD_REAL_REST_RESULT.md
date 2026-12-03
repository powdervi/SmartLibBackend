# M2B.1 — REST Backend → PC/SC → JCIDE thật trên thẻ ACTIVE (VERIFY_PIN / GET_INFO)

> **Ngày:** 2026-12-03 (giờ ICT).
> **Kết quả:** **PASS** cho `VERIFY_PIN` và `GET_INFO` qua REST trên JCIDE thật.
> **Không gửi** ISSUE_CARD hay bất kỳ APDU ghi nào. Không reset simulator. Không sửa repository Android/Applet. Không tạo dòng `cards` giả.
> **Kết luận cho Android:** **READY** cho real E2E luồng verify-pin → profile. REST ISSUE vẫn chờ thẻ BLANK độc lập (xem §7).

## 1. Runtime Backend

| Mục | Giá trị |
|---|---|
| Source | Git **`6ca55a2`** (REST Contract M2 v1.0 FROZEN). Working tree sạch. Jar `target/SmartLibrary-0.0.1-SNAPSHOT.jar` build lúc 19:17 từ commit này. Test của commit: 198 chạy, 190 pass, 8 skip |
| Instance trước | PID 41540, bản `ab5b207` (trước M2), không hoạt động từ 15:59 và không còn phiên mở. Dừng có kiểm soát lúc ~19:15; cổng 8080 đã trống trước khi khởi động lại |
| Instance hiện tại | **PID 221996** (`logs/backend-dev.pid`), `C:\Program Files\Java\jdk-25.0.5.1\bin\java.exe -jar …`, chạy nền. **Chỉ một** tiến trình LISTEN trên 8080. Tiến trình Java còn lại là Gradle daemon của Android Studio |
| Khởi động | 19:19:15, `Started SmartLibraryApplication in 18.658 seconds`; HikariPool OK; Hibernate `ddl-auto=validate` pass |
| Môi trường tiến trình | `DB_PASSWORD` (chỉ trong tiến trình, không ghi file), `SMARTLIB_PCSC_ENABLED=true`, `LOGGING_LEVEL_ORG_EXAMPLE_SMARTLIBRARY_CARDGATEWAY_TRANSPORT=DEBUG` (chỉ ghi INS, độ dài, SW) |
| Database | MySQL DEV `smart_library`. Sau test: `cards` = 0, `card_operations` = 0 |
| Log | `logs/backend-dev.log` (log của bản cũ được đổi tên thành `backend-dev-pre-m2.log`). `backend-dev.err.log` rỗng |

### 1.1 Kiểm tra HTTP Basic và ánh xạ endpoint (không chạm reader)

| Request | HTTP | code |
|---|---|---|
| `GET /auth/me` không credentials | 401 | `AUTHENTICATION_REQUIRED` |
| `GET /auth/me` ADMIN | 200 | `dev.admin`, ADMIN |
| `POST /cards/issue` STUDENT | 403 | `ACCESS_DENIED` |
| `POST /cards/issue` ADMIN, body `{}` | 400 | `VALIDATION_FAILED` (dừng ở validation, không APDU) |
| `POST /cards/operations/999999/reconcile` ADMIN | 404 | `CARD_OPERATION_NOT_FOUND` |
| `POST /card-sessions/none/verify-pin` ADMIN | 404 | `CARD_SESSION_NOT_FOUND` |
| `GET /card-sessions/none/profile` ADMIN | 404 | `CARD_SESSION_NOT_FOUND` |
| `GET /card-sessions/none/profile` STUDENT | 403 | `ACCESS_DENIED` |

Cả 4 endpoint M2 đã được ánh xạ với đúng role. Số APDU trong log sau bước này: 0.

## 2. Reader, thẻ, bàn giao

| Mục | Giá trị |
|---|---|
| Bàn giao reader | Người dùng xác nhận đã bàn giao (Android đã Eject, Applet Agent/probe đã đóng handle) trước mọi APDU |
| PIN fixture | Người dùng cung cấp qua file riêng `C:\Users\Acer\.smartlib-card-fixture.env`, nằm ngoài mọi repository. Backend đọc vào biến shell và gửi qua stdin của curl (không nằm trong tham số dòng lệnh). **Không in, không ghi log hay báo cáo.** Chỉ gửi **một** lần VERIFY |
| Reader | `JAVACOS Virtual Contact Reader 0`, protocol **T=1** |
| AID | `F04C49420001` — SELECT `00A4040006…` → SW **9000** |
| GET_STATUS | 11 byte + **9000**: state **ACTIVE**, CardID **`F102030405060708`**, PIN tries 3, PUK tries 5 |
| MySQL | Không có dòng `cards` cho CardID này (`status.cardId = null`). VERIFY/profile vẫn chạy, đúng contract |

## 3. Kết quả từng bước (REST, ADMIN `dev.admin`, session `f1d14dd8-…`)

| # | Thời điểm (ICT) | Request | HTTP | APDU trong cùng một exclusive unit → SW | Kết quả |
|---|---|---|---|---|---|
| 1 | 19:35:02 → 19:35:05 | `POST /card-sessions` | **201** (3,69 s, gồm mở handle) | SELECT → 9000; GET_STATUS (11 B) → 9000 | ACTIVE, `F102030405060708`, 3/5 |
| 2 | 19:35:18 | `GET …/profile` (trước VERIFY) | **409** `CARD_PIN_NOT_VERIFIED` | **không có APDU nào** (Backend chặn trước) | ✅ đúng contract |
| 3 | 19:35:20 | `POST …/verify-pin` (PIN fixture) | **200** | GET_STATUS → 9000; **VERIFY_PIN (INS 20, Lc 4, `sensitive`) → 9000**; GET_STATUS → 9000 | `verified=true`, ACTIVE, `pinTriesLeft=3` |
| 4 | 19:35:21 | `GET …/profile` | **200** (0,22 s) | GET_STATUS → 9000; **GET_INFO (INS 30, Le 100) → 100 B + 9000** | profile khớp fixture (§4) |
| 5 | 19:36:16 (**+54 s** sau bước 4, cùng session) | `GET …/profile` | **200** (0,23 s) | GET_STATUS → 9000; GET_INFO → 100 B + 9000 | vẫn khớp; phiên PIN trên chip còn nguyên, không VERIFY lại |
| 6 | 19:36:18 | `DELETE /card-sessions/{id}` | **204** | — | log: `closed (closed by client)` |
| 7 | 19:36:19 | `GET …/status` trên session đã xoá | 404 `CARD_SESSION_NOT_FOUND` | — | session đã huỷ |

`requestId` lần lượt: `00c38a2f…`, `ef85021d…`, `94e49a61…`, `0d8dee76…`, `860b17b9…`, `bd14fbee…`, `c2464d88…`. Có thể đối chiếu với `logs/backend-dev.log`.

**Không SELECT lại:** cả phiên chỉ có **1** SELECT (INS A4), lúc mở session. Giữa VERIFY_PIN và hai lần GET_INFO không có SELECT nào. Mỗi request là một cặp `exclusive BEGIN/END`, nên không giữ exclusive khi chờ HTTP, kể cả trong 54 giây chờ.

## 4. Profile đọc từ JCIDE

Đây là dữ liệu giả của fixture, công khai trong bàn giao Applet, nên không cần che.

| Field | REST trả về | Fixture Applet (100 byte hex) | Khớp |
|---|---|---|---|
| `cardUid` | `F102030405060708` | — | ✅ |
| `studentCode` | `PCSC-TEST-01` | `504353432D544553542D3031` | ✅ |
| `fullName` | `Sinh viên thử` | `53696E68207669C3AA6E207468E1BBAD` + đệm `00` | ✅ (UTF-8) |
| `birthDate` | `2004-12-03` | BCD `20041203` | ✅ |
| `classDepartment` | `PCSC QA` | `50435343205141` + đệm `00` | ✅ |
| `expiryDate` | `2030-12-31` | BCD `20301231` | ✅ |
| `source` | `CHIP` | — | ✅ |

Response profile có header `Cache-Control: no-cache, no-store, max-age=0, must-revalidate`.

## 5. Kiểm tra sau test

| Kiểm tra | Kết quả |
|---|---|
| `CARD_COMMUNICATION_FAILED` trong log | **0** |
| `SCARD_W_RESET_CARD` / bất kỳ `SCARD_…` | **0** |
| Dòng `WARN` / `ERROR` | **0**; `backend-dev.err.log` rỗng |
| APDU ghi (INS 01/24/26/2C …) | **0**. Chỉ có A4, 04, 20, 30 |
| PIN fixture, mật khẩu DB, mật khẩu ADMIN, header `Authorization` trong log | **0** |
| Dòng `cards` / `card_operations` trong DB DEV | 0 / 0 (không tạo bản ghi giả) |
| **Reader đã giải phóng** | **Có.** Sau DELETE, một session read-only mới (19:36:49, chỉ SELECT + GET_STATUS) mở được ngay (201, 0,39 s): thẻ vẫn ACTIVE, `F102030405060708`, PIN 3/PUK 5. Session này đã đóng ngay (DELETE 204). Hiện **không còn session nào mở**; Backend không giữ handle |
| Simulator test giả định thẻ BLANK | **Không chạy** |

## 6. Android có cần thay đổi không?

**Không.** Hành vi thật khớp REST Contract M2 v1.0 và DTO trong `M2_BACKEND_CONTRACT_FREEZE_RESULT.md` §5:
- `verify-pin` trả `{verified, cardUid, appletState, pinTriesLeft, verifiedAt}`;
- `profile` trả 8 field, `birthDate` dạng `YYYY-MM-DD`;
- lỗi trước VERIFY là 409 `CARD_PIN_NOT_VERIFIED`.

Lưu ý vận hành cho Android:
- `POST /card-sessions` lần đầu mất khoảng 3,7 s vì phải mở card handle, nên đặt timeout HTTP ≥ 10 s.
- Session idle hết hạn sau 2 phút. Profile đọc được ít nhất 54 s sau VERIFY trong cùng session; không cần VERIFY lại.
- Mỗi lần gửi VERIFY trừ một lượt nếu PIN sai. Android không được tự retry.

## 7. Trạng thái

| Hạng mục | Trạng thái |
|---|---|
| REST VERIFY_PIN / GET_INFO trên JCIDE thật | **PASS** |
| Android real E2E (Insert → verify-pin → profile → Eject) trên Backend PID 221996 | **READY**. Android dùng reader thì Backend không được đồng thời dùng; mỗi bên trả reader khi xong |
| REST ISSUE / reconcile trên JCIDE | **NOT RUN**. Cần thẻ BLANK độc lập do Project Lead duyệt (Applet đề xuất host/VM thứ hai). **Không** được ISSUE lên `F102030405060708` |
| M2 E2E tổng thể | **Chưa PASS** (thiếu ISSUE thật) |

Backend DEV đang chạy commit `6ca55a2` (PID 221996). Dừng bằng `Stop-Process -Id (Get-Content C:\Users\Acer\IdeaProjects\SmartLibrary\logs\backend-dev.pid)`. Tiến trình mất khi tắt máy; khi chạy lại cần `DB_PASSWORD` và `SMARTLIB_PCSC_ENABLED=true` (xem `M1_BACKEND_RUNTIME_HANDOFF.md` §7).
