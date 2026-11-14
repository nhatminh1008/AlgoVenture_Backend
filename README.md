# AlgoVenture Backend

Backend Spring Boot độc lập cho Admin, Instructor, Learner và Game. Java 21, Maven, Spring MVC, Spring Security, Spring Data JPA/Hibernate, Flyway và PostgreSQL.

## Chạy bằng nút Run trong IDE — không cần terminal

1. Mở **thư mục AlgoVenture_Backend** bằng IntelliJ IDEA (Open → chọn `pom.xml` → Open as Project).
2. Chọn Project SDK **JDK 21** và chờ Maven tải dependencies.
3. Vào **Run → Edit Configurations**, chọn `AlgoVentureApplication`; nếu chưa có, bấm **+ → Application**, đặt main class `edu.algoventure.AlgoVentureApplication`, module `algoventure-api` và Working directory `$PROJECT_DIR$`.
4. Bỏ chọn **Store as project file** để lưu cấu hình riêng trong IntelliJ. Trong **Environment variables**, đặt `DB_URL=jdbc:postgresql://127.0.0.1:55433/algoventure`, `DB_USER=algoventure` và `DB_PASSWORD` bằng mật khẩu PostgreSQL của tài khoản này.
5. Bấm **Apply → Run**. Dừng bằng nút Stop trong IDE. Không chạy backend cũ cùng lúc ở cổng 8081.

VS Code cũng có cấu hình **Run AlgoVentureApplication** trong Run and Debug.

Trên máy hiện tại, cấu hình Run dùng biến môi trường để kết nối database AlgoVenture cũ ở **127.0.0.1:55433/algoventure**; không cần tạo file `.env` hoặc `.runtime/application-local.properties`. Dịch vụ PostgreSQL ở cổng 5432 là một cluster khác. Cấu hình riêng của IntelliJ nằm trong `.idea/workspace.xml`, được loại khỏi Git. Tài khoản, lớp và lịch sử dùng database hiện có. Source code không phụ thuộc thư mục AdminUI.

Cấu hình Run trên máy hiện tại bật `APP_LOCAL_POSTGRES_ENABLED=true`, `APP_LOCAL_POSTGRES_PG_CTL` trỏ tới `pg_ctl.exe` và `APP_LOCAL_POSTGRES_DATA_DIRECTORY` trỏ tới cluster AlgoVenture đã khởi tạo. Khi bấm Run, backend tự bật cluster này nếu cổng chưa lắng nghe; không khởi tạo lại database. Khi deploy hoặc kết nối database bên ngoài, quản lý PostgreSQL bằng dịch vụ hạ tầng.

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

Service báo lỗi qua `ApplicationException`, `ResourceNotFoundException` hoặc `AccountStatusException`. `GlobalExceptionHandler` chuyển lỗi nghiệp vụ thành HTTP status và `ApiErrorResponse` tại biên REST. Game xác thực bằng JWT và tạo hồ sơ learner ở lần gọi API game đầu tiên.

## Kết nối Admin UI và Game

Backend vẫn lắng nghe `127.0.0.1:8081`. Proxy `/api` trong Admin UI và Game hiện có vẫn sử dụng cổng này, nên không cần đổi frontend. Dự án AdminUI cũ được giữ nguyên để đối chiếu; từ nay dùng backend trong dự án này và tránh khởi động hai bản cùng cổng.

- Admin/Instructor lấy CSRF từ `GET /api/auth/csrf`, đăng nhập qua `POST /api/auth/login`, rồi gửi cookie `JSESSIONID` và CSRF cho thao tác ghi. Lấy lại CSRF sau đăng nhập.
- Unity/Learner gọi `POST /api/game/auth/login` rồi gửi `Authorization: Bearer <token>` cho `/api/game/**` và `/api/learner/**`. Có thể xác nhận kết nối bằng `GET /api/game/me/state`.
- Swagger mô tả cả hai payload của `PUT /api/game/me/learning-attempts/{attemptId}`. Bubble Sort dùng URL gốc, gameplay dùng `?format=gameplay-v1`.

AI service là dịch vụ tùy chọn bên ngoài, không được chuyển vào dự án Java này. Cấu hình `AI_SERVICE_URL` nếu sử dụng; khi không cấu hình, API trả trạng thái mô hình chưa sẵn sàng như trước.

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

## Tương thích migration cũ

Khi khởi động, Backend nhận diện checksum V1 `-194258262` từ commit `8f0f539` và tự đồng bộ dòng lịch sử đó với checksum chuẩn `1969684267`. Hai bản V1 chỉ khác ràng buộc trạng thái ban đầu, được V11 tạo lại. Các bước validate và migrate của Flyway vẫn chạy bình thường sau khi đồng bộ. Database có checksum V1 khác cần được đối chiếu riêng.

Nhánh AdminUI cũ dùng `V11__password_reset_tokens.sql` (checksum `750047140`), trong khi backend này dùng V11 để bổ sung trạng thái `Deactive`. Với đúng lịch sử và cấu trúc bảng cũ đó, backend thực hiện một transaction: lưu bản ghi V11 gốc vào `legacy_v11_flyway_history`, giữ nguyên các token cũ trong `legacy_password_reset_tokens_v11`, chạy SQL V11 hiện tại rồi cập nhật lịch sử tương ứng. Sau đó Flyway tiếp tục các migration còn thiếu, gồm bảng token mới ở V21. Token đặt lại mật khẩu của bản cũ chỉ được lưu để đối chiếu; người dùng cần yêu cầu liên kết mới. Checksum, script hoặc cấu trúc không khớp sẽ bị từ chối, và lỗi giữa chừng sẽ rollback bước chuyển đổi.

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
