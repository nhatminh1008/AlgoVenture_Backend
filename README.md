# AlgoVenture Backend

Backend Spring Boot độc lập cho Admin, Instructor, Learner và Game. Java 21, Maven, Spring MVC, Spring Security, Spring Data JPA/Hibernate, Flyway và PostgreSQL.

## Chạy bằng nút Run trong IDE — không cần terminal

1. Mở **thư mục AlgoVenture_Backend** bằng IntelliJ IDEA (Open → chọn `pom.xml` → Open as Project).
2. Chọn Project SDK **JDK 21** và chờ Maven tải dependencies.
3. Mở `src/main/java/edu/algoventure/AlgoVentureApplication.java`.
4. Bấm nút tam giác cạnh `main()` → **Run AlgoVentureApplication**. Có thể chọn cấu hình Run `AlgoVentureApplication` đã kèm trong `.run/`.
5. Dừng bằng nút Stop trong IDE. Không chạy backend cũ cùng lúc ở cổng 8081.

VS Code cũng có cấu hình **Run AlgoVentureApplication** trong Run and Debug.

File `.runtime/application-local.properties` giữ cấu hình database riêng của máy và được loại khỏi Git. Môi trường phát triển hiện tại dùng database portable **127.0.0.1:55433/algoventure**. Server PostgreSQL khác ở cổng 5432 không phải database của backend này. Source code không phụ thuộc thư mục AdminUI.

Cấu hình portable có thể tự khởi động PostgreSQL cùng backend bằng `app.local-postgres.enabled=true`, đường dẫn `pg-ctl` và thư mục dữ liệu đã khởi tạo. Khi deploy hoặc kết nối database bên ngoài, tắt tùy chọn này và quản lý PostgreSQL bằng dịch vụ hạ tầng.

- Health: http://127.0.0.1:8081/api/health
- Swagger: http://127.0.0.1:8081/swagger-ui/index.html
- OpenAPI: http://127.0.0.1:8081/v3/api-docs

## Cấu trúc MVC

```text
src/main/java/edu/algoventure/
├── AlgoVentureApplication.java   # Spring Boot entry point: main()
├── controller/                  # HTTP routes, request validation, response status
├── service/                     # Service interfaces and implementations in service/impl/
├── repository/                  # Spring Data JPA interfaces and projections
├── model/                       # Hibernate entities and attribute converters
├── dto/request/                 # HTTP input and validation
├── dto/response/                # JSON output and OpenAPI schemas
├── enums/                       # Domain values and stable JSON representations
├── domain/                      # Game rules and replay logic
├── config/                      # Spring Security filter chains and OpenAPI
├── security/                    # UserDetailsService and JWT support
├── exception/                   # Domain API exceptions and global HTTP error handling
├── integration/                 # Optional external AI HTTP client
└── bootstrap/                   # Catalog initialization and optional account seed
```

Luồng xử lý đi từ Controller qua Service và Spring Data JPA đến PostgreSQL. Service quản lý nghiệp vụ và transaction. Hibernate ánh xạ entity với schema do Flyway quản lý. Jackson dùng DTO để đọc và trả JSON.

`model/converter` chứa các JPA `AttributeConverter`. Chẳng hạn, Hibernate ghi `UserStatus.DEACTIVATED` thành `SMALLINT 3` và đọc `3` về cùng enum. Jackson vẫn trả `"Deactive"` theo hợp đồng API. Các converter dùng mã lưu trữ cố định nên thứ tự khai báo enum có thể thay đổi an toàn.

Service báo lỗi qua `ApplicationException`, `ResourceNotFoundException` hoặc `AccountStatusException`. `GlobalExceptionHandler` chuyển lỗi nghiệp vụ thành HTTP status và `ApiErrorResponse` tại biên REST. Game xác thực bằng JWT và khởi tạo các trường hồ sơ game trong `app_users` ở lần gọi API game đầu tiên.

## Database V28

Schema hiện hành của mã nguồn có **26 bảng nghiệp vụ**, cộng `flyway_schema_history` do Flyway quản lý. [DATABASE.md](DATABASE.md) liệt kê đầy đủ các bảng, ánh xạ dữ liệu trước/sau V28 và điều kiện truy vấn để giữ đúng phạm vi hoàn thành.

V28 gộp hồ sơ game vào `app_users`, đề Bubble vào `game_challenges`, biên nhận/lịch sử thực hành vào `accepted_attempts`, và kết quả hoàn thành vào `completion_records`. `assignment_lessons` trở thành nguồn duy nhất của danh sách/cấu hình bài giao; API `lessonIds`/`lessonConfigs` giữ nguyên. Log của cả 34 bài vẫn ở `learning_attempts` và `learning_interactions`; phản hồi AI ở `adaptive_recommendations`. Các migration xác thực giữ nguyên: V24 tạo `email_registrations` và `email_registration_rate_limits`, V25 tạo `password_reset_otps` và thêm `password_reset_tokens.otp_grant`, V27 tạo `password_reset_rate_limits`.

