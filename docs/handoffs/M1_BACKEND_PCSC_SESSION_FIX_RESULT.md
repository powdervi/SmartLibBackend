# M1 — P0 FIX: PC/SC EXCLUSIVE TRANSACTION TIMEOUT

> **Ngày:** 2026-12-03. **Kết luận: FIXED** cho Card Session đọc (SELECT + GET_STATUS) trên JCIDE/JAVACOS thật, với khoảng chờ tới 62 giây giữa hai request và 117 giây trên cùng một phiên.
> Phần VERIFY_PIN → GET_INFO **đã được thiết kế để giữ được** (không reset, không SELECT lại giữa các request), nhưng **chưa kiểm thật**, vì hai lệnh này chưa có trong Backend và thẻ test đang BLANK.
> Không đổi APDU Contract, schema MySQL hay REST endpoint. Không gửi ISSUE_CARD hay APDU ghi nào. Không Terminate/reset Simulator.

## 1. Root cause (đối chiếu source, log và bằng chứng của Applet Agent)

| Câu hỏi | Trả lời, kèm bằng chứng |
|---|---|
| `beginExclusive()` được gọi ở đâu? | **Trước khi sửa:** `PcscApduTransport.connectExclusive()` gọi ngay sau `terminal.connect("*")`, tức là lúc `POST /card-sessions` mở phiên. |
| `endExclusive()` được gọi khi nào? | **Trước khi sửa:** chỉ trong `PcscSession.close()`, tức là khi `DELETE`, khi hết idle 2 phút, khi lỗi transport hoặc khi tắt app. |
| Có giữ exclusive xuyên nhiều HTTP request không? | **Có.** `CardSession` giữ `ApduSession` qua các request (đúng thiết kế, để PIN không mất), nhưng transaction PC/SC đi kèm suốt thời gian đó. Vì vậy khi người dùng chờ trên Android, `SCardBeginTransaction` vẫn đang mở mà không có lệnh nào. |
| Vì sao GET_STATUS lần đầu PASS, lần sau FAIL? | Lần đầu chạy ngay sau `beginExclusive` (chưa idle). Theo Microsoft, transaction để idle quá khoảng 5 giây thì Windows reset thẻ. Lần GET_STATUS sau đó dùng handle đã bị reset nên SCardSvr trả `SCARD_W_RESET_CARD`. Khớp với Test A/B của Applet Agent: giữ exclusive thì FAIL sau 30 giây; giữ handle nhưng không giữ exclusive thì PASS. |
| Exception chain có khớp `SCARD_W_RESET_CARD` không? | Log trước khi sửa (`logs/backend-dev-before-fix.log`, PID 200144) **chỉ ghi tên lớp**: `APDU …INS=04… failed: CardException`. Phiên mở 14:22:42 lỗi lúc 14:23:19 (sau **37 giây**); phiên mở 14:25:45 lỗi lúc 14:26:06 (sau **20 giây**). Backend cũ không log mã PC/SC, nên chuỗi `SCARD_W_RESET_CARD` **không có trực tiếp trong log Backend**. Mã này đến từ probe của Applet Agent trên cùng reader. Mốc thời gian, lệnh bị lỗi và việc bản sửa hết lỗi (mục 4) đều khớp. Bản sửa giờ log mã PC/SC (`pcscCode`) để lần sau có bằng chứng trực tiếp. |

Bằng chứng trong JDK (`java.smartcardio/sun/security/smartcardio/CardImpl.java`, JDK 25.0.5.1):
- `connect` dùng `SCARD_SHARE_SHARED`.
- `endExclusive()` gọi `SCardEndTransaction(cardId, SCARD_LEAVE_CARD)`, nghĩa là **không reset, không deselect**.
- `beginExclusive()` gắn quyền exclusive với thread đã gọi nó (`exclusiveThread`).

## 2. Source đã sửa

