# M2 — BACKEND CONTRACT FREEZE RESULT

> **Ngày:** 2026-12-03.
> **CONTRACT: FROZEN** — `docs/contracts/REST_API_CONTRACT_M2_APPROVED.md`, M2 v1.0. Source, contract và test tự động đã khớp nhau.
> **M2 E2E: CHƯA PASS** — chưa chạy REST trên JCIDE thật.
> Lượt này không restart Backend DEV, không dùng JCIDE, không gửi APDU nào tới reader thật, không sửa repository Android/Applet, không đổi APDU Contract hay schema DB, không push.

## 1. Kết quả

| Mục | Kết quả |
|---|---|
| 13 quyết định M2-D1…D13 | Đã triển khai theo đúng nội dung Project Lead duyệt (bảng §2) |
| REST contract | `REST_API_CONTRACT_M2_APPROVED.md` v1.0 **APPROVED / FROZEN**. `REST_API_CONTRACT_M2_DRAFT.md` đánh dấu SUPERSEDED, giữ làm lịch sử. `REST_API_CONTRACT_CURRENT.md` trỏ sang bản APPROVED |
| Master Spec | `docs/spec/SMART_LIBRARY_MASTER_SPEC_v1_1.md` (Backend repo): v1.0 giữ nguyên 100% dòng gốc, thêm 9 khối `[M2 v1.1 — ĐÃ DUYỆT]` và §16 Change Log. Xem §6 về các bản sao khác |
| APDU Contract | **Không đổi.** Layout ISSUE 131 byte giữ nguyên |
| Schema MySQL | **Không đổi** (Hibernate `validate` pass) |
| Test | `./mvnw test`: **198 chạy · 190 pass · 0 fail · 0 error · 8 skip** (Simulator opt-in). DB test và DB dev sau khi chạy: 0 dòng `cards` và `card_operations` |
| Commit | Local, branch hiện tại, **không push**. Hash ghi trong báo cáo cuối của lượt |

## 2. Thay đổi source theo từng quyết định

| ID | Thay đổi |
|---|---|
| D1 | Không đổi (`SecureRandomCardIdGenerator`, kiểm trùng 5 lần, `uq_cards_card_uid`) |
| D2 | `IssueCardRequest` thêm `char[] puk` (`@NotNull @SecretDigits(8,8)`), `toString` che. `CardIssueService` dùng PUK từ request và xoá cả PIN lẫn PUK trong `finally`. `IssueCardResponse` bỏ `puk` |
| D3 | **Xoá** `PukEscrow`, `PukGenerator`, `PukEscrowAndGeneratorsTest`, enum `PukDelivery`, cấu hình `puk-replay-window` |
| D4 | `IssueProfiles`: `dateOfBirth` bắt buộc, trong `1900-01-01`…hôm nay (Asia/Ho_Chi_Minh), nếu không thì 422. Không còn đường ghi `00000000` |
| D5 | `IssueProfiles`: NFC, rồi đo byte UTF-8; vượt 48/32 → 422 `CARD_PROFILE_NOT_ENCODABLE` với `fieldErrors` liệt kê mọi trường sai. Bỏ `truncatedFields`, bỏ hàm cắt `BinaryFields.utf8Prefix` |
| D6 | `CardIssueProperties.policy` (`app.card.issue.policy.max-books/loan-days/fine-per-day-vnd/debt-threshold-vnd`), mặc định APDU §3.1. Kiểm miền lúc khởi động |
| D7 | Bỏ `@Future`. Chỉ còn một lớp kiểm trong service theo `app.card.issue.zone: Asia/Ho_Chi_Minh`, trần `max-validity-years: 10`. Lỗi là 400 `VALIDATION_FAILED` với `fieldErrors[expiresOn]` |
| D8 | Không đổi (body) |
| D9 | Không đổi. Xoá `RECONCILIATION_CONFIRMATION_REQUIRED` (thuộc D10) |
| D10 | `ReconcileIssueRequest` chỉ còn `sessionId`. Thẻ BLANK hoặc CardID khác → 409 `CARD_MISMATCH` + `details.observedState`, operation **giữ UNKNOWN**, slot giữ nguyên, không ISSUE lại. Xoá `reconcileNotApplied` (journal và entity) và tiền tố `NOT_APPLIED` |
| D11 | Không đổi (`FAILED` + `NOT_SENT:`) |
| D12 | Không đổi (`/card-sessions/**` và `/cards/issue`, `/cards/operations/*/reconcile`: ADMIN, chủ phiên) |
| D13 | Không đổi. `BusinessException` thêm `fieldErrors` để lỗi nghiệp vụ trả `fieldErrors` như validation |

