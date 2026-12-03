# M1 — BACKEND RUNTIME HANDOFF (cho Android Real E2E Test)

> **Cập nhật:** 2026-12-03 15:31 (+07): Backend chạy bản sửa P0 PC/SC (xem `M1_BACKEND_PCSC_SESSION_FIX_RESULT.md`), PID **41540**. **Trạng thái: READY FOR ANDROID REAL E2E TEST.**
> Backend DEV đang chạy, **PC/SC đã bật**, có tài khoản test ADMIN/STUDENT. Android Emulator gọi `http://10.0.2.2:8080/api/v1/`.
> Tài liệu không chứa mật khẩu. Không code thêm API, không đổi schema, không gửi APDU, không reset Simulator.

## 1. Lịch sử ngắn

| Thời điểm | Sự kiện |
|---|---|
| Trước 11:10 | Android gặp lỗi kết nối (Backend không chạy) và MySQL **1045** (app khởi động thiếu `DB_PASSWORD`; `application.yaml` chỉ có `${DB_PASSWORD}`) |
| 11:16 | Backend DEV chạy nền (PID 203268, PC/SC tắt), tạo tài khoản test |
| 11:2x | Android xác nhận: Emulator gọi được `10.0.2.2:8080`, nhận 401 khi thiếu credentials, hiển thị đúng lỗi đăng nhập sai; Android 73/73 test PASS |
| 15:24 | Khởi động lại một instance chạy bản sửa P0 PC/SC (exclusive theo từng chuỗi APDU), PID **41540**, log transport DEBUG |
| 11:36 | Khởi động lại **một** instance với `SMARTLIB_PCSC_ENABLED=true` (PID **200144**). Credentials chuyển sang `C:\Users\Acer\.smartlib-e2e.env` |

## 2. Môi trường đang chạy

| Mục | Giá trị (đã kiểm chứng 11:36–11:37) |
|---|---|
| Source | Git `bf094e5` (BUG-02 đã sửa). Jar `target/SmartLibrary-0.0.1-SNAPSHOT.jar` build từ commit này |
| JVM | `C:\Program Files\Java\jdk-25.0.5.1\bin\java.exe`, chạy nền (cửa sổ ẩn) |
| PID | **41540** (`logs/backend-dev.pid`; trước đó 200144, dừng 15:22 để triển khai bản sửa P0). Chỉ **một** instance: cổng 8080 do PID này giữ |
| Cổng | `0.0.0.0:8080` và `[::]:8080` LISTENING; `GET /auth/me` không credentials → 401 |
| Database | MySQL 8.0.44 (`MySQL80`), DB DEV **`smart_library`**, user `root`, 10 bảng, `ddl-auto=validate` |
| Biến môi trường của tiến trình | `DB_PASSWORD` (chỉ trong tiến trình, không lưu file), `SMARTLIB_PCSC_ENABLED=true`. Không có biến bootstrap admin |
| PC/SC | **Bật**. Reader cấu hình: `JAVACOS Virtual Contact Reader 0`. Chỉ kết nối tới reader khi có `POST /card-sessions` |
| Log | `logs/backend-dev.log`, `logs/backend-dev.err.log` (thư mục `logs/` nằm trong `.gitignore`) |
| Tồn tại đến khi | Tắt máy hoặc dừng thủ công (mục 7). Đây không phải Windows service |

## 3. Tài khoản test (dữ liệu hư cấu)

| Loại | Username | ID | Liên kết |
|---|---|---|---|
| ADMIN | `dev.admin` | user id **3** | — |
| STUDENT | `sv.dev0001` | user id **4** | student id **2** |
| Hồ sơ giả | `DEV0001` — "Sinh Vien Thu Nghiem", 2004-05-06, `CNTT-DEMO` | student id **2** | `userId` = 4 |