| File | Thay đổi |
|---|---|
| `cardgateway/transport/ApduSession.java` | Thêm `<T> T exclusive(Supplier<T> work)`: một đơn vị APDU không bị chen ngang. Phương thức này **abstract** nên mọi decorator buộc phải chuyển tiếp lời gọi. Javadoc ghi rõ cấm giữ exclusive trong lúc chờ người dùng. |
| `cardgateway/transport/PcscApduTransport.java` | `connectExclusive()` đổi thành `connect()`: chỉ mở card handle (shared), **không** `beginExclusive`.<br>`PcscSession.exclusive()`: `beginExclusive`, rồi `work`, rồi `endExclusive` trong `finally`, tất cả trên thread `pcsc-io` của phiên.<br>`transmit()` ngoài một đơn vị thì báo `IllegalStateException`.<br>Lỗi `beginExclusive` báo `IO_ERROR/NOT_SENT` kèm mã PC/SC; timeout khi chờ báo `READER_BUSY/NOT_SENT`.<br>Lỗi `endExclusive` dẫn tới đóng phiên (vẫn trả kết quả của đơn vị đó).<br>Log mã PC/SC (`SCARD_…`) và log DEBUG `exclusive BEGIN/END`.<br>`close()` vẫn gọi `endExclusive` (nếu còn giữ) rồi `disconnect(true)`. |
| `cardgateway/session/CardSessionManager.java` | `use()` bọc `work` trong `session.apdu.exclusive(...)`: **một lời gọi `use` là một đơn vị exclusive**. Lock theo phiên, Semaphore theo reader, quyền sở hữu và idle sweep giữ nguyên. |
| Test: `FakeApduTransport`, `TracingApduTransport`, `PcscSimulatorPocTest`, `CardGatewayTest` | Hỗ trợ và bọc `exclusive`. Fake ghi log `BEGIN/APDU/END`, từ chối APDU ngoài đơn vị, và có thể giả lập thẻ bị reset trước `beginExclusive`. |
| Test mới: `cardgateway/transport/PcscApduTransportTest.java` (7 test, mock `javax.smartcardio`) | Kiểm: thứ tự `connect → begin → transmit… → end` trên `pcsc-io`; không `disconnect` giữa các đơn vị; xử lý `SCARD_W_RESET_CARD` lúc begin và lúc transmit; lỗi `endExclusive`; Semaphore; `pcscCode`. |
| `CardSessionManagerTest` (+3 test) | Mỗi `use` là một đơn vị, không giữ gì giữa các request; lỗi nghiệp vụ trong đơn vị vẫn `END`; thẻ bị reset từ bên ngoài thì phiên bị huỷ và không gửi APDU nào. |

`CardGateway` và `CardSessionService` **không đổi**. `open()` vẫn chạy SELECT + GET_STATUS trong **một** đơn vị; `status()` chỉ chạy GET_STATUS, **không SELECT lại**.

## 3. Cơ chế mới

```
POST /card-sessions ── Semaphore(reader) acquire ── connect("*") [shared, handle kept]
                    └─ use(): BEGIN ─ SELECT ─ GET_STATUS ─ END          (~30–150 ms)
   … user waits 5 s / 40 s / 60 s: handle open, NO PC/SC transaction, applet stays selected …
GET  …/status       └─ use(): BEGIN ─ GET_STATUS ─ END
DELETE / idle 2 min / transport error ── endExclusive (if held) ─ disconnect(RESET) ─ Semaphore release
```

| Yêu cầu | Cách đáp ứng |
|---|---|
| Giữ CardSession và handle qua các request | `CardSession.apdu` giữ `Card` (shared) cho đến khi close |
| Không để hai request hay hai phiên Backend dùng sai reader | Semaphore(1) giữ suốt phiên (409 `CARD_READER_BUSY`) và `ReentrantLock` theo phiên (request đồng thời bị 409) |
| Chỉ `beginExclusive` khi chạy một chuỗi APDU | `CardSessionManager.use` → `ApduSession.exclusive` |
| `endExclusive` trong `finally` | `PcscSession.exclusive` (riêng lỗi transport thì để `close()` xử lý, tránh chờ sau một transmit đang treo) |
| Không giữ exclusive khi chờ người dùng | Đã kiểm bằng log thật (mục 4) và bằng unit test |
| Chạy đúng thread I/O | Mọi lệnh PC/SC được submit vào executor đơn luồng `pcsc-io` của phiên; đã kiểm bằng `PcscApduTransportTest` |
| Không dùng disconnect/reset thay cho `endExclusive` | `endExclusive` dùng `SCARD_LEAVE_CARD`. Chỉ khi chính `endExclusive` lỗi thì mới đóng phiên (reset), vì không thể để transaction treo |
| Không interleave trong một chuỗi | Trong một đơn vị: PC/SC exclusive chặn chương trình khác, lock theo phiên chặn request khác của Backend |
| Chuỗi nghiệp vụ nhiều APDU | Phải nằm trong **cùng một** `use(...)`. Mỗi đơn vị phải ngắn: không được chờ người dùng bên trong `use` |

