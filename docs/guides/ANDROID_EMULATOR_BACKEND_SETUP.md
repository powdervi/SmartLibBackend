# Chạy Backend thật cho Android Emulator (`10.0.2.2:8080`)

> Đã kiểm thử 03/12/2026 trên máy dev, với DB `smart_library` (MySQL 8.0.44) và tài khoản, dữ liệu hư cấu, sau đó đã dọn sạch.
> Tài liệu này **không** chứa mật khẩu thật. Mọi chỗ `<...>` do người chạy tự điền.

## 1. Điều kiện

| Thành phần | Yêu cầu | Kiểm tra |
|---|---|---|
| JDK | 17 trở lên (máy dev dùng 25) | `java -version` |
| MySQL | 8.x, service `MySQL80` đang chạy, có database `smart_library` gồm 10 bảng (tạo từ `src/main/resources/smart_library_full.sql`) | MySQL Workbench hoặc `sc query MySQL80` |
| Cổng | 8080 trống | `netstat -ano \| findstr :8080` |
| Mật khẩu DB | chỉ qua biến môi trường `DB_PASSWORD`; user mặc định `root` (đổi bằng `DB_USERNAME`) | — |

Backend chạy bằng **HTTP Basic, không có endpoint login**: Android gửi header `Authorization` trên mọi request và gọi `GET /api/v1/auth/me` để "đăng nhập".

## 2. Đặt biến môi trường (không ghi vào file trong repo)

**PowerShell (chỉ có hiệu lực trong cửa sổ hiện tại):**
```powershell
$env:DB_PASSWORD = Read-Host "MySQL password"    # gõ mật khẩu, không lưu vào lịch sử lệnh
```

**IntelliJ:** Run → Edit Configurations → chọn cấu hình `SmartLibraryApplication` → **Modify options** → tích **Environment variables** → điền `DB_PASSWORD=<...>`. Run configuration nằm trong `.idea/`, thư mục này đã được `.gitignore` loại trừ.

## 3. Lần đầu: tạo ADMIN đầu tiên (chỉ một lần)

`POST /users` cần quyền ADMIN, nên ADMIN đầu tiên được tạo bằng biến môi trường khi khởi động. Cơ chế này tự bỏ qua nếu đã có ADMIN.
```powershell
$env:SMARTLIB_BOOTSTRAP_ADMIN = "true"
$env:SMARTLIB_ADMIN_USERNAME  = "<admin-username>"
$env:SMARTLIB_ADMIN_PASSWORD  = Read-Host "Admin password (8-72 ký tự)"
.\mvnw.cmd spring-boot:run          # hoặc: java -jar target\SmartLibrary-0.0.1-SNAPSHOT.jar
```
Log sẽ có dòng `Bootstrap ADMIN '<admin-username>' created` (không in mật khẩu). Sau đó **dừng app và xoá biến**:
```powershell
Remove-Item Env:SMARTLIB_BOOTSTRAP_ADMIN, Env:SMARTLIB_ADMIN_PASSWORD
```

## 4. Chạy hằng ngày

```powershell
$env:DB_PASSWORD = Read-Host "MySQL password"
.\mvnw.cmd spring-boot:run
```
- App lắng nghe trên `0.0.0.0:8080` và `[::]:8080` (đã kiểm tra), nên Emulator truy cập được qua `10.0.2.2`.
- Khởi động khoảng 4–15 giây. Sẵn sàng khi `curl http://localhost:8080/api/v1/auth/me` trả **401**.
- Card API (reader/thẻ ảo) mặc định **tắt**. Chỉ bật khi cần và khi Applet Agent không dùng reader: `$env:SMARTLIB_PCSC_ENABLED = "true"`.

## 5. Tạo dữ liệu thử nghiệm (hư cấu, không dùng dữ liệu cá nhân thật)

```powershell
$A = "<admin-username>:<admin-password>"
# 1) Hồ sơ sinh viên giả
curl.exe -u $A -H "Content-Type: application/json" `
  -d '{\"studentCode\":\"DEV0001\",\"fullName\":\"Sinh Vien Thu Nghiem\",\"dateOfBirth\":\"2004-05-06\",\"classDepartment\":\"CNTT-DEMO\"}' `
  http://localhost:8080/api/v1/students
# -> 201, ghi lại data.id (ví dụ 1)

# 2) Tài khoản đăng nhập STUDENT liên kết với hồ sơ đó
curl.exe -u $A -H "Content-Type: application/json" `
  -d '{\"username\":\"sv.dev0001\",\"password\":\"<student-password>\",\"role\":\"STUDENT\",\"studentId\":1}' `
  http://localhost:8080/api/v1/users
# -> 201

# 3) Kiểm tra
curl.exe -u "sv.dev0001:<student-password>" http://localhost:8080/api/v1/auth/me      # 200, role STUDENT, studentId 1
curl.exe -u "sv.dev0001:<student-password>" http://localhost:8080/api/v1/students/me  # 200
```
Gửi mật khẩu tài khoản test cho Android Agent qua kênh riêng, **không** commit vào repo nào.

## 6. Cấu hình phía Android

| Mục | Giá trị |
|---|---|
| Base URL (Emulator) | `http://10.0.2.2:8080/api/v1/` |
| Base URL (máy thật cùng Wi-Fi) | `http://<IP-LAN-của-PC>:8080/api/v1/`, và có thể phải mở Windows Firewall cho Java ở cổng 8080 |
| Cleartext HTTP | Bản debug cần cho phép HTTP tới `10.0.2.2` (Network Security Config hoặc `usesCleartextTraffic` chỉ cho debug). Bản release phải dùng HTTPS |
| Header | `Authorization: Basic base64(username:password)` trên **mọi** request |
| Lỗi | Envelope `{error:{code,message,requestId,fieldErrors?}}`, xem `docs/contracts/REST_API_CONTRACT_CURRENT.md` |

## 7. Sự cố thường gặp

| Triệu chứng | Nguyên nhân / cách xử lý |
|---|---|
| App không khởi động, lỗi `Could not resolve placeholder 'DB_PASSWORD'` | Chưa đặt `DB_PASSWORD` trong môi trường của tiến trình chạy app |
| `Access denied for user 'root'` | Sai mật khẩu, hoặc cần `DB_USERNAME` |
| `Schema-validation: missing table` | DB chưa có schema; chạy `smart_library_full.sql` vào `smart_library` (Backend không tự tạo bảng) |
| Emulator báo `Failed to connect to /10.0.2.2:8080` | App chưa chạy, hoặc chạy ở cổng khác |
| Android nhận `CLEARTEXT communication not permitted` | Chưa cho phép HTTP cleartext ở bản debug |
| 401 `INVALID_CREDENTIALS` dù đúng mật khẩu | Kiểm tra encode Basic (UTF-8), khoảng trắng thừa |
| 401 `ACCOUNT_LOCKED`/`ACCOUNT_DISABLED` | ADMIN mở khoá: `PATCH /api/v1/users/{id}/status {"status":"ACTIVE"}` |