Tên tài khoản và tên game vẫn tách riêng; ID game, ảnh, lịch sử và các thời điểm gốc được giữ. Auth/danh sách tài khoản không tải ảnh avatar. Những bảng tương thích cũ chỉ được bỏ sau khi V28 kiểm tra dữ liệu tương đương hoặc rỗng. Sao lưu và chạy thử trên database phục hồi riêng trước khi nâng database đang sử dụng; không chạy backend cũ với schema V28.

Database đã chạy bản hợp nhất mang số V24 cũ được nhận diện bằng đúng script và checksum đã biết. Khi khởi động, backend chuyển riêng bản ghi lịch sử đó sang V28, giữ nguyên dữ liệu đã hợp nhất rồi áp dụng các migration xác thực còn thiếu. Lịch sử không khớp phải được đối chiếu riêng; cơ chế này không bỏ qua validate và không chạy `flyway repair` tổng quát.

## Kết nối Admin UI và Game

Backend vẫn lắng nghe `127.0.0.1:8081`. Proxy `/api` trong Admin UI và Game hiện có vẫn sử dụng cổng này, nên không cần đổi frontend. Dự án AdminUI cũ được giữ nguyên để đối chiếu; từ nay dùng backend trong dự án này và tránh khởi động hai bản cùng cổng.

- Admin/Instructor lấy CSRF từ `GET /api/auth/csrf`, đăng nhập qua `POST /api/auth/login`, rồi gửi cookie `JSESSIONID` và CSRF cho thao tác ghi. Lấy lại CSRF sau đăng nhập.
- Unity/Learner gọi `POST /api/game/auth/login` rồi gửi `Authorization: Bearer <token>` cho `/api/game/**` và `/api/learner/**`. Có thể xác nhận kết nối bằng `GET /api/game/me/state`.
- Swagger mô tả cả hai payload của `PUT /api/game/me/learning-attempts/{attemptId}`. Bubble Sort dùng URL gốc, gameplay dùng `?format=gameplay-v1`.

AI service là dịch vụ tùy chọn bên ngoài, không được chuyển vào dự án Java này. Cấu hình `AI_SERVICE_URL` nếu sử dụng; khi không cấu hình, API trả trạng thái mô hình chưa sẵn sàng như trước.

Nhật ký của 33 bài ngoài Bubble dùng `gameplay-v1`: `inputSnapshot` lưu trạng thái đầu, `serverChallengeId` liên kết đề server khi có, còn `events` giữ thao tác, đúng/sai phía client, hoàn tác, chuyển màn và vòng đời lượt chơi. Mỗi lần PUT gửi toàn bộ chuỗi tích lũy; backend chỉ nối phần mới và từ chối sửa sự kiện đã nhận. Log nằm trong `learning_attempts` và `learning_interactions`, không cần thêm bảng.

Backend tự phát lại quy tắc để chấm thao tác; `clientOutcome` chỉ là phản hồi của game. `serverVerified` xác nhận việc chấm, còn `inputVerified` và `inputProvenance` phân biệt đề server với trạng thái do client cung cấp. Chỉ lần trả lời đầu tiên tại một trạng thái được dùng làm observation. Log chưa đủ trạng thái vẫn được lưu nhưng không được coi là nhãn huấn luyện hợp lệ. Ghi log không tự cấp hoàn thành bài học.

`GET /api/game/me/learning-attempts/{attemptId}/observations` trả đầu vào học máy, không chạy mô hình. Các API practice nhận thêm `lessonId` (mặc định `bubble`); 33 bài còn lại dùng contract `game-state-v1` / `next_action`. Candidate `review_state` là trạng thái đã chơi để đánh giá lại, chưa phải bài luyện mới có thể khởi chạy. Dịch vụ AI cần model và vocabulary phù hợp từng contract; thu được log không đồng nghĩa model đã được huấn luyện hoặc kiểm định. Model giả lập chỉ được chấp nhận trong môi trường kiểm thử có `app.ai.allow-test-artifacts=true`; mặc định backend chặn kết quả này.

## Cấu hình máy khác hoặc triển khai

Dùng PostgreSQL riêng và cung cấp `DB_URL`, `DB_USER`, `DB_PASSWORD` trong Environment variables của cấu hình Run trong IDE. Tham khảo `.env.example`; Spring không tự đọc `.env`. Không commit file `.runtime/application-local.properties` hoặc mật khẩu thật. Có thể tạo file local này thủ công thay cho biến môi trường.

Seed tài khoản mặc định tắt. Khi bootstrap database mới, đặt `SEED_ENABLED=true`, `SEED_ADMIN_PASSWORD` và `SEED_INSTRUCTOR_PASSWORD` (ít nhất 10 ký tự), rồi tắt seed sau lần chạy đầu tiên. Dữ liệu tài khoản cũ không bị đổi mật khẩu.

Các script PowerShell trong `scripts/` là tiện ích tùy chọn để khởi tạo database portable. Database portable mới mặc định dùng cổng **55433**. `-PrepareOnly` chuẩn bị DB và file cấu hình để chạy main từ IDE. Nếu dùng `-DatabaseRuntimeDirectory`, truyền đúng thư mục runtime và `-DatabasePort` của cluster tương ứng.

