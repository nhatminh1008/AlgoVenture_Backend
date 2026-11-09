# Báo cáo kiến trúc & Forgot Password — AlgoVenture Backend

**Ngày rà soát:** 08/11/2026  
**Phạm vi:** mã nguồn Spring Boot, cấu hình, migration và integration test hiện có. Đây là đánh giá tĩnh; không thay đổi mã nghiệp vụ.

## Kết luận ngắn

Project **đã đi đúng mô hình 3 layer ở mức nền tảng**:

```text
Controller (HTTP + validation) → Service (nghiệp vụ) → Repository (JdbcTemplate/SQL) → PostgreSQL
```

Controller không trực tiếp gọi SQL và repository nhìn chung dùng tham số `?`, nên không có lỗi kiến trúc 3-layer nghiêm trọng. Tuy nhiên, cấu trúc hiện tại chưa thật sự “refactor chuẩn” để mở rộng an toàn: `PortalService` đang thành *god service*, nhiều service phụ thuộc nó cho các tiện ích lẫn nghiệp vụ, và ranh giới feature còn mờ.

Chức năng **forgot password hiện chưa tồn tại**: không có endpoint, DTO, mail sender, cấu hình SMTP, bảng reset token, hay test tương ứng. SMTP chỉ là kênh gửi email; phần quan trọng nhất cần bổ sung là vòng đời reset token bảo mật.

## Hiện trạng đã kiểm tra

| Hạng mục | Kết quả | Bằng chứng |
|---|---|---|
| 3 layer cơ bản | Có | `controller/` gọi service; service gọi repository; các repository dùng `JdbcTemplate`. |
| Interface service | Có cho đa số domain lớn | Ví dụ `PortalService`/`PortalServiceImpl`, `AdminService`/`AdminServiceImpl`. `AuthService`, `GameAuthService` chưa theo cùng quy ước. |
| Transaction | Có, phần lớn đặt ở service | Các `*ServiceImpl` dùng `@Transactional`; cần chọn `readOnly=true` nhất quán cho truy vấn. |
| Data access | JDBC + Flyway, không phải JPA | Model chủ yếu là `record` DTO/domain projection; không có Hibernate entity. |
| Forgot password/SMTP | Chưa có | Không có `spring-boot-starter-mail`, `JavaMailSender`, endpoint, hoặc migration reset token. |
| Test reset password | Chưa có | Test hiện bao phủ đăng nhập/đăng ký và nghiệp vụ game, không có reset flow. |

## Các phát hiện ưu tiên

### P0 — cần xử lý trước khi production

1. **JWT signing key được sinh mới ở mỗi lần chạy.** `JwtConfig.keyPair()` tạo RSA key pair trong bộ nhớ. Tất cả JWT hợp lệ sẽ mất hiệu lực sau restart và không thể chạy nhiều instance vì mỗi instance dùng key khác nhau. Chuyển sang key bền vững từ secret manager/keystore hoặc dùng authorization server; thêm `kid` cố định/quy trình rotation.

2. **Game logout không revoke JWT.** `GameAuthService.logout()` chỉ là no-op, trong khi endpoint vẫn trả `204`. Đây là lựa chọn hợp lệ *chỉ khi* API/tài liệu nói rõ logout phía client và token ngắn hạn; nhưng reset password cần vô hiệu hóa token cũ. Chọn một trong hai: access token ngắn hạn + refresh-token rotation/revocation, hoặc thêm `token_version`/deny-list kiểm tra server-side.

3. **Không được trả kết quả khác nhau giữa email tồn tại/không tồn tại ở forgot password.** Endpoint request reset luôn trả cùng `202 Accepted` (ví dụ: “Nếu email hợp lệ, email hướng dẫn đã được gửi”), để tránh account enumeration.

### P1 — nên làm trong đợt triển khai reset password

1. **`PortalService` quá tải.** Nó vừa tạo UUID/map/JSON/audit, vừa mapping `ResultSet`, vừa kiểm tra lớp/bài tập/quiz. Các service như `AdminServiceImpl`, `InstructorServiceImpl`, `LearnerServiceImpl`, `GameServiceImpl` cùng phụ thuộc nó. Tách dần thành `IdGenerator`, `JsonCodec`, `AuditService`, và các application service theo feature; mapping DB thuộc repository/mapper.