## 4. REST test thật (03/12, JCIDE/JAVACOS, `JAVACOS Virtual Contact Reader 0`, Backend DEV PID 41540 chạy bản sửa, cùng một phiên)

Reader được người dùng xác nhận là rảnh trước khi chạy. Chỉ gửi SELECT và GET_STATUS.

| Giờ | t (s) | Bước | Kết quả |
|---|---|---|---|
| 15:26:19 | 4 | 1. `POST /card-sessions` | **201**, `BLANK`, PIN 3, PUK 5, CardID 0…0 |
| 15:26:21 | 7 | 2. GET status ngay | **200** |
| 15:26:29 | 14 | 3. Sau 5 giây | **200** |
| 15:26:35 | 21 | POST thêm khi phiên đang mở | **409** `CARD_READER_BUSY` |
| 15:26:37 | 22 | STUDENT GET status | **403** `ACCESS_DENIED` |
| 15:27:14 | 59 | 4. Sau thêm 35 giây (cách lần dùng trước khoảng 46 giây) | **200** |
| 15:28:16 | 121 | 5. Sau thêm 60 giây (cách lần dùng trước 62 giây, dưới idle 120 giây) | **200** |
| 15:28:18 | 123 | 6. `DELETE` | **204** |
| 15:28:19 | 124 | GET status sau DELETE | **404** `CARD_SESSION_NOT_FOUND` |
| 15:28:20 | 125 | 7. Mở phiên mới | **201**; GET status **200** |
| 15:30:45 | — | Idle sweep (không có request trong 2 phút) | log `closed (idle timeout)` |
| 15:30:59 | 284 | GET status phiên đã hết idle | **404** |
| 15:31:01 | 286 | POST sau khi reader được giải phóng | **201**; DELETE **204** |

**Log transport (DEBUG), trích phiên 1:**
```
15:26:19.074 PC/SC exclusive BEGIN
15:26:19.158 APDU INS=A4 -> ResponseApdu[len=0 SW=9000]
15:26:19.214 APDU INS=04 Le=11 -> ResponseApdu[len=11 SW=9000]
15:26:19.220 PC/SC exclusive END (card left as is)
15:26:21.393 BEGIN · 15:26:21.442 INS=04 len=11 SW=9000 · 15:26:21.444 END
15:26:28.813 BEGIN · 15:26:28.850 INS=04 len=11 SW=9000 · 15:26:28.852 END
15:27:14.078 BEGIN · 15:27:14.110 INS=04 len=11 SW=9000 · 15:27:14.111 END
15:28:16.106 BEGIN · 15:28:16.167 INS=04 len=11 SW=9000 · 15:28:16.168 END
```
- Mỗi lần exclusive kéo dài **2–146 ms**. Giữa các request không có transaction nào.
- Mọi GET_STATUS đều trả **11 byte + SW 9000**.
- Số lần `SCARD_W_RESET_CARD`, `WARN` transport hay `CARD_COMMUNICATION_FAILED` trong log sau khi sửa: **0**. Cảnh báo duy nhất là `READER_BUSY` do chủ động mở phiên thứ hai.
- Không leak phiên: mọi phiên đều có dòng `closed` (by client ×2, idle timeout ×1); cuối cùng `POST` vẫn mở được phiên mới.

## 5. Reset/deselect và tác động đến PIN session

Nguồn: Applet `LibraryApplet.deselect()` gọi `pinManager.endSession()`; `PinManager.endSession()` xoá cờ xác thực PIN/PUK và DEK trong RAM; khoá AES và các buffer là `CLEAR_ON_DESELECT`/`TRANSIENT_DESELECT`.

