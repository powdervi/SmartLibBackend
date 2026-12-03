# M0/M1 — BACKEND RESULT

> **Ngày:** 2026-12-03 · **Phạm vi:** bảo toàn source (Git), sửa BUG-02 (chủ sở hữu card-session), chuẩn bị tích hợp Android, contract REST hiện hành.
> **Không làm trong lượt này:** ISSUE_CARD, VERIFY_PIN, GET_INFO; không đổi schema MySQL; không đổi APDU Contract; không push; không gửi APDU nào (PC/SC tắt trong mọi lần chạy của lượt này).

## 1. Git baseline

| Mục | Kết quả |
|---|---|
| Repository | `git init` local tại `C:\Users\Acer\IdeaProjects\SmartLibrary`, nhánh mặc định, **không có remote**, không push |
| Baseline | `e6dea7f` — *Baseline: Smart Library backend as of 2026-12-03* (135 file, nguyên trạng trước khi sửa BUG-02) |
| Commit tiếp theo | Sửa BUG-02 + tài liệu M1 (xem `git log`) |
| `.gitignore` | Bổ sung: `logs/`, `*.log`, `.env*`, `application-local.*`, keystore (`*.p12`, `*.jks`, `*.pem`, `*.key`), `secrets/`, `out/`, file OS. Giữ: `target/`, `.idea` (run configuration có thể chứa `DB_PASSWORD`) |
| Quét secret trước commit | Không có mật khẩu DB literal trong file được track; `application.yaml` và `application-test.yaml` dùng `${DB_PASSWORD}`. Không track `.idea/`, `target/`, log, `.env` |
| Giá trị "giống secret" còn lại, có chủ đích | `TestData.PASSWORD` = mật khẩu fixture cho user test trong transaction **rollback** (không tồn tại sau test, không phải tài khoản thật). PIN/PUK trong `LibraryApdusTest`/`CardGatewayTest` là **vector mẫu của Contract** (`1234`, `87654321`), không phải thẻ thật |

## 2. File đã sửa

| File | Thay đổi |
|---|---|
| `.gitignore` | Bổ sung loại trừ (mục 1); nằm trong commit baseline |
| `cardgateway/session/CardSessionManager.java` | `use/close/readerName/idleExpiresAt` nhận thêm `caller`; `require(sessionId, caller)` từ chối người không phải chủ bằng `CARD_SESSION_NOT_FOUND`; `open` từ chối principal rỗng; log cảnh báo khi bị từ chối |
| `cardgateway/service/CardSessionService.java` | Truyền username vào mọi thao tác phiên (`status`, `close`, đóng khi lỗi hoặc khi thẻ bị thay) |
| `cardgateway/controller/CardSessionController.java` | `GET status` và `DELETE` lấy `@AuthenticationPrincipal` |
| `test/.../CardSessionManagerTest.java` | Cập nhật chữ ký; +3 test: người khác không dùng/đóng được và phiên trông như không tồn tại; truy cập lạ không gia hạn phiên idle, reader được giải phóng; principal rỗng bị từ chối |
| `test/.../integration/CardSessionIntegrationTest.java` | +1 test REST: ADMIN B → GET/DELETE 404, POST → 409 BUSY, không APDU nào gửi đi; chủ vẫn dùng được; DELETE của chủ giải phóng reader, sau đó ADMIN B mở được |
| `docs/contracts/REST_API_CONTRACT_CURRENT.md` | **Mới**: contract 16 endpoint lấy từ source |
| `docs/guides/ANDROID_EMULATOR_BACKEND_SETUP.md` | **Mới**: hướng dẫn chạy Backend cho Emulator `10.0.2.2:8080` |
| `docs/handoffs/M1_BACKEND_RESULT.md` | **Mới**: báo cáo này |
| `BACKEND_IMPLEMENTATION_STATUS.md` | Ghi BUG-02 đã sửa, số test mới |

Không đổi: schema, APDU Contract, `PcscApduTransport` (cơ chế exclusive và thread I/O giữ nguyên), repo Android/Applet.