2. **Chính sách password không nhất quán.** Admin DTO yêu cầu tối thiểu 10 ký tự, game register chỉ 6; các nơi kiểm tra giới hạn BCrypt 72 byte bằng tay. Tạo `PasswordPolicy` dùng chung, áp dụng cả create/register/reset; nên dùng minimum 10–12 ký tự và giới hạn 72 byte với BCrypt.

3. **Repository và model đang trả `Map<String,Object>` nhiều.** Cách này linh hoạt nhưng mất kiểm tra kiểu, khó refactor và dễ lỗi runtime. Thay thế dần response nội bộ bằng record theo use case (vd. `ClassSummary`, `AssignmentDetail`); controller mới map sang API DTO.

4. **Mail không nên gửi trong transaction DB.** Commit reset token trước, sau đó gửi bằng event/outbox/queue. Nếu gửi lỗi, có retry thay vì giữ transaction/connection trong lúc chờ SMTP.

5. **Tài liệu bị lệch khỏi code.** README/báo cáo cũ mô tả “opaque token/session” ở một số chỗ, trong khi `ClassroomSecurity` và `JwtTokenService` đang dùng JWT; `SessionRepository`/`LearnerSessions` còn dấu vết cơ chế trước. Chuẩn hóa một chiến lược và loại bỏ code không còn dùng.

### P2 — cải thiện chất lượng duy trì

- Thiết lập UTF-8 cho source/resource/build; các chuỗi tiếng Việt hiện hiển thị lỗi mã hóa trong mã nguồn/README.
- Dùng `@ConfigurationProperties` cho cấu hình ứng dụng (mail, frontend URL, token expiry) thay vì rải `@Value`/đọc biến môi trường.
- Thêm test cho security boundary: JWT sau restart/rotation, logout/revoke, reset token hết hạn/đã dùng, rate limit, và password policy.
- Bổ sung observability: log có cấu trúc, correlation ID, metric gửi mail thất bại, alert cho reset spike. Không log token hoặc URL reset đầy đủ.

## Có nên tạo `BaseEntity`?

**Không nên tạo `BaseEntity` ở thời điểm này.** Dự án dùng `JdbcTemplate`, không dùng JPA/Hibernate entity. `Account`, `Catalog`, `BubbleTrace`, `PracticeCatalog` là record/projection chứ không phải ORM entity, nên một `@MappedSuperclass BaseEntity` sẽ không được dùng và làm kiến trúc lẫn lộn.

Nếu mục tiêu là chuẩn hóa dữ liệu, hãy làm theo hướng phù hợp JDBC:

- Quy ước schema/migration: các bảng mới có `created_at`, `updated_at`, và khi cần `created_by`, `updated_by`.
- Dùng `Instant`/`OffsetDateTime` trong record/domain thay vì chuỗi khi xây feature mới.
- Có thể tạo record nhỏ `AuditedMetadata` hoặc `AuditService`; không ép các bảng hiện hữu kế thừa một lớp Java.

Chỉ cân nhắc `BaseEntity` khi có quyết định chuyển sang JPA một cách nhất quán, đa số entity thực sự dùng chung lifecycle/audit fields, và đội ngũ chấp nhận trade-off ORM.

## Thiết kế đề xuất cho forgot password qua SMTP

### API công khai

```text
POST /api/auth/password-reset-requests
{ "email": "user@example.com" }
→ 202 Accepted, thông điệp chung cho mọi email

POST /api/auth/password-resets
{ "token": "raw-token-from-email", "newPassword": "..." }
→ 204 No Content
```

Hai endpoint này phải `permitAll`; endpoint POST vẫn cần cân nhắc CSRF tùy client. Với portal browser dùng cookie, giữ CSRF; nếu email mở frontend độc lập, frontend lấy CSRF trước khi submit. Không đưa reset token vào header/log/error response.

### Schema (migration Flyway mới, ví dụ V11)

```sql
CREATE TABLE password_reset_tokens (
  id UUID PRIMARY KEY,
  user_id VARCHAR(36) NOT NULL REFERENCES app_users(id) ON DELETE CASCADE,
  token_hash CHAR(64) NOT NULL UNIQUE,
  expires_at TIMESTAMPTZ NOT NULL,
  used_at TIMESTAMPTZ NULL,
  created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
  requested_ip_hash CHAR(64) NULL
);
CREATE INDEX idx_password_reset_tokens_user_active
  ON password_reset_tokens(user_id, expires_at)
  WHERE used_at IS NULL;
```