| Sự kiện | Mất PIN session? | Backend sau khi sửa |
|---|---|---|
| `endExclusive` (`SCARD_LEAVE_CARD`) giữa hai request | **Không** (không reset, không deselect) | Diễn ra sau mỗi request |
| GET_STATUS / GET_INFO trong một đơn vị sau | Không | `status()` không SELECT |
| SELECT lại applet | **Có** (JC gọi `deselect()` rồi `select()`) | Backend chỉ SELECT khi `open()`. Hướng dẫn VERIFY_PIN/GET_INFO: **không SELECT** giữa hai lệnh |
| Card reset (`disconnect(true)`, Windows reset, hoặc chương trình khác reset) | **Có** | `close()` chủ động reset. Reset từ bên ngoài sẽ bị phát hiện ở `beginExclusive`/transmit sau đó, và phiên bị huỷ |

**Kiểm thật:** đã chứng minh trên JCIDE rằng applet **vẫn được chọn** sau 46 và 62 giây không giữ exclusive: GET_STATUS (cần applet đang được chọn) trả 9000 mà không SELECT lại. **Chưa kiểm:** VERIFY_PIN → chờ → GET_INFO. Lý do: chưa có endpoint, thẻ đang BLANK, và lượt này không được ghi thẻ (cần ISSUE_CARD trước). Theo source applet và `SCARD_LEAVE_CARD`, PIN session sẽ còn. Cần kiểm thật khi có thẻ ACTIVE.

## 6. Giới hạn: chương trình ngoài Backend

- Semaphore và lock của Backend **chỉ có hiệu lực trong tiến trình Backend**. Handle mở ở chế độ shared, nên giữa hai đơn vị một chương trình khác (JCIDE console, pyscard, probe của Applet Agent, tiến trình Backend thứ hai) **có thể** connect, SELECT applet khác (làm mất PIN) hoặc reset thẻ. Trước khi sửa thì điều này bị chặn, nhưng cái giá là thẻ tự reset sau khoảng 5 giây, nên cách cũ không dùng được.
- **Phát hiện:**
  - (1) Nếu thẻ bị reset hoặc rút ra, `beginExclusive`/transmit sau đó lỗi `SCARD_W_RESET_CARD`/`SCARD_W_REMOVED_CARD`. Khi đó phiên bị huỷ ngay và client nhận `CARD_COMMUNICATION_FAILED` (502). Lần sau client nhận 404, thì mở phiên mới.
  - (2) Nếu thẻ bị đổi, `status()` so CardID với CardID lúc mở; khác thì báo 409 `CARD_MISMATCH` và đóng phiên.
  - (3) Nếu chương trình khác đang giữ transaction, `beginExclusive` chờ tối đa `command-timeout` (10 giây) rồi báo 409 `CARD_READER_BUSY`, và phiên bị huỷ.
- **Không phát hiện được:** chương trình khác chỉ SELECT applet khác (không reset) giữa hai request. GET_STATUS sau đó sẽ trả lỗi SW (applet khác hoặc không có applet), hoặc VERIFY_PIN/GET_INFO sẽ trả `6982` (chưa xác thực). Không có rủi ro ghi sai, nhưng người dùng phải xác thực lại.
- **Vận hành:** trong lúc Android hoặc Backend đang dùng reader, không chạy probe hay JCIDE console gửi APDU vào `Reader 0`.

## 7. Unit/integration test

| Lệnh | Kết quả |
|---|---|
| `./mvnw test` (toàn bộ, sau khi sửa) | **169 chạy, 161 pass, 0 fail, 8 skip** (8 test Simulator opt-in). Tăng +10 so với 159 |
| `-Dtest='PcscApduTransportTest,CardSessionManagerTest,CardGatewayTest,CardSessionIntegrationTest'` (chạy lại sau khi thêm log DEBUG) | **32/32 PASS** |
| `SMARTLIB_PCSC_IT=true -Dtest='CardSession*SimulatorRestTest,PcscSimulatorPocTest'` (JCIDE thật) | **8/8 PASS**: PoC 1, Simulator REST 6 (readers, open/status/close, exclusive giữa hai phiên, idle sweep, lỗi phiên/thẻ/reader, bảo mật), NoCard 1 (409 `CARD_NOT_PRESENT`). Mọi GET_STATUS: `800400000B -> 0003050000000000000000 9000` |
| Kịch bản REST theo thời gian (mục 4) | **PASS** |

## 8. Git

Commit local (không có remote, không push). Xem `git log`: commit *Take PC/SC exclusive access per APDU sequence, not per card session (P0)*. Cùng lúc commit các tài liệu M1 runtime của lượt trước.

## 9. Runtime hiện tại