## 3. BUG-02: **ĐÃ SỬA**

- Mỗi phiên lưu `openedBy` = username đã xác thực (Spring Security `UserDetails.getUsername()`; username là duy nhất và không đổi được qua API).
- Mọi thao tác trên phiên của client (`GET status`, `DELETE`, và các bước nội bộ của `POST`) yêu cầu `caller == openedBy`.
- Người khác, kể cả ADMIN, nhận **404 `CARD_SESSION_NOT_FOUND`**, giống hệt phiên không tồn tại, để không lộ sessionId nào đang mở. Đây là lựa chọn thiết kế; nếu Project Lead muốn 403 thì chỉ cần đổi một dòng.
- Truy cập bị từ chối **không** gửi APDU, **không** chạm khoá phiên, **không** gia hạn `lastUsedAt`.
- Giải phóng reader: chủ `DELETE`, idle sweep 2 phút, lỗi transport, hoặc tắt app (`@PreDestroy`). ADMIN khác không thể ép đóng; họ chờ hết idle timeout (tối đa 2 phút) rồi mở phiên mới.
- PC/SC exclusive không đổi: vẫn Semaphore một reader và một thread I/O mỗi phiên.

## 4. REST Contract

`docs/contracts/REST_API_CONTRACT_CURRENT.md`: đủ 16 endpoint, gồm Method, Path, Role, Request/Response JSON (mẫu thật), HTTP status và ErrorCode; kèm envelope, phân trang, lỗi chung, ma trận quyền. Điểm Android cần lưu ý:
- PATCH student: vắng, `null` hay `""` đều là **giữ nguyên** (không xoá được giá trị; BUG-01, chờ D-7).
- `studentCode` được viết hoa phía server.
- Card session: body POST tuỳ chọn `{readerName?, cardId?}`; phiên chỉ dùng được bởi ADMIN đã mở.

## 5. Cách Android chạy Backend thật

Chi tiết: `docs/guides/ANDROID_EMULATOR_BACKEND_SETUP.md`. Tóm tắt:
1. MySQL `MySQL80` chạy; DB `smart_library` có 10 bảng (hiện **trống**).
2. `DB_PASSWORD` qua biến môi trường (PowerShell `Read-Host` hoặc IntelliJ → Modify options → Environment variables).
3. Lần đầu: `SMARTLIB_BOOTSTRAP_ADMIN=true` + `SMARTLIB_ADMIN_USERNAME/PASSWORD` để tạo ADMIN, sau đó xoá biến.
4. `.\mvnw.cmd spring-boot:run`, lắng nghe `0.0.0.0:8080`. Emulator: `http://10.0.2.2:8080/api/v1/`.
5. Tạo sinh viên hư cấu (`POST /students`) và tài khoản STUDENT (`POST /users`). Gửi mật khẩu cho Android qua kênh riêng.

**Đã kiểm chứng thật (03/12, DB `smart_library`, dữ liệu hư cấu, mật khẩu sinh ngẫu nhiên không in ra):**

| Bước | Kết quả |
|---|---|
| Khởi động jar, port | sẵn sàng sau ~4s; lắng nghe `0.0.0.0:8080` và `[::]:8080` |
| Bootstrap ADMIN | tạo thành công; log chỉ ghi username |
| `GET /auth/me` ADMIN / STUDENT | 200 / 200 (`studentId` null / 1) |
| `POST /students` (`dev0001`) | 201, `studentCode` = `DEV0001` |
| `POST /users` STUDENT | 201 |
| `GET /students/me`, `GET /students?keyword=DEV&size=20`, `GET /students/1`, `PATCH /students/1` | 200 (đều đúng) |
| STUDENT `GET /students` | 403 `ACCESS_DENIED` |
| Sai mật khẩu / không credentials | 401 `INVALID_CREDENTIALS` / 401 `AUTHENTICATION_REQUIRED` |
| Trùng MSSV / dữ liệu sai | 409 `STUDENT_CODE_ALREADY_EXISTS` / 400 `VALIDATION_FAILED` + `fieldErrors` |
| PC/SC tắt: `/virtual-readers`, `POST /card-sessions` | `{"data":[]}` / 503 `CARD_READER_UNAVAILABLE` |
| Dọn dẹp | Đã xoá 2 user và 1 student hư cấu; `smart_library` còn users=0, students=0 |