**Credentials local:** `C:\Users\Acer\.smartlib-e2e.env`. File nằm **ngoài mọi repository**; ACL chỉ cho `Acer` (R,W) và `SYSTEM`; mã hoá UTF-8 không BOM. Định dạng:
```
ADMIN_USER=dev.admin
ADMIN_PASS=<24 ký tự ngẫu nhiên>
STUDENT_USER=sv.dev0001
STUDENT_PASS=<24 ký tự ngẫu nhiên>
```
- Mật khẩu sinh bằng `RandomNumberGenerator` (18 byte → base64), **không** dùng lại mật khẩu thật nào. Chỉ dùng cho development.
- Đã quét: mật khẩu test không có trong `logs/`, `docs/`, `src/`, file `.md` gốc hay lịch sử Git.
- File cũ `C:\Users\Acer\.smartlibrary\dev-test-accounts.txt` đã xoá (thay bằng file `.env` này).
- Đọc trong bash: `set -a; . ~/.smartlib-e2e.env; set +a`. Trong PowerShell: `Get-Content $HOME\.smartlib-e2e.env | ? { $_ -match '^[A-Z_]+=' } | % { $k,$v = $_ -split '=',2; Set-Item "Env:$k" $v }`.

## 4. REST API test results (instance PID 200144, HTTP Basic thật, credentials từ file `.env`)

| Request | Tài khoản | Kết quả |
|---|---|---|
| `GET /auth/me` | ADMIN `dev.admin` | **200** `{"id":3,"username":"dev.admin","role":"ADMIN","status":"ACTIVE","studentId":null}` |
| `GET /auth/me` | STUDENT `sv.dev0001` | **200** `{"id":4,"username":"sv.dev0001","role":"STUDENT","status":"ACTIVE","studentId":2}` |
| `GET /students/me` | STUDENT | **200** hồ sơ `DEV0001`, `userId:4` |
| `GET /students` | ADMIN | **200**, 1 bản ghi, `page.size=10` |
| `GET /students/2` | ADMIN | **200** |
| `GET /students` | STUDENT | 403 `ACCESS_DENIED` |
| `GET /auth/me` không credentials | — | 401 `AUTHENTICATION_REQUIRED` |
| `GET /virtual-readers` | ADMIN | **200** `[{"name":"JAVACOS Virtual Contact Reader 0","cardPresent":true,"configured":true},{"name":"JAVACOS Virtual Contactless Reader 1","cardPresent":false,"configured":false}]` |
| `GET /virtual-readers` | STUDENT | 403 `ACCESS_DENIED` |

Kiểm thử trước đó (11:16, cùng DB, cùng tài khoản): tìm kiếm có `keyword`/`hasAccount`/`sort`, PATCH, 404 `STUDENT_NOT_FOUND`, 400 `INVALID_SORT`, 400 `VALIDATION_FAILED` + `fieldErrors`, 409 `STUDENT_CODE_ALREADY_EXISTS`, 401 `INVALID_CREDENTIALS`, `GET /students/2/cards` (STUDENT) 200 `[]`, đều đúng.

Phía Android (theo Android Agent): Emulator → `10.0.2.2:8080` thật: 401 khi thiếu credentials, lỗi đăng nhập sai hiển thị đúng. Chưa có lượt đăng nhập thành công từ Emulator, vì trước đó chưa có tài khoản.

## 5. Virtual Reader: Backend có đang giữ phiên không?

**Không.**
- Sau kiểm thử P0 (15:31), mọi phiên đều đã đóng (by client hoặc idle timeout); không còn phiên mở.
- Chưa có `POST /card-sessions` nào tới instance này; `GET /virtual-readers` chỉ liệt kê reader và trạng thái thẻ, **không** connect.
- Lượt này không gửi APDU, không ISSUE_CARD, không reset hay Terminate Simulator.
- Khi Android mở phiên: phiên giữ reader độc quyền đến khi `DELETE /card-sessions/{id}`, hoặc tự đóng sau **2 phút** không dùng. Chỉ ADMIN đã mở mới dùng hoặc đóng được phiên đó (người khác nhận 404).

## 6. Android Agent cần làm tiếp

1. Lấy `ADMIN_USER/ADMIN_PASS/STUDENT_USER/STUDENT_PASS` từ `C:\Users\Acer\.smartlib-e2e.env` (cùng máy). Không commit, không ghi mật khẩu vào log, báo cáo hay screenshot.
2. Chạy E2E M1 trên Emulator (`http://10.0.2.2:8080/api/v1/`):
   - Đăng nhập ADMIN → `GET /auth/me` → màn hình Admin.
   - Đăng nhập STUDENT → `GET /auth/me` → `GET /students/me` → hồ sơ `DEV0001`.
   - ADMIN: danh sách, tìm kiếm, chi tiết, tạo (MSSV hư cấu dạng `DEVxxxx`), PATCH sinh viên.
   - Đăng xuất, kiểm tra request sau đó không còn `Authorization`.