Giữ nguyên:
- journal `PREPARED → IN_FLIGHT → SUCCEEDED / FAILED / UNKNOWN → RECONCILED`;
- idempotency (claim trong RAM, so ADMIN + `studentId` + `expiresOn`);
- mỗi operation gửi ISSUE_CARD tối đa một lần;
- một exclusive unit PC/SC, không SELECT lại;
- không giữ transaction DB trong lúc I/O với thẻ.

File source đổi: `card/issue/{CardIssueService, CardIssueController, CardIssueProperties, IssueCardRequest, IssueCardResponse, ReconcileIssueRequest, IssueProfiles, IssueJournal}.java`, `card/entity/CardOperation.java`, `cardgateway/codec/BinaryFields.java`, `exception/{BusinessException, ErrorCode, ErrorResponses, GlobalExceptionHandler}.java`, `application.yaml`.

## 3. Thay đổi contract so với DRAFT

Chi tiết ở `REST_API_CONTRACT_M2_APPROVED.md` §10 (C-1…C-13). Tóm tắt:

1. Request issue **thêm `puk`** (bắt buộc, 8 chữ số).
2. Response issue **bỏ `puk`, `pukDelivery`, `truncatedFields`**.
3. Hồ sơ quá dài → **422**, không cắt nữa.
4. Thiếu DOB → **422 `dateOfBirth`**.
5. `expiresOn` kiểm theo **Asia/Ho_Chi_Minh**; lỗi có `fieldErrors`.
6. Policy cấu hình được phía server.
7. Reconcile: bỏ `sameCardConfirmed`; thẻ BLANK → **409 `CARD_MISMATCH`, vẫn UNKNOWN**.
8. Bỏ ErrorCode `RECONCILIATION_CONFIRMATION_REQUIRED` và tiền tố `NOT_APPLIED:`.
9. Thêm `details.observedState`.
10. verify-pin, profile, phân quyền, idempotency: **không đổi**.

## 4. Test

```
./mvnw test  (DB_PASSWORD truyền inline, không lưu)
Tests run: 198, Failures: 0, Errors: 0, Skipped: 8   — BUILD SUCCESS
```

So với lượt trước (200): bỏ 4 test escrow/generator, thêm 1 unit test và 1 integration test. Một số test cũ được viết lại theo quyết định mới.

| Test | Số | Kiểm gì (mới/sửa) |
|---|---|---|
| `CardIssueServiceTest` | 4 | PUK trong APDU đúng là PUK của request; policy cấu hình (`030A006400002328`) được ghi; PIN/PUK bị xoá sau request; `toString` của request/response không chứa PIN/PUK; `expiresOn` = "hôm nay" ICT (UTC vẫn là hôm qua) bị từ chối trước mọi APDU; lỗi DB sau 9000 → UNKNOWN; lỗi DB trước khi gửi → không gửi ISSUE |
| `IssueProfilesTest` | 6 | đúng 48/32 byte được chấp nhận; vượt → 422 liệt kê `fullName` + `classDepartment`, không cắt; NFC; DOB null/< 1900/tương lai → 422; MSSV, NUL, tên trống |
| `CardIssueIntegrationTest` | 11 | REST: payload 131 byte với PUK từ request và policy mặc định; response/replay **không có** `puk`/`pukDelivery`/`truncatedFields`; log và body không chứa PIN/PUK; PUK sai định dạng (7, 9 chữ số, chữ cái) hoặc thiếu → 400 `fieldErrors[puk]`, không echo; `expiresOn` hôm nay (ICT) hoặc > 10 năm → 400 `fieldErrors[expiresOn]`; quá dài/thiếu DOB → 422 trước mọi journal/APDU; reconcile thẻ BLANK (kể cả khi gửi `sameCardConfirmed:true`) và thẻ khác → 409 `CARD_MISMATCH`, vẫn UNKNOWN, giữ slot, ISSUE chỉ gửi 1 lần; reconcile đúng thẻ → RECONCILED; rejected / not-sent / abandoned / idempotency / quyền như trước |
| `CardPinIntegrationTest` | 8 | không đổi, pass |

Toàn bộ dùng **FakeApduTransport** và DB `smart_library_test` (rollback).