**Chưa kiểm:** gọi từ Emulator thật qua `10.0.2.2` (cần Android Agent chạy app); máy thật qua LAN và firewall.

## 6. Test results

| Lệnh | Kết quả |
|---|---|
| `./mvnw test -Dtest='CardSessionManagerTest,CardSessionIntegrationTest,CardGatewayTest'` | **22/22 PASS** (Manager 8, Integration 11, Gateway 3) |
| `./mvnw test` (toàn bộ, 03/12 sau khi sửa) | **159 chạy, 151 pass, 0 fail, 8 skip** |
| 8 test skip | Test Simulator opt-in (`SMARTLIB_PCSC_IT=true`). **Không chạy lại** trong lượt này để không chiếm Virtual Reader khi Applet Agent có thể đang dùng. Code của chúng không gọi API đã đổi chữ ký (chỉ `closeAll()`), và lần chạy trước khi sửa (03/12 10:10) là 8/8 PASS |
| Kiểm thử dev end-to-end | mục 5 |

Tăng so với trước: +4 test (3 unit ownership, 1 REST ownership).

> **Đính chính 03/12 (runtime handoff):** kích thước trang mặc định là **10** (không phải 20); contract đã sửa.

## 7. Blockers

| # | Blocker | Ai xử lý |
|---|---|---|
| B-1 | Chưa có lần chạy Android Emulator → Backend thật | Android Agent (hướng dẫn đã có) |
| B-2 | ISSUE_CARD chờ D-1 (CardID), D-2 (PUK một lần), D-3 (ngày sinh rỗng), D-11 (kiểm 131 byte trên JCIDE) | Project Lead / Applet Agent |
| B-3 | VERIFY_PIN/GET_INFO cần thẻ ACTIVE trên JCIDE để kiểm thật | Phụ thuộc B-2 |
| B-4 | BUG-01 (PATCH không xoá được giá trị) chờ quyết định D-7 | Project Lead |
| B-5 | Chưa có remote Git (chỉ local) | Người dùng, nếu muốn |

## 8. Android Agent cần

1. Làm theo `docs/guides/ANDROID_EMULATOR_BACKEND_SETUP.md`, chạy 6 API Auth/Students trên Emulator, nâng nhãn lên `REAL BACKEND INTEGRATED` khi có bằng chứng.
2. Debug build cho phép cleartext HTTP tới `10.0.2.2`.
3. Dùng `docs/contracts/REST_API_CONTRACT_CURRENT.md` làm nguồn DTO (không dùng Master Spec §5 cho phần đã có code).
4. PATCH student: không gửi `""` để xoá (bị bỏ qua); chờ D-7.
5. Card session: xử lý 404 `CARD_SESSION_NOT_FOUND` = phiên hết hạn, bị đóng hoặc không phải của mình → mở phiên mới; 409 `CARD_READER_BUSY` = reader đang bị người khác dùng.
6. Nhận tài khoản test qua kênh riêng (không commit).

## 9. Applet Agent cần

1. Báo trước khi Backend được dùng `JAVACOS Virtual Contact Reader 0` (Backend không chạy test Simulator khi chưa có xác nhận reader rảnh).
2. Xác nhận O-1 (`birthDate = 00000000`) và O-2 (131 byte trên JCIDE), hoặc cho phép Backend gửi `ISSUE-BAD-PAD` (thẻ vẫn BLANK, kỳ vọng `6A80`).
3. Chạy lại VERIFY_PIN/GET_INFO trên JCIDE và ghi SW thực tế (63Cx, 6982, 6983).
4. Quy trình đưa thẻ test về BLANK (Terminate → Run) và ai được phép làm.