3. Ghi bằng chứng (HTTP status, `requestId`, không kèm mật khẩu) để nâng nhãn lên `REAL BACKEND INTEGRATED`.
4. Card Session (`GET /virtual-readers`, `POST/GET/DELETE /card-sessions`): **chỉ** sau khi Applet Agent hoặc Project Lead xác nhận reader rảnh. Luôn `DELETE` phiên khi xong. Chỉ đọc (SELECT + GET_STATUS). Không có endpoint ghi thẻ.
5. Lưu ý contract (`docs/contracts/REST_API_CONTRACT_CURRENT.md`): `page.size` mặc định 10; `studentCode` server viết hoa; PATCH `""`/`null` = giữ nguyên; mọi 401 sau đăng nhập = hết phiên; 404 `CARD_SESSION_NOT_FOUND` = phiên hết hạn hoặc không phải của mình.

## 7. Vận hành

**Kiểm tra:**
```powershell
Get-NetTCPConnection -LocalPort 8080 -State Listen          # OwningProcess = PID trong logs\backend-dev.pid
curl.exe -s -o NUL -w "%{http_code}" http://localhost:8080/api/v1/auth/me   # 401 = đang chạy
```
**Dừng:** `Stop-Process -Id (Get-Content C:\Users\Acer\IdeaProjects\SmartLibrary\logs\backend-dev.pid)`

**Chạy lại từ IntelliJ** (dừng tiến trình nền trước, nếu không sẽ báo `Port 8080 was already in use`):
1. **Run → Edit Configurations…** → `SmartLibraryApplication` (nếu chưa có: **+** → Application/Spring Boot, main class `org.example.smartlibrary.SmartLibraryApplication`).
2. Không thấy ô *Environment variables* → **Modify options** → tích **Environment variables**.
3. Điền `DB_PASSWORD=<mật khẩu MySQL>;SMARTLIB_PCSC_ENABLED=true` → **Apply → Run**. `.idea/` không được commit.
4. Không đặt `SMARTLIB_BOOTSTRAP_ADMIN`: ADMIN đã có.

**Chạy lại bằng PowerShell:**
```powershell
$env:DB_PASSWORD = Read-Host "MySQL password"; $env:SMARTLIB_PCSC_ENABLED = "true"
cd C:\Users\Acer\IdeaProjects\SmartLibrary; .\mvnw.cmd spring-boot:run
```

## 8. Blockers

| # | Blocker | Ai |
|---|---|---|
| R-1 | Chưa có bằng chứng đăng nhập thành công từ Emulator (tài khoản vừa sẵn sàng) | Android Agent |
| R-2 | Tiến trình nền dừng khi tắt máy; lần sau chạy lại với `DB_PASSWORD` (mục 7) | Người dùng |
| R-3 | Dùng Card Session cần xác nhận quyền dùng reader từ Applet Agent/Project Lead | Applet Agent / Project Lead |
| R-4 | ISSUE_CARD, VERIFY_PIN, GET_INFO chưa có (chờ D-1/D-2/D-3/D-11) | Project Lead |
| R-5 | Chưa có API đổi mật khẩu; thay tài khoản test = tạo mới + khoá cũ | Backend (sau) |

## 9. Sự cố trong quá trình chuẩn bị (minh bạch)

- 11:10: script PowerShell đầu làm hỏng JSON truyền cho `curl.exe` (`POST /students` → `MALFORMED_REQUEST`), nên kiểm thử khi đó không gửi được credentials. Không có dữ liệu sai nào được ghi (đã kiểm DB).
- 11:10: lệnh dừng tiến trình bootstrap chỉ tắt shim `javapath\java.exe`, JVM thật giữ cổng 8080. Đã dừng đúng PID; từ đó dùng `java.exe` đầy đủ đường dẫn để PID chính xác.
- 11:36: khởi động lại có chủ đích để bật PC/SC; instance cũ (203268) đã dừng trước, chỉ còn một instance.