## 5. Hướng dẫn Android Agent (đọc READ-ONLY từ Backend repo)

**Nguồn:**
- `C:\Users\Acer\IdeaProjects\SmartLibrary\docs\contracts\REST_API_CONTRACT_M2_APPROVED.md`;
- DTO gốc trong `src/main/java/org/example/smartlibrary/card/issue/` và `cardgateway/dto/`.

Không sửa repository Backend. Backend Agent không sửa repository Android.

### 5.1 DTO (Java, Gson/Moshi tuỳ dự án)

```java
// POST /api/v1/cards/issue
class IssueCardRequest {
    String idempotencyKey;   // UUID.randomUUID().toString(), sinh 1 lần / lần bấm, giữ khi retry
    String sessionId;
    long studentId;
    String pin;              // 4–6 chữ số, sinh viên nhập (xoá khỏi bộ nhớ màn hình sau kết quả cuối)
    String puk;              // 8 chữ số, app sinh bằng SecureRandom
    String expiresOn;        // "YYYY-MM-DD", > hôm nay (Asia/Ho_Chi_Minh), <= +10 năm
}

class IssueCardResponse {
    long operationId;
    String operationStatus;  // SUCCEEDED | RECONCILED
    long cardId;
    String cardUid;          // 16 hex
    long studentId;
    String issuanceStatus;   // ISSUED
    String managementStatus; // ACTIVE
    String expiresOn;
    String issuedAt;         // ISO-8601 UTC
    boolean replayed;
    Chip chip;               // có thể null
    static class Chip { String appletState; int pinTriesLeft; int pukTriesLeft; String readAt; }
}

// POST /api/v1/cards/operations/{operationId}/reconcile  → IssueCardResponse
class ReconcileIssueRequest { String sessionId; }

// POST /api/v1/card-sessions/{sessionId}/verify-pin
class VerifyPinRequest  { String pin; }
class VerifyPinResponse { boolean verified; String cardUid; String appletState; int pinTriesLeft; String verifiedAt; }

// GET /api/v1/card-sessions/{sessionId}/profile
class CardProfileResponse { String cardUid; String studentCode; String fullName; String birthDate /* nullable */;
                            String classDepartment; String expiryDate; String source /* "CHIP" */; String readAt; }

// Lỗi chung — thêm 2 field (bỏ qua nếu không có)
class ApiError { String code; String message; String requestId;
                 List<FieldViolation> fieldErrors; Map<String, Object> details; }
class FieldViolation { String field; String message; }
```

**Bỏ khỏi DTO nếu đã viết theo DRAFT:** `IssueCardResponse.puk`, `.pukDelivery`, `.truncatedFields`, và `ReconcileIssueRequest.sameCardConfirmed`.

### 5.2 Retrofit

```java
@POST("api/v1/cards/issue")
Call<ApiResponse<IssueCardResponse>> issueCard(@Body IssueCardRequest body);

@POST("api/v1/cards/operations/{operationId}/reconcile")
Call<ApiResponse<IssueCardResponse>> reconcileIssue(@Path("operationId") long operationId,
                                                    @Body ReconcileIssueRequest body);

@POST("api/v1/card-sessions/{sessionId}/verify-pin")
Call<ApiResponse<VerifyPinResponse>> verifyPin(@Path("sessionId") String sessionId, @Body VerifyPinRequest body);

@GET("api/v1/card-sessions/{sessionId}/profile")
Call<ApiResponse<CardProfileResponse>> cardProfile(@Path("sessionId") String sessionId);
```

Tất cả dùng HTTP Basic của ADMIN, giống các API card session hiện có.

### 5.3 Xử lý kết quả `issueCard`