## Quên mật khẩu qua SMTP

Đặt `SMTP_HOST`, `SMTP_PORT`, `SMTP_USERNAME`, `SMTP_PASSWORD`, `MAIL_FROM` và `PUBLIC_WEB_URL` trong môi trường của backend. `PUBLIC_WEB_URL` là URL HTTPS của Web Game, ví dụ `https://game.example.com/`. HTTP chỉ được chấp nhận với địa chỉ loopback để phát triển. Web Game cần truy cập `/api` qua proxy cùng origin để cookie CSRF được gửi cùng yêu cầu. SMTP mặc định dùng xác thực và STARTTLS bắt buộc trên cổng 587. Khi `SMTP_HOST` trống, backend vẫn khởi động và yêu cầu đặt lại trả thông báo chung.

- `GET /api/auth/csrf` trả tên header và token CSRF. Gửi header đó và cookie CSRF khi gọi hai API POST.
- `POST /api/auth/password-reset-requests` nhận `{"email":"user@example.com"}` và trả `202` với cùng thông báo cho mọi email hợp lệ.
- `POST /api/auth/password-resets` nhận `{"token":"…","newPassword":"…"}` và trả `204` sau khi đổi mật khẩu thành công.

Flyway V21 tạo bảng lưu hash token. Token mặc định hết hạn sau 30 phút và dùng một lần. Mỗi tài khoản đang hoạt động có tối đa 5 lượt phát hành trong 30 phút. Link mới thay thế link cũ. Đổi mật khẩu thành công thu hồi phiên portal và JWT cũ. Gửi email chạy sau khi DB commit trong hàng đợi của backend. Nếu gửi lỗi, người dùng có thể yêu cầu link mới trong giới hạn lượt.

## Đăng ký Learner và xác thực email

Các API dưới đây dùng cookie CSRF và header từ `GET /api/auth/csrf`. Đặt SMTP như phần trên, `REGISTRATION_OTP_SECRET` là khóa ngẫu nhiên Base64 từ ít nhất 32 byte, và `REGISTRATION_VERIFICATION_URL` là URL của màn hình xác thực. URL dùng HTTPS hoặc HTTP loopback khi phát triển. Backend đính kèm `#registrationId=…&token=…` vào link. Đặt URL trỏ tới màn hình /verify-email của ADMIN_UI, kể cả khi người dùng đăng ký từ Unity.

| API | Request | Kết quả |
| --- | --- | --- |
| `POST /api/auth/registrations` | `{email}` | `202` với `registrationId`, `maskedEmail`, `expiresAt` và `resendAfterSeconds` |
| `POST /api/auth/registrations/{id}/resend` | Không cần body | `202` với thông tin mã mới. Mã và link trước đó hết hiệu lực |
| `POST /api/auth/registrations/verify` | `{registrationId, otp, fullName, password}` hoặc dùng `token` thay `otp` | `201` với `userId` và `role: "learner"` |

Người dùng đặt họ tên và mật khẩu ở bước xác thực để người chỉ biết địa chỉ email không thể đặt sẵn thông tin đăng nhập. OTP và link có hạn 15 phút, tối đa 5 lần thử sai mỗi mã và chờ 60 giây giữa hai lần gửi. Tài khoản được tạo sau khi xác thực và có thể đăng nhập qua Game. API trả `409` nếu email đã thuộc một tài khoản, `429` khi vượt giới hạn gửi, và `503` khi chưa cấu hình xác thực.

Khi chưa đặt khóa OTP, `/api/game/auth/register` vẫn phục vụ Unity và Web Game hiện tại. Khi đặt khóa OTP, API đăng ký cũ mặc định bị khóa để yêu cầu xác thực email. Chỉ bật khóa khi đã có màn hình nhận link và client mới sẵn sàng. Có thể cấu hình `LEGACY_GAME_REGISTRATION_ENABLED=false` để khóa rõ ràng hoặc `true` để giữ tương thích trong thời gian chuyển tiếp. Tài khoản đã có tiếp tục dùng API đăng nhập hiện tại.

## Tương thích migration V1

Khi khởi động, Backend nhận diện checksum V1 `-194258262` từ commit `8f0f539` và tự đồng bộ dòng lịch sử đó với checksum chuẩn `1969684267`. Hai bản V1 chỉ khác ràng buộc trạng thái ban đầu, được V11 tạo lại. Các bước validate và migrate của Flyway vẫn chạy bình thường sau khi đồng bộ. Database có checksum V1 khác cần được đối chiếu riêng.

Giữ các migration đã phát hành để cài database mới và nâng cấp từ những phiên bản cũ.

## Kiểm thử

GitHub Actions chạy `mvn verify` với JDK 21 và PostgreSQL 18 trên push và pull request. Flyway khởi tạo schema trên database test của từng job.

Để chạy local, đặt `TEST_DB_URL`, `TEST_DB_USER` và `TEST_DB_PASSWORD` trỏ tới database PostgreSQL test riêng.

Các lệnh tương đương (tùy chọn):

```powershell
.\mvnw.cmd test
.\mvnw.cmd -DskipTests package
.\mvnw.cmd spring-boot:run
```
