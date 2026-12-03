# AlgoVenture Backend

Backend Spring Boot độc lập cho Admin, Instructor, Learner và Game. Java 21, Maven, Spring MVC, Spring Security, Spring Data JPA/Hibernate, Flyway và PostgreSQL.

## Cấu hình chung cho Backend, Portal và Unity

Đặt ba repo cùng cấp. Sao chép [`.env.example`](.env.example) thành `.env` ở thư mục gốc **AlgoVenture_Backend**. Dùng UTF-8, mỗi dòng một `KEY=value` không có dấu nháy, và đặt chú thích trên dòng riêng. Backend đọc file khi chạy từ thư mục repo, kể cả khi bấm Run trong IDE. Profile `test` dùng cấu hình kiểm thử riêng.

- `PORT` đặt cổng Backend. Portal và Unity kết nối tới cổng đó qua loopback. Đặt `BACKEND_URL` nếu Backend chạy ở địa chỉ khác.
- `PORTAL_PORT` và `PORTAL_HOST` đặt địa chỉ Vite lắng nghe. `PORTAL_URL` đặt địa chỉ công khai dùng trong callback Google và email. `GOOGLE_PORTAL_REDIRECT_URI`, `PUBLIC_WEB_URL` và `REGISTRATION_VERIFICATION_URL` cho phép đặt từng liên kết riêng khi cần.
- `DB_*`, `AI_SERVICE_URL`, `SMTP_*`, khóa OTP và thông tin Google OAuth đều được cấu hình trong cùng file. Git bỏ qua `.env`. Portal giữ các yêu cầu `/api` cùng origin và Unity chỉ đưa URL Backend vào bản build.

Khởi động lại ứng dụng liên quan sau khi sửa cấu hình. Với database đã có, chuyển giá trị từ cấu hình local cũ sang các biến tương ứng và bỏ các khai báo trùng trong file cũ. Có thể giữ đường dẫn PostgreSQL của máy trong `.runtime/application-local.properties` để Backend tự bật PostgreSQL local. Khi chuyển sang PostgreSQL do bạn quản lý, đặt `LOCAL_POSTGRES_ENABLED=false`.

## Chạy API local với database Neon hiện có

Từ thư mục `AlgoVenture_Backend`, dùng file `.env` hiện có. Trên máy mới, sao chép `.env.example` thành `.env`, điền `DB_URL` dạng JDBC của đúng database/nhánh Neon với `sslmode=require`, cùng `DB_USER` và `DB_PASSWORD`. Đặt `LOCAL_POSTGRES_ENABLED=false`, `SEED_ENABLED=false` và `COOKIE_SECURE=false`. Backend kết nối trực tiếp tới Neon qua TLS.

```powershell
powershell -NoProfile -ExecutionPolicy Bypass -File .\scripts\start-backend.ps1 -Background
```

Để dùng Neon, chạy lệnh trên với các giá trị mặc định. Các tùy chọn `-PrepareOnly`, `-DatabasePort` và `-DatabaseRuntimeDirectory` dành cho PostgreSQL portable. Nếu chuyển từ phiên bản cũ đã ghi cứng thông tin PostgreSQL trong `.runtime/application-local.properties`, thêm các dòng dưới vào `.env` để cấu hình Neon được ưu tiên trong cả IDE và terminal.

```properties
spring.datasource.url=${DB_URL}
spring.datasource.username=${DB_USER}
spring.datasource.password=${DB_PASSWORD}
app.local-postgres.enabled=${LOCAL_POSTGRES_ENABLED:false}
```

API health ở `http://127.0.0.1:8081/api/health`. Portal ở `http://127.0.0.1:5174` và Unity WebGL ở `http://localhost:5175` chuyển tiếp `/api` đến cùng backend. Backend áp dụng các migration Flyway còn thiếu khi khởi động.

## Máy mới: mở project và bấm Run

Trên Windows, **clone repo, mở project bằng JDK 21 rồi Run `AlgoVentureApplication`**. Lần chạy đầu tự tạo cấu hình local, database và mật khẩu riêng của máy, sau đó khởi động API trong cùng lần Run. Repo chứa mã nguồn và migration; dữ liệu, mật khẩu và `.runtime` được tạo tại máy đang chạy. Không cần sao chép cấu hình từ máy người khác hoặc clone AdminUI để chạy API.

Yêu cầu:

- **JDK 21 đầy đủ**, gồm `java` và `javac`. Chọn JDK 21 trong IDE; nếu chạy từ terminal, đặt `JAVA_HOME` tới thư mục JDK 21 hoặc đưa `java`/`javac` vào `PATH`.
- **PostgreSQL 18**. Với cách Windows bên dưới, cần bộ công cụ `initdb`, `pg_ctl`, `psql`, `createdb` từ bộ cài PostgreSQL; không cần dùng database mặc định của bộ cài.
- Git và Internet trong lần tải dependency đầu tiên. Maven Wrapper đã có trong repo; không cần cài Maven riêng.

### Cách 1 — Windows, bấm Run trong IDE

1. Cài JDK 21 và PostgreSQL 18 với bộ công cụ ở trên, rồi clone repo. Backend sử dụng các công cụ đã cài trên máy; không tự cài JDK/PostgreSQL.
2. Mở project trong một trong hai IDE:
   - **IntelliJ IDEA:** Open `pom.xml` → Open as Project; chọn Project SDK và Maven Runner **JDK 21**, chờ Maven đồng bộ; Run `AlgoVentureApplication.main()`. Đặt working directory của cấu hình Run ở thư mục repo.
   - **VS Code:** cài Extension Pack for Java, chọn JDK 21, mở thư mục repo và chọn **Run AlgoVentureApplication** trong Run and Debug.