| HTTP / code | Android |
|---|---|
| 201 | Thành công. Nhắc thủ thư lưu PUK đã hiển thị, rồi xoá PUK khỏi bộ nhớ màn hình |
| 200 `replayed=true` | Cùng kết quả (retry sau mất phản hồi). PUK là PUK app đã gửi |
| IOException / timeout | **Gửi lại y nguyên** (cùng key, cùng PIN/PUK). Không sinh key hay PUK mới |
| 400 `VALIDATION_FAILED` | Hiện lỗi theo `fieldErrors[].field` (`pin`, `puk`, `expiresOn`, …) |
| 422 `CARD_PROFILE_NOT_ENCODABLE` | Báo sửa hồ sơ: `fullName` / `classDepartment` (quá dài), `dateOfBirth` (thiếu/sai), `studentCode` |
| 409 `CARD_NOT_BLANK` / `STUDENT_ALREADY_HAS_CARD` / `CARD_READER_BUSY` / `IDEMPOTENCY_KEY_REUSED` / `CARD_OPERATION_IN_PROGRESS` | Thông báo tương ứng |
| 502 `CARD_COMMAND_REJECTED`, 502/503/504 lỗi reader | Thẻ **chưa** được phát hành. Muốn thử lại thì key mới và PUK mới |
| 422 `CARD_OPERATION_FAILED` | Như trên |
| **502 `CARD_OPERATION_UNKNOWN`** | **Khoá phát hành lại** cho sinh viên. Lưu `details.operationId`. Giữ PUK đã hiển thị cho thủ thư (thẻ có thể đã mang PUK này). Mở phiên mới trên **cùng thẻ** rồi gọi `reconcileIssue` |
| reconcile 200 | Đã phát hành |
| reconcile 409 `CARD_MISMATCH` | Vẫn UNKNOWN (`details.observedState`). Báo thủ thư; không phát hành lại |

Gợi ý sinh PUK:

```java
SecureRandom r = new SecureRandom();
char[] puk = new char[8];
for (int i = 0; i < 8; i++) puk[i] = (char) ('0' + r.nextInt(10));
```

Không log, không lưu SharedPreferences/DB, không đưa vào crash report hay analytics. Nên bật `FLAG_SECURE` cho màn hình hiển thị PUK.

### 5.4 Thứ tự tích hợp

1. `ApiError.details` + `fieldErrors` → `verifyPin` / `cardProfile`. Có thể làm ngay; DTO không đổi so với DRAFT.
2. `issueCard` + màn hình sinh PUK → `reconcileIssue`.
3. Chạy thật: chờ Backend DEV được restart bản này (B-2).

## 6. Blocker / chưa nghiệm thu

| # | Nội dung | Ai gỡ |
|---|---|---|
| B-1 | **REST E2E trên JCIDE chưa chạy** (issue → verify-pin → profile → reconcile). M2 **không PASS** cho tới khi có. Cần một thẻ BLANK (thẻ `F102030405060708` đang ACTIVE, không được phát hành lại) | Project Lead giao lượt E2E; Applet Agent chuẩn bị thẻ BLANK |
| B-2 | Backend DEV đang chạy là bản trước M2, chưa có 4 endpoint. Lượt này không được restart | Lượt sau, khi được yêu cầu |
| B-3 | **Master Spec có nhiều bản:** bản v1.1 nằm ở Backend repo `docs/spec/SMART_LIBRARY_MASTER_SPEC_v1_1.md`. Bản v1.0 trong repo Android (`BookLibarary2/SMART_LIBRARY_MASTER_SPEC_v1_0.md`) và `Downloads` **chưa đổi**, vì lượt này cấm sửa repo Android | Project Lead chọn bản chính thức; Android Agent đồng bộ trong repo Android |
| B-4 | UNKNOWN không xác minh được (thẻ BLANK, thẻ hỏng/mất) giữ slot của sinh viên vô thời hạn. Chưa có API thu hồi/huỷ có audit (OD-06, Master Spec §5.5) | Project Lead: quy trình/milestone revoke-reconciliation |
| B-5 | Applet chưa được kiểm với DOB BCD thật qua REST (M1 Applet đã ghi `20041203` bằng APDU trực tiếp: PASS) | E2E B-1 |
| B-6 | Dev dùng HTTP cleartext tới `10.0.2.2`; PIN/PUK đi không mã hoá ở dev | Production: HTTPS (Master Spec §4.1) |
| B-7 | Thông báo validation PUK là `"must be 8-8 digits"` (đúng nghĩa nhưng câu chữ thô). Android nên hiển thị theo `field`, không theo `message` | Không chặn |
| B-8 | Claim idempotency trong RAM → chỉ đúng với một instance | Ghi nhận; đúng mô hình một reader |

## 7. Bảo mật đã kiểm

- PIN/PUK: `char[]`, xoá trong `finally`; `toString` che; không có trong response, lỗi, log (test `OutputCaptureExtension`) hay MySQL. Không còn giữ PUK trong RAM.
- Validation PIN/PUK không echo giá trị (test).
- `git diff --cached` được quét chuỗi mật khẩu DB trước khi commit: 0 kết quả. Không có credentials trong source hay tài liệu.