- Sinh raw token bằng `SecureRandom` ít nhất 32 bytes, Base64 URL-safe.
- Chỉ lưu `SHA-256(rawToken)` (hoặc HMAC-SHA-256 với server pepper) trong DB; raw token chỉ xuất hiện một lần trong email.
- TTL 15–30 phút; one-time use; request mới vô hiệu token cũ của user.
- Khi reset thành công: cập nhật BCrypt hash, đánh dấu token `used_at`, vô hiệu tất cả session/JWT cũ theo cơ chế đã chọn, và ghi audit event `auth.password_reset` — trong **một transaction**.

### SMTP và cấu hình bí mật

Thêm dependency vào `pom.xml`:

```xml
<dependency>
  <groupId>org.springframework.boot</groupId>
  <artifactId>spring-boot-starter-mail</artifactId>
</dependency>
```

Thêm cấu hình chỉ chứa biến môi trường vào `application.properties`:

```properties
spring.mail.host=${SMTP_HOST}
spring.mail.port=${SMTP_PORT:587}
spring.mail.username=${SMTP_USERNAME}
spring.mail.password=${SMTP_PASSWORD}
spring.mail.properties.mail.smtp.auth=true
spring.mail.properties.mail.smtp.starttls.enable=true
spring.mail.properties.mail.smtp.starttls.required=true
spring.mail.properties.mail.smtp.connectiontimeout=5000
spring.mail.properties.mail.smtp.timeout=5000
spring.mail.properties.mail.smtp.writetimeout=5000

app.mail.from=${MAIL_FROM}
app.web.public-url=${PUBLIC_WEB_URL}
app.auth.password-reset.ttl=PT30M
```

Thêm vào `.env.example` **placeholder, không phải credential thật**:

```properties
SMTP_HOST=smtp.example.com
SMTP_PORT=587
SMTP_USERNAME=replace-me
SMTP_PASSWORD=replace-me
MAIL_FROM=no-reply@example.com
PUBLIC_WEB_URL=https://app.example.com
```

Production nên lấy `SMTP_PASSWORD` từ secret manager/platform secret. Với Gmail/Outlook, dùng app password/OAuth theo chính sách nhà cung cấp, không dùng mật khẩu tài khoản chính. Dùng port 587 + STARTTLS; port 465 chỉ khi nhà cung cấp yêu cầu SMTPS và cấu hình riêng. Cấu hình SPF, DKIM, DMARC cho domain gửi để giảm spam/phishing.

### Các lớp nên thêm

```text
controller/PasswordResetController.java
service/PasswordResetService.java (+ implementation nếu giữ convention hiện tại)
repository/PasswordResetTokenRepository.java
dto/PasswordResetDtos.java
mail/MailService.java             # adapter quanh JavaMailSender
config/MailProperties.java        # @ConfigurationProperties
db/migration/V11__password_reset_tokens.sql
```

`PasswordResetService` sở hữu use case; `MailService` chỉ gửi mail, không chứa luật token. Repository chỉ giữ SQL parameterized. Đó là một feature dọc rõ ràng nhưng vẫn phù hợp 3 layer hiện tại.

## Lộ trình xử lý khuyến nghị

1. **Chốt chiến lược authentication/token**: persistent signing key + refresh/revoke (khuyến nghị), hoặc token version. Sửa tài liệu và loại code session/JWT thừa trước khi gắn reset password.
2. **Chuẩn hóa password policy**: một service/validator dùng chung cho create, register và reset; thêm test biên 72 byte.
3. **Thêm V11 và flow reset**: schema token hash, repository, service, controller, security rules và audit.
4. **Kết nối SMTP an toàn**: dependency + properties + secret injection + template email; triển khai outbox/retry nếu môi trường production.
5. **Thêm test**: request luôn 202, token không được lưu raw, hết hạn/đã dùng bị từ chối, token mới thay token cũ, reset đổi được password, phiên/token cũ mất hiệu lực, lỗi SMTP không làm lộ account.
6. **Refactor dần theo feature**: tách `PortalService` trước, rồi chuyển từ `Map<String,Object>` sang record. Không cần big-bang package rewrite hay BaseEntity.

## Tiêu chí hoàn tất tối thiểu

- Không có SMTP credential trong Git/log/test output.
- Reset token chỉ dùng một lần, hết hạn tối đa 30 phút và DB chỉ có hash.
- Response request reset không tiết lộ email tồn tại hay không.
- Mật khẩu mới hợp lệ theo một policy duy nhất; password hash dùng BCrypt.
- Toàn bộ phiên/token cũ bị vô hiệu sau reset.
- Integration tests xanh cho happy path và các nhánh bảo mật nêu trên.