Backend DEV đang chạy bản sửa: PID **41540** (`logs/backend-dev.pid`), PC/SC **bật**, log transport ở DEBUG (`LOGGING_LEVEL_ORG_EXAMPLE_SMARTLIBRARY_CARDGATEWAY_TRANSPORT=DEBUG`, chỉ ghi INS/độ dài/SW). **Không có phiên nào mở**; reader rảnh. Tài khoản test không đổi (`M1_BACKEND_RUNTIME_HANDOFF.md`).

## 10. Rủi ro còn lại

| # | Rủi ro | Mức |
|---|---|---|
| P-1 | VERIFY_PIN → GET_INFO qua nhiều request chưa kiểm thật (cần thẻ ACTIVE) | Trung bình |
| P-2 | Chương trình ngoài Backend có thể SELECT hoặc reset thẻ giữa hai request (mục 6). Reset thì phát hiện được; SELECT khác thì chỉ lộ ra qua SW lỗi | Thấp (môi trường dev) |
| P-3 | Nếu `beginExclusive` treo do chương trình khác giữ transaction, thread `pcsc-io` có thể kẹt trong native tới khi chương trình kia nhả. Phiên bị huỷ, nhưng handle cũ chỉ được giải phóng khi thread đó trả về (code đã xử lý: nhả transaction và disconnect ngay khi trả về) | Thấp |
| P-4 | Một đơn vị exclusive phải ngắn: nếu sau này một `use` chạy hơn 5 giây giữa hai APDU (ví dụ upload ảnh chậm), Windows có thể reset thẻ. Mỗi APDU là một lần hoạt động trên thẻ, nên chuỗi APDU liên tục vẫn an toàn | Thấp, cần lưu ý khi làm ISSUE_CARD/ảnh |
| P-5 | Backend chạy nền dừng khi tắt máy | Vận hành |

## 11. Android cần làm để retest

1. Dùng Backend đang chạy (`http://10.0.2.2:8080/api/v1/`), tài khoản trong `C:\Users\Acer\.smartlib-e2e.env`.
2. Insert Card (`POST /card-sessions`), rồi **chờ 30–90 giây** giữa các lần bấm "Đọc trạng thái" (`GET …/status`), mỗi lần cách nhau dưới 120 giây (idle timeout). Kỳ vọng luôn 200.
3. Eject (`DELETE`) → 204; Insert lại → 201.
4. Kiểm: chờ quá 2 phút thì nhận 404 `CARD_SESSION_NOT_FOUND`, app tự mở phiên mới; 502 `CARD_COMMUNICATION_FAILED` thì coi phiên đã mất và mở lại.
5. Không để Applet Agent hay probe dùng `Reader 0` trong lúc retest.
6. Ghi `requestId` và mốc thời gian của từng bước để đối chiếu với `logs/backend-dev.log`.

## 12. Applet có thể tiếp tục ISSUE_CARD chưa?

- **Về transport: không còn chặn.** ISSUE_CARD là một APDU đơn (131 byte), sẽ chạy trong một đơn vị `use` ngắn. Việc giữ phiên qua nhiều request giờ đã ổn định.
- **Vẫn chặn bởi quyết định nghiệp vụ** (không đổi so với trước): D-1 (CardID), D-2 (PUK hiển thị một lần), D-3/O-1 (ngày sinh rỗng), D-11/O-2 (131 byte trên JCIDE), cùng operation journal PENDING/ISSUED/FAILED/UNKNOWN. Backend chưa triển khai ISSUE_CARD.
- Khi có thẻ ACTIVE trên JCIDE: ưu tiên kiểm P-1 (VERIFY_PIN → chờ 60 giây → GET_INFO trong cùng phiên).

## Kết luận

**FIXED.** Nguyên nhân là Backend giữ PC/SC exclusive transaction suốt phiên. Giờ Backend chỉ giữ exclusive trong từng chuỗi APDU, còn card handle và reader lease vẫn giữ cho cả phiên. Kiểm thật trên JCIDE: 117 giây với khoảng nghỉ tới 62 giây, mọi GET_STATUS 11 byte + 9000, 0 lần reset; busy, quyền sở hữu, idle timeout và giải phóng reader đều đúng. Riêng VERIFY_PIN → GET_INFO là **thiết kế đã đảm bảo, chưa kiểm thật** (P-1).
