# AlgoVenture Backend

Backend Spring Boot độc lập cho Admin, Instructor và Game. Java 21, Maven, Spring MVC, Spring Security, JDBC, Flyway và PostgreSQL.

## Chạy bằng nút Run trong IDE — không cần terminal

1. Mở **thư mục AlgoVenture_Backend** bằng IntelliJ IDEA (Open → chọn `pom.xml` → Open as Project).
2. Chọn Project SDK **JDK 21** và chờ Maven tải dependencies.
3. Mở `src/main/java/edu/algoventure/AlgoVentureApplication.java`.
4. Bấm nút tam giác cạnh `main()` → **Run AlgoVentureApplication**. Có thể chọn cấu hình Run `AlgoVentureApplication` đã kèm trong `.run/`.
5. Dừng bằng nút Stop trong IDE. Không chạy backend cũ cùng lúc ở cổng 8081.

VS Code cũng có cấu hình **Run AlgoVentureApplication** trong Run and Debug.

Trên máy hiện tại, file `.runtime/application-local.properties` đã được chuẩn bị để kết nối **database PostgreSQL hiện có ở 127.0.0.1:55432/algoventure**. Không tạo bản sao dữ liệu; tài khoản, lớp và lịch sử vẫn dùng database hiện có. File này chứa thông tin kết nối, đã được loại khỏi Git. Source code không phụ thuộc thư mục AdminUI.

Trên máy hiện tại, cấu hình local cũng cho phép main tự khởi động PostgreSQL đã được khởi tạo nếu database đang dừng. Vì vậy chỉ cần bấm Run Application, không phải mở terminal để chạy backend hoặc database. Tiện ích này chỉ chạy khi `app.local-postgres.enabled=true` và chỉ hỗ trợ PostgreSQL loopback đã tồn tại; không khởi tạo, xóa hoặc đặt lại dữ liệu. Khi deploy hoặc kết nối database bên ngoài, bỏ các thuộc tính `app.local-postgres.*` và quản lý PostgreSQL bằng dịch vụ hạ tầng.

- Health: http://127.0.0.1:8081/api/health
- Swagger: http://127.0.0.1:8081/swagger-ui/index.html
- OpenAPI: http://127.0.0.1:8081/v3/api-docs

## Cấu trúc MVC

```text
src/main/java/edu/algoventure/
├── AlgoVentureApplication.java   # Spring Boot entry point: main()
├── controller/                  # HTTP routes, request validation, response status
├── service/                     # Business rules, authorization scope, transactions
├── repository/                  # Parameterized SQL and JDBC persistence
├── model/                       # Account, catalog, versioned Bubble Sort domain
├── dto/                         # Request/response records and validation constraints
├── config/                      # Spring Security filter chains and OpenAPI
├── security/                    # UserDetailsService and revocable learner sessions
├── exception/                   # Domain API exceptions and global HTTP error handling
├── integration/                 # Optional external AI HTTP client
└── bootstrap/                   # Catalog initialization and optional account seed
```

Luồng xử lý: **Controller → Service → Repository → PostgreSQL**.

Đây là REST MVC: Admin UI và Game là phần giao diện (View), backend trả JSON qua Jackson. Không thêm JSP/Thymeleaf hoặc đổi các route API hiện có. Controller không chứa SQL và không truy cập repository. Service giữ transaction và quy tắc nghiệp vụ. Repository chỉ giữ SQL; không phụ thuộc controller hoặc service. DTO được tách khỏi controller. Spring Security session/cookie/CSRF cho portal và Bearer session cho Game được giữ nguyên.

Migration V1–V10 và các kiểm thử nghiệp vụ được giữ lại. API tham khảo tại `INTEGRATION.md` và Swagger.

## Kết nối Admin UI và Game

Backend vẫn lắng nghe `127.0.0.1:8081`. Proxy `/api` trong Admin UI và Game hiện có vẫn sử dụng cổng này, nên không cần đổi frontend. Dự án AdminUI cũ được giữ nguyên để đối chiếu; từ nay dùng backend trong dự án này và tránh khởi động hai bản cùng cổng.

AI service là dịch vụ tùy chọn bên ngoài, không được chuyển vào dự án Java này. Cấu hình `AI_SERVICE_URL` nếu sử dụng; khi không cấu hình, API trả trạng thái mô hình chưa sẵn sàng như trước.

## Cấu hình máy khác hoặc triển khai

Dùng PostgreSQL riêng và cung cấp `DB_URL`, `DB_USER`, `DB_PASSWORD` trong Environment variables của cấu hình Run trong IDE. Tham khảo `.env.example`; Spring không tự đọc `.env`. Không commit file `.runtime/application-local.properties` hoặc mật khẩu thật. Có thể tạo file local này thủ công thay cho biến môi trường.

Seed tài khoản mặc định tắt. Khi bootstrap database mới, đặt `SEED_ENABLED=true`, `SEED_ADMIN_PASSWORD` và `SEED_INSTRUCTOR_PASSWORD` (ít nhất 10 ký tự), rồi tắt seed sau lần chạy đầu tiên. Dữ liệu tài khoản cũ không bị đổi mật khẩu.

Các script PowerShell trong `scripts/` chỉ là tiện ích tùy chọn cho khởi tạo database portable. Khi chạy với database độc lập mới, script mặc định dùng **55433** để không đụng database hiện có **55432**. `-PrepareOnly` chỉ chuẩn bị DB và file cấu hình, sau đó có thể bấm Run main. Nếu dùng `-DatabaseRuntimeDirectory`, cần truyền đúng thư mục runtime và `-DatabasePort` tương ứng; không dùng hai cổng cho cùng một PostgreSQL data directory.

## Kiểm thử

Có thể chạy test trong IDE bằng Maven → Lifecycle → test, hoặc Run từng integration test. Mặc định test dùng H2 trong bộ nhớ, độc lập với database đang sử dụng. Để kiểm thử PostgreSQL, cung cấp `TEST_DB_URL`, `TEST_DB_USER`, `TEST_DB_PASSWORD`, `TEST_DB_DRIVER=org.postgresql.Driver` trỏ tới một database test riêng.

Các lệnh tương đương (tùy chọn):

```powershell
.\mvnw.cmd test
.\mvnw.cmd package
.\mvnw.cmd spring-boot:run
```