3. Chờ thông báo Backend đã khởi động, rồi mở [API health](http://127.0.0.1:8081/api/health).

Lần Run đầu tìm PostgreSQL trên máy, tạo database `algoventure` trong cluster riêng `.runtime/postgres`, sinh mật khẩu và ghi `.runtime/application-local.properties`. Bootstrap dùng cổng PostgreSQL `55433`; nếu cổng đó bận khi tạo runtime mới, nó chọn cổng trống tiếp theo và lưu lại để các lần sau dùng đúng database. Flyway tạo bảng và seed tạo tài khoản Portal, rồi API chạy tại `127.0.0.1:8081`. Các lần Run sau giữ nguyên cấu hình/mật khẩu/dữ liệu và bật lại PostgreSQL local nếu đang dừng.

Nếu PostgreSQL ở vị trí tùy chỉnh, đặt `POSTGRES_BIN` tới thư mục `bin` của bộ cài trong **Environment variables của Run Configuration**, rồi Run lại. Backend dùng chính JDK của IDE cho bước chuẩn bị. Working directory phải là thư mục gốc `AlgoVenture_Backend`.

Bootstrap tự động chỉ áp dụng cho source checkout trên Windows, với profile mặc định, `dev` hoặc `local`, khi chưa có cấu hình local/database riêng. Cấu hình datasource, config import/location do người chạy cung cấp được giữ nguyên. Muốn tự quản lý database, dùng Cách 2 hoặc tắt bootstrap bằng `app.dev-bootstrap.enabled=false` (biến môi trường `APP_DEV_BOOTSTRAP_ENABLED=false`).

**Chạy bằng terminal (tùy chọn):** mở PowerShell tại thư mục gốc repo và dùng lệnh dưới đây. Script tự chuẩn bị database, build bằng Maven Wrapper rồi giữ Backend ở terminal hiện tại; dừng bằng `Ctrl+C`.

```powershell
powershell -NoProfile -ExecutionPolicy Bypass -File .\scripts\start-backend.ps1
```

Để chạy ngầm, thêm `-Background`. Script chờ `/api/health` trả về `UP`, ghi PID và đường dẫn log vào `.runtime/backend-background.json`, và giữ lại Backend đang chạy khỏe từ cùng JAR nếu gọi lại.

Không chạy IDE và terminal Backend cùng lúc trên cổng 8081. `-SkipBuild` chỉ dùng khi đã có JAR được build từ source hiện tại.

Sau khi pull bản có migration được đổi tên, dừng Backend và chạy `.\mvnw.cmd clean` rồi **Build → Rebuild Project** trong IntelliJ trước khi Run. Script chạy terminal tự `clean package` để SQL cũ trong `target/classes` không còn nằm trong JAR mới.

Khi nâng cấp database từ bản đã cài Google OAuth ở V30/V31, hãy sao lưu database trước lần khởi động đầu tiên. Backend tự nhận diện đúng hai migration Google cũ theo tên và checksum rồi chuyển lịch sử sang V32/V33. Flyway tiếp tục chạy các migration lớp học còn thiếu và vẫn báo lỗi nếu gặp checksum chưa được nhận diện.

**Tài khoản portal ban đầu:** `admin@algoventure.edu` và `instructor@algoventure.edu`. Mật khẩu được sinh riêng trong `.runtime/dev-secrets.json`, tương ứng khóa `adminPassword` và `instructorPassword`; mở file trên máy của bạn để xem. `databasePassword` là mật khẩu PostgreSQL, không phải mật khẩu đăng nhập portal. Seed không đổi mật khẩu tài khoản đã tồn tại. Sau lần khởi tạo đầu, có thể đặt `app.seed.enabled=false` trong file cấu hình local.

Dừng Backend bằng nút Stop trong IDE hoặc `Ctrl+C` ở terminal. Khi muốn dừng cả PostgreSQL local:

```powershell
powershell -NoProfile -ExecutionPolicy Bypass -File .\scripts\stop-dev-database.ps1
```

Script chỉ dừng cluster của repo. Dữ liệu vẫn giữ trong `.runtime/postgres`.

**Chuẩn bị thủ công (tùy chọn):** lệnh `powershell -NoProfile -ExecutionPolicy Bypass -File .\scripts\start-backend.ps1 -PrepareOnly` vẫn dùng được khi muốn chuẩn bị database mà chưa chạy API. Với script, có thể chọn cổng trống bằng `-DatabasePort 55434`; cổng đã chọn được lưu cho các lần chạy sau. Khi dùng `-DatabaseRuntimeDirectory`, cấu hình nằm trong thư mục runtime được chọn; muốn chạy IDE với thư mục tùy chỉnh, đặt `SPRING_CONFIG_IMPORT=optional:file:/duong/dan/application-local.properties` trong Run Configuration. Script không ghi đè cấu hình local đã có.

### Cách 2 — PostgreSQL có sẵn, dùng được trên Windows/macOS/Linux

1. Cài JDK 21, khởi động PostgreSQL 18 và kết nối bằng tài khoản quản trị PostgreSQL qua `psql` hoặc pgAdmin. Tạo role và database riêng; thay mật khẩu ví dụ bằng mật khẩu bạn chọn:

```sql
CREATE ROLE algoventure LOGIN PASSWORD 'choose-your-own-database-password';
CREATE DATABASE algoventure OWNER algoventure;
```

2. Từ thư mục repo, sao chép file mẫu:

```powershell
# Windows PowerShell
Copy-Item .env.example .env
```

```sh
# macOS / Linux
cp .env.example .env
```

3. Điền `DB_URL`, `DB_USER` và `DB_PASSWORD` trong `.env`. Nếu cần tạo tài khoản Admin/Instructor ban đầu, đặt `SEED_ENABLED=true` và điền hai mật khẩu seed (ít nhất 10 ký tự).
4. Chạy `AlgoVentureApplication.main()` trong IDE với JDK 21, hoặc dùng Maven Wrapper từ thư mục repo:

```powershell
# Windows
.\mvnw.cmd spring-boot:run
```

```sh
# macOS / Linux
./mvnw spring-boot:run
```

Flyway tự tạo các bảng. Backend cũng nhận các cấu hình này qua biến môi trường của tiến trình khi triển khai.

### Kiểm tra sau khi chạy

- Health: http://127.0.0.1:8081/api/health
- Swagger: http://127.0.0.1:8081/swagger-ui/index.html
- OpenAPI: http://127.0.0.1:8081/v3/api-docs

Khi ứng dụng sẵn sàng nhận yêu cầu, `/api/health` trả HTTP 200 và `UP`. Trong lúc hoàn tất khởi tạo hoặc dừng phục vụ, endpoint trả HTTP 503 và `OUT_OF_SERVICE`. Database mới có danh mục bài học, cấu hình mặc định và tài khoản seed nếu đã bật. Các mục SMTP và AI bên dưới hướng dẫn bật gửi email hoặc đề xuất AI. Đăng ký email và đặt lại mật khẩu bằng OTP cần cấu hình SMTP và khóa OTP.

### Lỗi thiết lập thường gặp

| Lỗi | Cách xử lý |
| --- | --- |
| `JAVA_HOME`, `release version 21 not supported`, không có `javac` | Cài JDK 21 đầy đủ; kiểm tra JDK của terminal, Project SDK và Maven Runner trong IDE |
| Không tìm thấy `initdb`/`pg_ctl`/`psql` | Cài công cụ PostgreSQL 18 hoặc đặt `POSTGRES_BIN` tới thư mục `bin` của bộ cài trong Run Configuration rồi Run lại |
| Không tìm thấy `DB_PASSWORD` / không kết nối được database | Trên Windows, chọn đúng JDK 21 và working directory ở thư mục gốc repo; xem log bootstrap. Nếu đã cung cấp datasource/profile/config riêng, kiểm tra cấu hình đó theo Cách 2 |
| Port 8081 đang được sử dụng | Dừng Backend cũ hoặc đổi `PORT` trong `.env` và chạy lại cả ba ứng dụng |
| PostgreSQL port đang được sử dụng | Dùng cổng của database bạn cấu hình hoặc chọn `-DatabasePort` khác cho cluster mới; không dùng nhầm mật khẩu giữa các cluster |
| Đăng nhập HTTP local rồi mất phiên | `COOKIE_SECURE=false` cho local HTTP; khi deploy HTTPS dùng `true`; giữ cùng hostname trong cả phiên |
| `TEST_DB_URL` khi chạy `test`/`verify` | Chuẩn bị database test riêng theo mục Kiểm thử; `package` mặc định cũng chạy test |
| Flyway checksum/version không khớp | Pull đủ source/migration cùng phiên bản; giữ database và backup để đối chiếu, không sửa checksum hoặc xóa lịch sử tùy ý |
| `Found more than one migration with version 24` sau khi pull bản V28 | Dừng Backend, chạy Maven `clean` và rebuild; kiểm tra đã pull đủ bản sửa V28. File SQL cũ có thể còn trong `target/classes` của lần build trước |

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

## Database

Schema V59 có **38 bảng** tính cả `flyway_schema_history`, cùng view `admin_interaction_log`. Gợi ý Bubble nằm trên từng lượt chơi trong `learning_attempts`. Quiz trả `materialIds: []` cho các client hiện có. Thành tích dùng danh mục cố định và lưu từng lần trao trong `player_achievements`. Khi nâng từ V58, cần ngừng lưu lượng đến bản cũ trước khi chạy Flyway. [Danh mục bảng và hướng dẫn nâng cấp](DATABASE.md#nâng-cấp-và-kiểm-chứng)

V30 chuẩn hóa `algorithms.topic_id` theo sáu chủ đề trên bản đồ Unity. `curriculum.json` cung cấp cùng danh mục cho database mới. V31 xóa `classrooms.topic_id` và `classrooms.topic_ids`. Instructor chọn chủ đề và các bài cần giao khi tạo bộ thử thách. Ở schema hiện hành, bảng `assignment_template_algorithms` lưu danh sách bài và thứ tự trong đề. API trả danh sách qua `lessonIds`.

V28 gộp hồ sơ game vào `app_users`, đề Bubble vào `game_challenges`, biên nhận/lịch sử thực hành vào `accepted_attempts`, và kết quả hoàn thành vào `completion_records`. V28 đưa danh sách và cấu hình bài giao vào `assignment_lessons`. V34 chuyển dữ liệu này sang `assignment_template_algorithms` và gỡ bảng cũ. Log của cả 34 bài vẫn ở `learning_attempts` và `learning_interactions`; phản hồi AI ở `adaptive_recommendations`. Các migration xác thực giữ nguyên: V24 tạo `email_registrations` và `email_registration_rate_limits`, V25 tạo `password_reset_otps` và thêm `password_reset_tokens.otp_grant`, V27 tạo `password_reset_rate_limits`.

V29 lưu giới hạn thời gian của từng đề game. V32 thêm liên kết Google. V33 thêm tên đăng nhập và bảng phiên hoàn thiện tài khoản Google. V34 thêm đề dùng chung, danh sách người nhận và tiến độ theo từng lần giao.

Tên tài khoản và tên game vẫn tách riêng; ID game, ảnh, lịch sử và các thời điểm gốc được giữ. Auth/danh sách tài khoản không tải ảnh avatar. Những bảng tương thích cũ chỉ được bỏ sau khi V28 kiểm tra dữ liệu tương đương hoặc rỗng. Sao lưu và chạy thử trên database phục hồi riêng trước khi nâng database đang sử dụng. Dùng backend và frontend cùng bản khi thử lớp nhiều chủ đề.

Database đã chạy bản hợp nhất mang số V24 cũ được nhận diện bằng đúng script và checksum đã biết. Khi khởi động, backend chuyển riêng bản ghi lịch sử đó sang V28, giữ nguyên dữ liệu đã hợp nhất rồi áp dụng các migration xác thực còn thiếu. Lịch sử không khớp phải được đối chiếu riêng; cơ chế này không bỏ qua validate và không chạy `flyway repair` tổng quát.

## Kết nối Admin UI và Game

Backend vẫn lắng nghe `127.0.0.1:8081`. Proxy `/api` trong Admin UI và Game hiện có vẫn sử dụng cổng này, nên không cần đổi frontend. Dự án AdminUI cũ được giữ nguyên để đối chiếu; từ nay dùng backend trong dự án này và tránh khởi động hai bản cùng cổng.

- Admin/Instructor lấy CSRF từ `GET /api/auth/csrf`, đăng nhập qua `POST /api/auth/login`, rồi gửi cookie `JSESSIONID` và CSRF cho thao tác ghi. Lấy lại CSRF sau đăng nhập.
- Phiên Portal được lưu trong PostgreSQL qua Spring Session JDBC. Các instance dùng cùng cơ sở dữ liệu nên phiên vẫn dùng được sau khi backend khởi động lại. Khi triển khai migration V53 lần đầu, người dùng đang có phiên Tomcat cũ cần đăng nhập lại một lần.
- Unity/Learner gọi `POST /api/game/auth/login` rồi gửi `Authorization: Bearer <token>` cho `/api/game/**` và `/api/learner/**`. Có thể xác nhận kết nối bằng `GET /api/game/me/state`.
- Swagger mô tả cả hai payload của `PUT /api/game/me/learning-attempts/{attemptId}`. Bubble Sort dùng URL gốc, gameplay dùng `?format=gameplay-v1`.

Dịch vụ AI tùy chọn chạy từ repo [AlgoVenture_AI](../AlgoVenture_AI/README.md). Đặt `AI_SERVICE_URL=http://127.0.0.1:8000` trong `.env` khi chạy AI bằng cấu hình local mặc định. Khi thiếu cấu hình AI, API trả trạng thái mô hình chưa sẵn sàng.

Với cấu hình đã chọn **simpleKT + Target Correctness 70%**, đặt
`AI_EXPECTED_MODEL_ARCHITECTURE=simplekt`, `AI_BUBBLE_FEATURE_MODEL_ENABLED=false`
và `AI_BUBBLE_HISTORY_SCOPE=minigame` cho checkpoint mới huấn luyện trên minigame.
Backend gửi tối đa 2.000 first response được server chấm theo thứ tự lịch sử.
Các hàng không hợp lệ và lần thử lại được lọc trước giới hạn. Bài bổ trợ được lưu
riêng và không tự biến thành dữ liệu minigame. Khi dùng checkpoint cũ đã huấn luyện
trên cả hai nguồn, chọn `AI_BUBBLE_HISTORY_SCOPE=all_verified_bubble` đúng manifest.
AI nhận board canonical của lịch sử/ứng viên cùng question hash gốc; model tự áp
dụng encoding đã được kiểm tra trong manifest rồi chọn bài gần 0,70 nhất. Backend chỉ chấp
nhận `ready` khi `modelArchitecture=simplekt`, policy là `target-correctness-v1:0.70`
và bài được chọn thuộc danh sách đã gửi. Sai architecture trả
`model_not_ready/unexpected_model_architecture`, không thay bằng model khác.

Ngân hàng hiện hành có ba bài phiên bản 2, mảng 5/7/8 giá trị khác nhau. Các ID
phiên bản 1 vẫn được giữ nguyên để đọc đề xuất cũ và nhận nhật ký đang gửi dở,
nhưng không thuộc danh sách ứng viên mới. Người học chưa có lịch sử minigame
phù hợp cần chơi Bubble Sort thông thường trước; bài bổ trợ không thay thế đầu
vào huấn luyện đã chọn.

`GET /api/game/me/knowledge-state?lessonId=bubble` (JWT của người học; hỗ trợ
`assignmentId`) trả bằng chứng theo KC và dự đoán trên ngân hàng bài tham chiếu:

- `observationCount`, `correctCount`, `observedCorrectnessRate`: tối đa 2.000 lần
  trả lời đầu được chấm, gồm minigame và bổ trợ; chưa có dữ liệu thì tỷ lệ là null.
- `historyScope`, `modelObservationCount`, `historyUsed`, `historySkipped`: phạm vi
  và số mẫu thực sự đưa vào model, có thể khác số quan sát được thống kê.
- `candidatePredictions` và mean/min/max trong `knowledgeComponents`: xác suất
  dự đoán trên các bài tham chiếu, không phải phần trăm thành thạo đã đo được.
- `modelStatus`, `reasonCode`, `modelVersion`, `modelArchitecture`, `experimental`,
  `qualityValidated`: nguồn và trạng thái của ước lượng. AI không sẵn sàng vẫn
  trả thống kê quan sát, để trống dự đoán.

Endpoint này không lưu đề xuất, không thay đổi tiến độ và không giữ kết nối DB
trong lúc gọi AI. `POST /api/game/me/practice/recommendations` mới chọn/lưu đề xuất.

Artifact thử nghiệm dùng để kiểm tra tích hợp chưa chứng minh hiệu quả học tập.
Xác suất ở đây là trả lời đúng tại cơ hội đổi chỗ đầu tiên của bài, không phải
xác suất vượt qua toàn bộ màn. `/v1/bubble/pass-probabilities` là contract riêng
`bubble_level_completion`; khi chưa có model tương ứng, gợi ý màn dùng quy tắc
và không gán xác suất simpleKT cho kết quả hoàn thành màn.

Cờ `AI_BUBBLE_FEATURE_MODEL_ENABLED=true` chỉ dành cho model structural Bubble
khác: nó buộc lịch sử minigame và `historyScope=minigame`.
Không bật cờ này cho checkpoint simpleKT nói trên. Bật AI theo README của repo AI
rồi khởi động lại Backend sau khi đổi cấu hình.

Nhật ký của 33 bài ngoài Bubble dùng `gameplay-v1`: `inputSnapshot` lưu trạng thái đầu, `serverChallengeId` liên kết đề server khi có, còn `events` giữ thao tác, đúng/sai phía client, hoàn tác, chuyển màn và vòng đời lượt chơi. Mỗi lần PUT gửi toàn bộ chuỗi tích lũy; backend chỉ nối phần mới và từ chối sửa sự kiện đã nhận. Log nằm trong `learning_attempts` và `learning_interactions`, không cần thêm bảng.

Backend tự phát lại quy tắc để chấm thao tác; `clientOutcome` chỉ là phản hồi của game. `serverVerified` xác nhận việc chấm, còn `inputVerified` và `inputProvenance` phân biệt đề server với trạng thái do client cung cấp. Chỉ lần trả lời đầu tiên tại một trạng thái được dùng làm observation. Log chưa đủ trạng thái vẫn được lưu nhưng không được coi là nhãn huấn luyện hợp lệ. Ghi log không tự cấp hoàn thành bài học.

`GET /api/game/me/learning-attempts/{attemptId}/observations` trả đầu vào học máy, không chạy mô hình. Các API practice nhận thêm `lessonId` (mặc định `bubble`); 33 bài còn lại dùng contract `game-state-v1` / `next_action`. Candidate `review_state` là trạng thái đã chơi để đánh giá lại, chưa phải bài luyện mới có thể khởi chạy. Dịch vụ AI cần model và vocabulary phù hợp từng contract; thu được log không đồng nghĩa model đã được huấn luyện hoặc kiểm định. Model giả lập chỉ được chấp nhận trong môi trường kiểm thử có `app.ai.allow-test-artifacts=true`; mặc định backend chặn kết quả này.

Thẻ trong chuông gọi `GET /api/game/me/next-play` cho toàn bộ danh mục.
Backend lọc các bài đã phát hành và mở khóa, rồi xem tối đa tám câu trả lời
đầu tiên được server chấm mỗi bài trong 12 lượt bản đồ gần nhất. Các bài có
ít nhất bốn quan sát, hai lỗi và tỷ lệ lỗi từ một phần ba có thể được gợi
ý ôn tập. Khi hết bài mức Dễ, thẻ dẫn tới chặng còn dở hoặc mức tiếp theo
đã mở. Thiếu lịch sử thì thẻ dựa vào lộ trình.

simpleKT có thể chọn đề chơi ngay cho cả 36 bài khi các model cục bộ đã
được nạp. Danh mục `map-next-play.json` có 303 bàn cho 31 bài được bổ sung.
Backend chọn xác suất gần 0,70 nhất trong nhóm đề phù hợp với bài, mức và chặng
đã mở. Unity gửi `exerciseId` vào API cấp đề của từng nhóm. Đề dùng cùng luồng
chấm điểm và ghi tiến độ với lượt chơi trên bản đồ. Khi không có dự đoán,
Backend dùng lịch sử chấm điểm hoặc lộ trình để chọn bài.

## Cấu hình máy khác hoặc triển khai

Backend local tự tạo khóa ký phiên game tại `.runtime/game-jwt.pk8` khi chạy lần đầu. Để giữ phiên khi thay container hoặc cân bằng tải, đặt `GAME_JWT_SIGNING_KEY_FILE` trỏ tới cùng một khóa RSA PKCS#8 (PEM hoặc DER, ít nhất 2048 bit) do hệ thống quản lý secret cung cấp cho mọi replica của cùng môi trường. Giữ khóa trên volume bền vững, chỉ cấp quyền đọc cho tài khoản dịch vụ. Khi nâng cấp từ bản sinh khóa trong bộ nhớ hoặc khi thay khóa, người chơi cần đăng nhập lại một lần.

Làm theo một trong hai cách thiết lập ở đầu README. Khi triển khai, đặt `APP_DEV_BOOTSTRAP_ENABLED=false`, cung cấp `DB_URL`, `DB_USER`, `DB_PASSWORD` qua môi trường và dùng PostgreSQL do hạ tầng quản lý. Không commit `.runtime/application-local.properties`, `.runtime/dev-secrets.json`, dữ liệu PostgreSQL hoặc mật khẩu thật.

Seed tài khoản mặc định tắt. Khi bootstrap database mới, đặt `SEED_ENABLED=true`, `SEED_ADMIN_PASSWORD` và `SEED_INSTRUCTOR_PASSWORD` (ít nhất 10 ký tự), rồi tắt seed sau lần chạy đầu tiên. Dữ liệu tài khoản cũ không bị đổi mật khẩu.

Bootstrap tự động và các script PowerShell là tiện ích phát triển Windows. Database local mặc định bắt đầu tìm cổng ở **55433** khi bootstrap tự động; PostgreSQL có sẵn thường dùng **5432**. URL trong cấu hình local xác định database thực tế. Production cần HTTPS, `COOKIE_SECURE=true`, seed tắt sau bootstrap và reverse proxy `/api` cùng origin với frontend.


## Đổi mật khẩu khi đã đăng nhập

Portal gửi `POST /api/auth/change-password` cùng cookie phiên và CSRF. Unity gửi `POST /api/game/auth/change-password` cùng JWT. Cả hai nhận `currentPassword` và `newPassword`. Khi đổi thành công, API trả `204` và các phiên cũ hết hiệu lực.

## Đăng nhập bằng Google

Tạo OAuth clients trong [Google Cloud](https://console.cloud.google.com/auth/clients). Mỗi ứng dụng chỉ cần các scope OpenID Connect `openid email`. Nếu ứng dụng đang ở chế độ Testing, thêm tài khoản Google dùng để thử vào danh sách Test users.

- **Portal** dùng client **Web application**. Điền `GOOGLE_PORTAL_CLIENT_ID` và `GOOGLE_PORTAL_CLIENT_SECRET` trong `.env`. Đăng ký Authorized redirect URI theo `PORTAL_URL` cộng với `/api/auth/google/callback`, hoặc giá trị `GOOGLE_PORTAL_REDIRECT_URI` nếu có ghi đè. Khi triển khai, dùng cùng origin HTTPS với Portal và chuyển tiếp `/api` tới Backend.
- **Unity desktop** dùng client **Desktop app** với loopback trên cổng do Unity chọn. Đặt `GOOGLE_DESKTOP_CLIENT_ID` và `GOOGLE_DESKTOP_CLIENT_SECRET` ở backend. Unity mở trình duyệt mặc định và nhận callback qua `127.0.0.1`.
- **Unity WebGL và Android** dùng OAuth client loại **Web application**. Đặt `GOOGLE_GAME_WEB_CLIENT_ID`, `GOOGLE_GAME_WEB_CLIENT_SECRET` và `GOOGLE_GAME_WEB_REDIRECT_URI=http://localhost:5175/google-callback.html` trong `.env`. Đăng ký chính xác URI này trong **Authorized redirect URIs** của client tương ứng. Có thể dùng chung client Web với Portal nếu đã đăng ký cả hai callback. Khi chạy game trên Android qua USB, chuyển tiếp cổng 5175 của máy bằng `adb reverse tcp:5175 tcp:5175` để trình duyệt trên điện thoại mở được callback.

Tên hiển thị trên màn hình Google lấy từ **Google Auth Platform → Branding → App name** của project sở hữu OAuth clients. Đặt tên là `AlgoVenture` cho project dành riêng cho ứng dụng. Nếu project cũ đang phục vụ ứng dụng khác, dùng project AlgoVenture và cấu hình lại cả client Web và Desktop. Giữ nguyên redirect URI của Portal và kiểm tra lại màn hình đăng nhập của cả hai nền tảng sau khi đổi.

Sau khi cấu hình, khởi động lại backend. Giữ Client Secret trong biến môi trường hoặc file local đã được Git bỏ qua. Nút **Đăng nhập bằng Google** xuất hiện sau khi client tương ứng được cấu hình.

Google ghép với tài khoản AlgoVenture đang hoạt động qua email đã được Google xác minh và quản lý, như Gmail hoặc Google Workspace. Backend lưu Google subject và dùng lại ID tài khoản, quyền và tiến độ. Portal dành cho Admin và Instructor.

Nếu email Google chưa có tài khoản, Portal và Unity desktop yêu cầu đặt tên đăng nhập, mật khẩu và họ tên. Ngày sinh, điện thoại và địa chỉ là tùy chọn. Sau khi lưu, tài khoản có vai trò Learner và có thể vào Unity. Phiên hoàn thiện hồ sơ hết hạn sau 10 phút.

Người dùng có thể nhập email hoặc tên đăng nhập cùng mật khẩu. Luồng đăng ký Learner qua OTP hỗ trợ nhập tên đăng nhập tùy chọn.

## Quên mật khẩu qua SMTP

Portal và Unity mở luồng **Quên mật khẩu** từ màn hình đăng nhập. Để bật API khôi phục, đặt `PASSWORD_RESET_ENABLED=true` (hoặc `app.auth.password-reset.enabled=true`) và cấu hình SMTP cùng `PASSWORD_RESET_OTP_SECRET`.

Đặt `SMTP_HOST`, `SMTP_PORT`, `SMTP_USERNAME`, `SMTP_PASSWORD` và `MAIL_FROM` trong `.env`. Liên kết đặt lại mật khẩu mặc định dùng `PORTAL_URL`; đặt `PUBLIC_WEB_URL` nếu form nằm ở địa chỉ khác. HTTP chỉ được chấp nhận với địa chỉ loopback để phát triển. Form web cần truy cập `/api` qua proxy cùng origin để cookie CSRF được gửi cùng yêu cầu. SMTP mặc định dùng xác thực và STARTTLS bắt buộc trên cổng 587. Khi không có SMTP, Backend vẫn khởi động và form OTP báo dịch vụ gửi mã chưa sẵn sàng.

- `GET /api/auth/csrf` trả tên header và token CSRF. Gửi header đó và cookie CSRF khi gọi hai API POST.
- `POST /api/auth/password-reset-requests` nhận `{"email":"user@example.com"}` và trả `202` với cùng thông báo cho mọi email hợp lệ.
- `POST /api/auth/password-resets` nhận `{"token":"…","newPassword":"…"}` và trả `204` sau khi đổi mật khẩu thành công.

Flyway V21 tạo bảng lưu hash token. Token mặc định hết hạn sau 30 phút và dùng một lần. Mỗi tài khoản đang hoạt động có tối đa 5 lượt phát hành trong 30 phút. Link mới thay thế link cũ. Đổi mật khẩu thành công thu hồi phiên portal và JWT cũ. Gửi email chạy sau khi DB commit trong hàng đợi của backend. Nếu gửi lỗi, người dùng có thể yêu cầu link mới trong giới hạn lượt.

Trong Unity, **Player Profile → Edit profile** cho phép đổi email sau khi xác thực email hiện tại. Người chơi nhập email hiện tại và xác thực mã gửi đến địa chỉ đó, sau đó nhập email mới và xác thực mã thứ hai. Khi đổi mật khẩu, người chơi xác thực mã gửi về email hiện tại rồi nhập và xác nhận mật khẩu mới. Hai luồng dùng cấu hình SMTP và `PASSWORD_RESET_OTP_SECRET`. Flyway V68 tạo bảng lưu mã xác thực và token dưới dạng hash. V69 lưu trạng thái đã xác thực email hiện tại. Sau khi lưu, người chơi đăng nhập lại.

## Đăng ký Learner và xác thực email

Các API dưới đây dùng cookie CSRF và header từ `GET /api/auth/csrf`. Đặt SMTP như phần trên, `REGISTRATION_OTP_SECRET` là khóa ngẫu nhiên Base64 từ ít nhất 32 byte, và `REGISTRATION_VERIFICATION_URL` là URL của màn hình xác thực. URL dùng HTTPS hoặc HTTP loopback khi phát triển. Backend đính kèm `#registrationId=…&token=…` vào link. Đặt URL trỏ tới màn hình /verify-email của ADMIN_UI, kể cả khi người dùng đăng ký từ Unity.

| API | Request | Kết quả |
| --- | --- | --- |
| `POST /api/auth/registrations` | `{email}` | `202` với `registrationId`, `maskedEmail`, `expiresAt` và `resendAfterSeconds` |
| `POST /api/auth/registrations/{id}/resend` | Không cần body | `202` với thông tin mã mới. Mã và link trước đó hết hiệu lực |
| `POST /api/auth/registrations/verify` | `{registrationId, otp, fullName, password}` hoặc dùng `token` thay `otp` | `201` với `userId` và `role: "learner"` |

Người dùng đặt họ tên và mật khẩu ở bước xác thực để người chỉ biết địa chỉ email không thể đặt sẵn thông tin đăng nhập. OTP và link có hạn 15 phút, tối đa 5 lần thử sai mỗi mã và chờ 60 giây giữa hai lần gửi. Tài khoản được tạo sau khi xác thực và có thể đăng nhập qua Game. API trả `409` nếu email đã thuộc một tài khoản, `429` khi vượt giới hạn gửi, và `503` khi chưa cấu hình xác thực.

Khi chưa đặt khóa OTP, `/api/game/auth/register` vẫn phục vụ Unity và Web Game hiện tại. Khi đặt khóa OTP, API đăng ký cũ mặc định bị khóa để yêu cầu xác thực email. Chỉ bật khóa khi đã có màn hình nhận link và client mới sẵn sàng. Có thể cấu hình `LEGACY_GAME_REGISTRATION_ENABLED=false` để khóa rõ ràng hoặc `true` để giữ tương thích trong thời gian chuyển tiếp. Tài khoản đã có tiếp tục dùng API đăng nhập hiện tại.

## Tương thích migration cũ

Khi khởi động, Backend nhận diện checksum V1 `-194258262` từ commit `8f0f539` và tự đồng bộ dòng lịch sử đó với checksum chuẩn `1969684267`. Hai bản V1 chỉ khác ràng buộc trạng thái ban đầu, được V11 tạo lại. Các bước validate và migrate của Flyway vẫn chạy bình thường sau khi đồng bộ. Database có checksum V1 khác cần được đối chiếu riêng.

Nhánh AdminUI cũ dùng `V11__password_reset_tokens.sql` (checksum `750047140`), trong khi backend này dùng V11 để bổ sung trạng thái `Deactive`. Với đúng lịch sử và cấu trúc bảng cũ đó, backend thực hiện một transaction: lưu bản ghi V11 gốc vào `legacy_v11_flyway_history`, giữ nguyên các token cũ trong `legacy_password_reset_tokens_v11`, chạy SQL V11 hiện tại rồi cập nhật lịch sử tương ứng. Sau đó Flyway tiếp tục các migration còn thiếu, gồm bảng token mới ở V21. Token đặt lại mật khẩu của bản cũ chỉ được lưu để đối chiếu; người dùng cần yêu cầu liên kết mới. Checksum, script hoặc cấu trúc không khớp sẽ bị từ chối, và lỗi giữa chừng sẽ rollback bước chuyển đổi.

Giữ các migration đã phát hành để cài database mới và nâng cấp từ những phiên bản cũ.

### Giờ hạn bài giao và quiz (V66)

PostgreSQL lưu giờ hạn cụ thể theo giờ trên đồng hồ Việt Nam. Backend ghép ngày và giờ theo `Asia/Ho_Chi_Minh` để tính thời điểm hết hạn. Hạn chỉ nhập ngày tính đến hết ngày đó.

Trước khi nâng lên V66, dừng các backend bản cũ dùng cùng database. Nếu `assignments.due_time` và `quizzes.due_time` đều rỗng, V66 tự chạy. Nếu có giờ được ghi bằng bản V60–V65 với cấu hình Hibernate UTC của repo, đặt `CLASSROOM_DEADLINE_LEGACY_ZONE` theo múi giờ JVM đã ghi dữ liệu cũ, ví dụ `Asia/Saigon` hoặc `UTC`. V66 rollback khi thiếu cấu hình. Nếu dữ liệu đến từ nhiều múi giờ JVM, cần đối chiếu nguồn từng bản ghi trước khi chuyển đổi. Khi quay lại bản cũ, dùng backup trước V66 để giữ đúng cách đọc giờ.

## Kiểm thử

GitHub Actions dùng Maven Wrapper, JDK 21 và PostgreSQL 18 trên push/pull request, chạy `verify` rồi khởi động JAR để kiểm tra HTTP health từ checkout không có cấu hình cá nhân.

Nếu đã Run Backend hoặc chuẩn bị database bằng script Windows ở Cách 1:

```powershell
powershell -NoProfile -ExecutionPolicy Bypass -File .\scripts\test-backend.ps1
```

Script dùng database riêng `algoventure_test`, không chạy bộ test lên `algoventure`. Nếu đã chọn runtime/cổng khác, truyền cùng `-DatabaseRuntimeDirectory` và `-DatabasePort`. Các cluster đã dừng cần được chuẩn bị/khởi động lại bằng `start-backend.ps1 -PrepareOnly` trước.

Khi AI simpleKT đã chạy ở máy local, đặt `$env:AI_INTEGRATION_URL='http://127.0.0.1:8000'`
trước lệnh kiểm thử để bật `AdaptiveSimpleKtLiveIntegrationTest`. Test này dùng
HTTP thật tới AI, dữ liệu người học giả lập trong database test được rollback,
và kiểm tra bài Backend chọn có xác suất gần 0,70 nhất trong cả ba ứng viên.
Không đặt biến này thì test tích hợp AI được bỏ qua; các test contract vẫn chạy.

Với PostgreSQL do bạn quản lý, tạo database **riêng dành cho test** (ví dụ `algoventure_test`, owner `algoventure`), rồi đặt biến trước khi chạy:

```powershell
# Windows PowerShell — điền đúng thông tin database test của bạn
$env:TEST_DB_URL = 'jdbc:postgresql://127.0.0.1:5432/algoventure_test'
$env:TEST_DB_USER = 'algoventure'
$env:TEST_DB_PASSWORD = 'your-test-database-password'
.\mvnw.cmd clean verify
```

```sh
# macOS / Linux
export TEST_DB_URL='jdbc:postgresql://127.0.0.1:5432/algoventure_test'
export TEST_DB_USER='algoventure'
export TEST_DB_PASSWORD='your-test-database-password'
./mvnw clean verify
```

Test profile không dùng cấu hình PostgreSQL portable của IDE. Nếu muốn build JAR để chạy API mà chưa chuẩn bị database test, dùng `.\mvnw.cmd -DskipTests clean package` (Windows) hoặc `./mvnw -DskipTests clean package` (macOS/Linux); sau đó `java -jar target/algoventure-api-0.1.0.jar`. Bỏ qua test khi đóng gói không thay thế bước `verify` trước khi gửi thay đổi lên GitHub.


## Nhật ký tương tác dành cho Admin

Migration V52 tạo view `public.admin_interaction_log`. Portal đọc cùng view này qua `GET /api/admin/interaction-logs` và chỉ trả mã người chơi, ngày nhận theo giờ Việt Nam (UTC+7, từ migration V67), bài học, loại sự kiện, số bước và đúng/sai nếu có. Khóa `GAMEPLAY_LOG_HMAC_KEY` cần ít nhất 32 byte ngẫu nhiên mã hóa Base64, dùng chung cho các backend của cùng môi trường và giữ trong nơi quản lý secret của backend. Khi khởi động với khóa, backend tạo mã cho dữ liệu cũ chưa có mã. Mã đã lưu được dùng lại khi người chơi gửi thêm log.

Nếu nhóm vận hành cần cấp quyền đọc SQL cho người kiểm tra log, tạo một role riêng chỉ có quyền đọc view. Nhóm quản lý tài khoản SQL ngoài Portal, thông qua tài khoản đã được phân quyền trên PostgreSQL.

```sql
CREATE ROLE algoventure_log_reader NOLOGIN;
GRANT USAGE ON SCHEMA public TO algoventure_log_reader;
GRANT SELECT ON public.admin_interaction_log TO algoventure_log_reader;
-- Thay your_log_reader_login bằng một login riêng dành cho người đọc log.
GRANT algoventure_log_reader TO your_log_reader_login;
```

Kiểm tra hiệu lực quyền bằng login đọc log trước khi bàn giao. `SELECT` trên view phải thành công. `SELECT` trên `app_users`, `learning_attempts`, `learning_interactions` và `gameplay_log_player_codes` phải bị từ chối, kể cả khi xét các role kế thừa. Nếu dữ liệu nằm ở schema khác, thay `public` bằng schema đó.

Khi xử lý sự cố, thành viên sở hữu DB tra bằng quyền vận hành nội bộ. Portal không có API tra danh tính hay chức năng cấp quyền đó.

```sql
SELECT account.id, account.name, account.email
FROM public.gameplay_log_player_codes AS code
JOIN public.app_users AS account ON account.id = code.user_id
WHERE code.player_code = '<mã HMAC đầy đủ từ nhật ký>';
```

Bảng gameplay gốc tiếp tục phục vụ chấm điểm, kết quả theo tên của Instructor và pipeline training hiện tại.

## Redis tùy chọn
Redis leaderboard và shared configuration cache được bật bằng REDIS_ENABLED, mặc định tắt. PostgreSQL giữ dữ liệu chính thức, role/status và xác minh gameplay. Không cần Redis để chạy chế độ mặc định.

Xem [báo cáo và luồng Redis hiện hành](redis.md), [cấu hình và vận hành](docs/redis/REDIS_OPERATIONS.md), [audit](docs/redis/ALGOVENTURE_REDIS_ARCHITECTURE_AUDIT.md) và [báo cáo triển khai](docs/redis/ALGOVENTURE_REDIS_IMPLEMENTATION_REPORT.md). Chạy migration V49 và kiểm thử trên bản sao trước khi nâng database có dữ liệu. Không đưa .env hoặc credential Redis vào Git.
