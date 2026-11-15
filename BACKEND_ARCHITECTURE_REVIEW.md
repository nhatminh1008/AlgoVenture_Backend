# BACKEND ARCHITECTURE REVIEW - ALGOVENTURE

> **Báo cáo lịch sử ngày 06/11/2026.** Giữ nguyên nội dung đánh giá tại thời điểm lập báo cáo. Kiến trúc hiện hành dùng Spring Data JPA/Hibernate, JWT cho Game và Flyway V24; xem [README.md](README.md) và [DATABASE.md](DATABASE.md) cho 22 bảng nghiệp vụ. Các số lượng file/bảng và đoạn mã bên dưới không phải mô tả hiện hành.

**Ngày tạo:** 2026-11-06  
**Root package:** `edu.algoventure`  
**Framework:** Spring Boot 3.5, Java 21, Spring MVC, Spring Security, JdbcTemplate, PostgreSQL, Flyway

---

## 1. EXECUTIVE SUMMARY

AlgoVenture Backend là một **Modular Monolith** REST API phục vụ 3 luồng người dùng riêng biệt:

1. **Admin Portal** - Quản trị hệ thống, cấu hình thuật toán, quản lý tài khoản
2. **Instructor Portal** - Quản lý lớp học, bài tập, quiz, tài liệu
3. **Game/Classroom Learner** - Trò chơi thuật toán, thực hành, hệ thống adaptive learning

**Kiến trúc hiện tại:**
- Layer-based architecture: Controller → Service → Repository → PostgreSQL
- Session-based authentication với CSRF cho Portal (Admin/Instructor)
- Opaque Bearer token (256-bit entropy, SHA-256 hash) cho Game/Learner
- JdbcTemplate thay vì JPA/Hibernate
- Flyway migration (V1-V10)
- Integration tests với H2 in-memory

**Điểm mạnh:**
- Phân tách rõ ràng giữa Portal và Game authentication
- Transaction management sử dụng `@Transactional` trên service
- Repository chỉ chứa SQL parameterized, không có business logic
- Exception handling thống nhất qua `ApiException` và `@RestControllerAdvice`
- Security chain riêng biệt cho từng luồng người dùng
- Database schema có indexes và constraints thích hợp

**Điểm cần cải thiện:**
- Structure layer-based hiện tại không phản ánh rõ feature boundaries
- Một số service khá lớn (AdminService 316 lines, InstructorService 220 lines, GameService 224 lines)
- PortalService đóng vai trò "shared service" giữa Admin/Instructor/Learner, gây phụ thuộc chéo
- Không có quy tắc rõ ràng khi nào cần service interface
- Một số business logic phức tạp nằm trong service (prerequisite validation, bubble trace logic)
- Transaction boundary đôi khi không rõ ràng với multiple repository calls

---

## 2. CURRENT ARCHITECTURE ASSESSMENT

### 2.1 Package Structure Hiện Tại

```
edu.algoventure/
├── AlgoVentureApplication.java
├── controller/          (9 controllers)
├── service/             (10 services)
├── repository/          (12 repositories)
├── dto/                 (7 DTO files)
├── model/               (4 domain models)
├── config/              (4 Spring configs)
├── security/            (2 security components)
├── exception/           (2 exception handlers)
├── integration/         (1 external HTTP client)
└── bootstrap/           (1 seed data)
```

### 2.2 Cấu trúc Layer-based

**Hiện tại sử dụng layer-based:**
- `controller/` - Tất cả HTTP endpoints
- `service/` - Tất cả business logic
- `repository/` - Tất cả SQL queries
- `dto/` - Tất cả request/response objects
- `model/` - Domain models (Account, Catalog, BubbleTrace, PracticeCatalog)

**Vấn đề:**
- Feature boundaries không rõ ràng: Controller của feature khác nhau nằm chung package
- Khó xác định dependency flow giữa các feature
- PortalService là shared service giữa Admin, Instructor, Learner, tạo dependency chéo
- DTOs không được nhóm theo feature, dẫn đến import chéo

### 2.3 Database Schema

**Core Tables:**
- `app_users` - Tài khoản (admin, instructor, learner)
- `classrooms` - Lớp học
- `enrollments` - Đăng ký lớp
- `assignments` - Bài tập (game lessons)
- `quizzes` - Quiz
- `materials` - Tài liệu đính kèm
- `algorithms` - Cấu hình thuật toán (sorting, tree, graph)
- `feature_toggles` - Feature flags
- `system_settings` - Cấu hình hệ thống
- `audit_events` - Audit log

**Game/Learner Tables:**
- `learner_profiles` - Profile học viên trong game
- `learner_sessions` - Opaque token sessions
- `practice_events` - Hoàn thành bài thực hành
- `lesson_completions` - Hoàn thành bài học
- `assignment_completions` - Hoàn thành bài tập trong lớp
- `quiz_attempts` - Lượt làm quiz
- `learning_attempts` - Lượt chơi bubble sort
- `learning_interactions` - Chi tiết tương tác bubble sort
- `bubble_challenges` - Đề bubble sort được cấp
- `adaptive_recommendations` - Lịch sử adaptive AI

**Indexes:**
- Có indexes trên foreign keys (classrooms, assignments, quizzes, materials, enrollments)
- Indexes trên learner_sessions (user_id)
- Indexes trên practice_events (user_id, completed_at)
- Indexes trên learning_attempts (user_id, received_at)
- Indexes trên adaptive_recommendations (user_id, created_at)

---

## 3. SOURCE CODE INVENTORY

### 3.1 Controllers (9)

| Controller | Responsibility | Endpoints | Dependencies |
|------------|----------------|-----------|--------------|
| AuthController | Portal authentication | /api/auth/csrf, /api/auth/login, /api/auth/me, /api/health | AuthService |
| GameAuthController | Game authentication | /api/game/auth/register, /api/game/auth/login, /api/game/auth/me, /api/game/auth/logout | GameAuthService |
| AdminController | Admin management | /api/admin/users, /api/admin/algorithms, /api/admin/features, /api/admin/settings, /api/admin/analytics, /api/admin/export, /api/admin/classes | AdminService |
| InstructorController | Instructor portal | /api/instructor/state, /api/instructor/curriculum, /api/instructor/classes, /api/instructor/assignments, /api/instructor/quizzes, /api/instructor/classes/{cid}/materials | InstructorService |
| LearnerController | Learner classroom | /api/learner/classes, /api/learner/classes/join, /api/learner/assignments | LearnerService |
| GameController | Game progress | /api/game/me/state, /api/game/me/profile, /api/game/me/bubble-challenges, /api/game/me/completions, /api/game/curriculum, /api/game/leaderboard | GameService |
| AdaptiveController | Adaptive recommendations | /api/game/me/practice/exercises, /api/game/me/practice/recommendations | AdaptiveService |
| LearningLogController | Learning interaction logs | /api/game/me/learning-attempts/{id}, /api/game/me/learning-attempts/{id}/observations | LearningLogService |

### 3.2 Services (10)

| Service | Lines | Responsibility | @Transactional | Dependencies |
|---------|-------|----------------|----------------|--------------|
| AuthService | 67 | Portal session authentication | No | AuthenticationManager, UserRepository |
| GameAuthService | 58 | Game opaque token authentication | Yes | PortalService, UserRepository, PasswordEncoder, AuthenticationManager, LearnerSessions, GameAuthRepository |
| AdminService | 316 | Admin business logic | Yes | AdminRepository, PortalService, UserRepository, PasswordEncoder |
| InstructorService | 220 | Instructor business logic | Yes | InstructorRepository, PortalService, UserRepository |
| LearnerService | 154 | Learner classroom logic | Yes | LearnerRepository, PortalService, UserRepository |
| GameService | 224 | Game progress and challenges | Yes | GameRepository, PortalService, UserRepository, LearnerSessions |
| AdaptiveService | 90 | Adaptive AI integration | Partial (recommend method only) | AdaptiveRepository, PortalService, UserRepository, PracticeCatalog, AdaptiveGateway |
| LearningLogService | 152 | Learning log validation and storage | Yes | LearningLogRepository, PortalService, UserRepository, PracticeCatalog |
| PortalService | 344 | Shared business logic (classroom, assignment, quiz) | Yes | PortalRepository, ObjectMapper, Catalog |
| LearnerSessions | 76 | Opaque token management | Yes | SessionRepository, PortalService, UserRepository |

**Quan sát:**
- PortalService là service lớn nhất (344 lines) và được inject vào nhiều service khác (AdminService, InstructorService, LearnerService, GameService, AdaptiveService, LearningLogService)
- Không có service interface nào, tất cả là class cụ thể @Service
- Hầu hết service có @Transactional ngoại trừ AuthService (delegated cho Spring Security) và AdaptiveService (chỉ method recommend có @Transactional)

### 3.3 Repositories (12)

| Repository | Lines | Responsibility | SQL complexity |
|------------|-------|----------------|----------------|
| UserRepository | 48 | User CRUD | Low |
| SessionRepository | 43 | Learner sessions | Low |
| GameAuthRepository | 15 | Game registration | Low |
| AdminRepository | 106 | Admin queries | Medium |
| InstructorRepository | 53 | Instructor queries | Medium |
| LearnerRepository | 83 | Learner queries | Medium |
| GameRepository | 127 | Game progress queries | High (multiple complex queries) |
| AdaptiveRepository | 39 | Adaptive recommendation queries | Medium |
| LearningLogRepository | 59 | Learning log queries | Medium |
| PortalRepository | 129 | Shared classroom/assignment/quiz queries | High (complex joins) |
| SeedRepository | 16 | Seed data | Low |
| JdbcValues | 12 | JDBC utility | Low |

**Quan sát:**
- Tất cả repository chỉ chứa SQL parameterized, không có business logic
- Một số repository có nhiều method (AdminRepository 17 methods, PortalRepository 18 methods, GameRepository 22 methods)
- Có sử dụng `FOR UPDATE` để locking trong một số query (SessionRepository.findProfile, AdminRepository.findUpdateUser, PortalRepository.findOwnedClass, LearnerRepository.findUser, AdaptiveRepository.findRecommend, LearningLogRepository.findUpload)

### 3.4 DTOs (7 files)

| DTO File | Lines | Purpose |
|----------|-------|---------|
| AuthDtos | 14 | Portal auth (Login) |
| GameAuthDtos | 18 | Game auth (Register, Login) |
| AdminDtos | 31 | Admin operations (CreateUser, UpdateUser, Algorithm, Feature, Settings, AssignInstructor, Enrollment) |
| PortalDtos | 69 | Shared portal DTOs (Classroom, Assignment, Quiz, Question, Option) |
| LearnerDtos | 17 | Learner operations (Join, Submit) |
| GameDtos | 15 | Game operations (Profile, Completion) |
| AdaptiveDtos | 11 | Adaptive operations (Recommend) |
| LearningLogDtos | 40 | Learning log operations (Upload) |

**Quan sát:**
- DTOs được tổ chức theo layer (Auth, Game, Admin, Portal, Learner, Game, Adaptive, LearningLog) thay vì theo feature
- PortalDtos là file lớn nhất (69 lines) và chứa DTOs dùng chung cho Admin, Instructor, Learner
- Không có phân biệt rõ Request DTO và Response DTO

### 3.5 Models (4)

| Model | Purpose | Lines |
|-------|---------|-------|
| Account | Public account data (record) | 7 |
| Catalog | Curriculum catalog loaded from curriculum.json | 45 |
| BubbleTrace | Bubble sort simulation engine | 55 |
| PracticeCatalog | Practice exercises catalog | 41 |

**Quan sát:**
- Models là domain logic thuần túy, không phụ thuộc Spring
- Catalog và PracticeCatalog là @Component được load tại startup
- BubbleTrace chứa business logic phức tạp (simulation engine)

### 3.6 Security Components

| Component | Purpose | Lines |
|-----------|---------|-------|
| SecurityConfig | Portal security chain (session-based, CSRF) | 120 |
| ClassroomSecurity | Game/Learner security chain (stateless, opaque token) | 51 |
| AccountDetailsService | UserDetailsService for Spring Security | 28 |
| LearnerSessions | Opaque token management (issue, verify, revoke) | 76 |

**Quan sát:**
- Hai security chain riêng biệt với @Order(1) cho ClassroomSecurity
- SecurityConfig có filter check account status và role trên mỗi request
- ClassroomSecurity sử custom filter để verify opaque token
- LearnerSessions quản lý token với SHA-256 hash, 8-hour lifetime

### 3.7 Configuration

| Config | Purpose | Lines |
|-------|---------|-------|
| LocalPostgresStartup | Auto-start PostgreSQL for local development | - |
| OpenApiConfig | Swagger/OpenAPI documentation | 75 |
| SecurityConfig | Portal security configuration | 120 |
| ClassroomSecurity | Game/Learner security configuration | 51 |

### 3.8 Exception Handling

| Component | Purpose | Lines |
|-----------|---------|-------|
| ApiException | Domain exception with HTTP status | 23 |
| ApiErrors | Global @RestControllerAdvice | 52 |

---

## 4. DEPENDENCY ANALYSIS

### 4.1 Dependency Graph (High-level)

```
Controller Layer
    ↓
Service Layer
    ↓
Repository Layer
    ↓
PostgreSQL
```

### 4.2 Service Dependencies

**PortalService là central hub:**
- Inject vào: AdminService, InstructorService, LearnerService, GameService, AdaptiveService, LearningLogService, LearnerSessions
- Inject: PortalRepository, ObjectMapper, Catalog
- Chứa business logic: classroom management, assignment management, quiz management, JSON encode/decode, ID generation, audit logging

**LearnerSessions dependency:**
- Inject vào: GameAuthService, GameService
- Inject: SessionRepository, PortalService, UserRepository
- Quản lý opaque token lifecycle

**AdaptiveGateway (external integration):**
- Inject vào: AdaptiveService
- HTTP client đến AI service (optional, configured via app.ai.url)

### 4.3 Cross-cutting Concerns

**Transaction Management:**
- Hầu hết service có @Transactional ở class level
- AdaptiveService chỉ có @Transactional ở method recommend()
- AuthService không có @Transactional (delegated cho Spring Security)
- Repository không quản lý transaction

**Exception Handling:**
- ApiException được throw từ service khi business rule violation
- ApiErrors @RestControllerAdvice catches ApiException và các Spring exceptions
- SecurityConfig có custom error handler cho 401/403

**Security:**
- Portal: Session-based với CSRF, account status check trên mỗi request
- Game/Learner: Stateless với opaque token, account status check trong filter
- Role mapping: ROLE_ADMIN, ROLE_INSTRUCTOR, ROLE_LEARNER

**Audit Logging:**
- PortalService.audit() ghi audit_events
- Được gọi từ AdminService, InstructorService, PortalService sau các write operations

---

## 5. SERVICE INTERFACE EVALUATION

### 5.1 Current State

**Tất cả service là class cụ thể @Service, không có interface:**
- AuthService
- GameAuthService
- AdminService
- InstructorService
- LearnerService
- GameService
- AdaptiveService
- LearningLogService
- PortalService
- LearnerSessions

### 5.2 Phân Tích Ưu/Nhược Điểm

**Ưu điểm của việc KHÔNG có interface:**
- Đơn giản, ít boilerplate
- Dễ refactoring, không cần đồng bộ interface
- Phù hợp với quy mô hiện tại (10 services)
- Dependency injection trực tiếp, dễ debug

**Nhược điểm của việc KHÔNG có interface:**
- Khó mock trong unit test (nhưng hiện tại dùng integration test với @SpringBootTest)
- Không thể có multiple implementations
- Tight coupling giữa service và consumer
- Khó thay đổi implementation mà không ảnh hưởng consumer

### 5.3 Khi nào CẦN interface?

**Nên tạo interface khi:**
1. Service có business logic phức tạp và cần mock cho unit test
2. Service có thể có multiple implementations (ví dụ: different AI providers cho AdaptiveGateway)
3. Service được inject vào nhiều service khác và cần decouple
4. Service có logic có thể thay đổi implementation trong tương lai

**KHÔNG cần interface khi:**
1. Service là CRUD đơn giản
2. Service chỉ có một implementation rõ ràng
3. Service chỉ được inject vào 1-2 nơi
4. Service chủ yếu delegate đến repository

### 5.4 Đánh giá từng service

| Service | Cần interface? | Lý do |
|---------|----------------|-------|
| AuthService | Không | Đơn giản, chỉ delegate cho AuthenticationManager |
| GameAuthService | Không | Đơn giản, chủ yếu gọi LearnerSessions |
| AdminService | Có | Service lớn (316 lines), logic phức tạp, inject nhiều repository |
| InstructorService | Có | Service lớn (220 lines), logic phức tạp, inject nhiều repository |
| LearnerService | Có | Logic medium, inject PortalService (shared dependency) |
| GameService | Có | Service lớn (224 lines), logic phức tạp (bubble trace validation) |
| AdaptiveService | Có | Có external integration (AdaptiveGateway), có thể có multiple implementations |
| LearningLogService | Có | Logic phức tạp (bubble trace simulation), inject PracticeCatalog |
| PortalService | Có | Service lớn nhất (344 lines), shared service, inject vào nhiều nơi |
| LearnerSessions | Có | Security-critical, có thể cần different token strategies |

### 5.5 Quy tắc đề xuất

**Quy tắc 1: Interface bắt buộc cho**
- Shared services được inject vào ≥3 service khác (PortalService, LearnerSessions)
- Services có external integration (AdaptiveService)
- Services có business logic phức tạp >150 lines (AdminService, InstructorService, GameService, LearningLogService)

**Quy tắc 2: Interface tùy chọn cho**
- Services có logic medium 100-150 lines (LearnerService)
- Services có security-critical logic

**Quy tắc 3: KHÔNG cần interface cho**
- Services đơn giản <100 lines, chỉ CRUD hoặc delegate (AuthService, GameAuthService)

---

## 6. PACKAGE ARCHITECTURE COMPARISON

### 6.1 Layer-based (Hiện tại)

```
edu.algoventure/
├── controller/
├── service/
├── repository/
├── dto/
├── model/
├── config/
├── security/
├── exception/
├── integration/
└── bootstrap/
```

**Ưu điểm:**
- Đơn giản, dễ hiểu cho người mới
- Rõ ràng từng layer làm gì
- Phù hợp với project nhỏ

**Nhược điểm:**
- Feature boundaries không rõ ràng
- Khó xác định dependency giữa các feature
- PortalService là shared service tạo dependency chéo
- DTOs không được nhóm theo feature
- Khi refactor feature phải tìm qua nhiều file trong cùng layer

### 6.2 Feature-based (Đề xuất)

```
edu.algoventure/
├── shared/                    # Shared components
│   ├── config/
│   │   ├── SecurityConfig.java
│   │   ├── ClassroomSecurity.java
│   │   └── OpenApiConfig.java
│   ├── security/
│   │   ├── AccountDetailsService.java
│   │   └── LearnerSessions.java
│   ├── exception/
│   │   ├── ApiException.java
│   │   └── ApiErrors.java
│   ├── model/
│   │   ├── Account.java
│   │   ├── Catalog.java
│   │   ├── BubbleTrace.java
│   │   └── PracticeCatalog.java
│   ├── integration/
│   │   └── AdaptiveGateway.java
│   └── bootstrap/
│       └── SeedData.java
├── portal/                    # Portal (Admin + Instructor)
│   ├── controller/
│   │   ├── AuthController.java
│   │   ├── AdminController.java
│   │   └── InstructorController.java
│   ├── service/
│   │   ├── AuthService.java
│   │   ├── AdminService.java
│   │   ├── InstructorService.java
│   │   └── PortalService.java
│   ├── repository/
│   │   ├── UserRepository.java
│   │   ├── AdminRepository.java
│   │   ├── InstructorRepository.java
│   │   └── PortalRepository.java
│   └── dto/
│       ├── AuthDtos.java
│       ├── AdminDtos.java
│       └── PortalDtos.java
├── learner/                   # Learner classroom
│   ├── controller/
│   │   └── LearnerController.java
│   ├── service/
│   │   └── LearnerService.java
│   ├── repository/
│   │   └── LearnerRepository.java
│   └── dto/
│       └── LearnerDtos.java
├── game/                      # Game progress
│   ├── controller/
│   │   ├── GameAuthController.java
│   │   ├── GameController.java
│   │   ├── AdaptiveController.java
│   │   └── LearningLogController.java
│   ├── service/
│   │   ├── GameAuthService.java
│   │   ├── GameService.java
│   │   ├── AdaptiveService.java
│   │   └── LearningLogService.java
│   ├── repository/
│   │   ├── SessionRepository.java
│   │   ├── GameAuthRepository.java
│   │   ├── GameRepository.java
│   │   ├── AdaptiveRepository.java
│   │   └── LearningLogRepository.java
│   └── dto/
│       ├── GameAuthDtos.java
│       ├── GameDtos.java
│       ├── AdaptiveDtos.java
│       └── LearningLogDtos.java
└── AlgoVentureApplication.java
```

**Ưu điểm:**
- Feature boundaries rõ ràng (portal, learner, game)
- Dễ xác định dependency giữa các feature
- Dễ refactor từng feature độc lập
- DTOs được nhóm theo feature
- Giảm dependency chéo (PortalService nằm trong portal)
- Phù hợp với modular monolith

**Nhược điểm:**
- Cần quản lý shared components cẩn thận
- Một số repository có thể được dùng bởi nhiều feature (ví dụ: UserRepository)
- Cần quy tắc rõ ràng cho shared repository placement

### 6.3 Hybrid Approach (Thực tế hơn)

```
edu.algoventure/
├── shared/                    # Shared components
│   ├── config/
│   ├── security/
│   ├── exception/
│   ├── model/
│   ├── integration/
│   └── bootstrap/
├── auth/                      # Authentication (shared)
│   ├── controller/
│   │   ├── AuthController.java
│   │   └── GameAuthController.java
│   ├── service/
│   │   ├── AuthService.java
│   │   ├── GameAuthService.java
│   │   └── LearnerSessions.java
│   ├── repository/
│   │   ├── UserRepository.java
│   │   ├── SessionRepository.java
│   │   └── GameAuthRepository.java
│   └── dto/
│       ├── AuthDtos.java
│       └── GameAuthDtos.java
├── admin/                     # Admin management
│   ├── controller/
│   │   └── AdminController.java
│   ├── service/
│   │   └── AdminService.java
│   ├── repository/
│   │   └── AdminRepository.java
│   └── dto/
│       └── AdminDtos.java
├── classroom/                 # Classroom management (Instructor + Learner)
│   ├── controller/
│   │   ├── InstructorController.java
│   │   └── LearnerController.java
│   ├── service/
│   │   ├── InstructorService.java
│   │   ├── LearnerService.java
│   │   └── PortalService.java
│   ├── repository/
│   │   ├── InstructorRepository.java
│   │   ├── LearnerRepository.java
│   │   └── PortalRepository.java
│   └── dto/
│       ├── PortalDtos.java
│       └── LearnerDtos.java
├── game/                      # Game progress + Adaptive + Learning Log
│   ├── controller/
│   │   ├── GameController.java
│   │   ├── AdaptiveController.java
│   │   └── LearningLogController.java
│   ├── service/
│   │   ├── GameService.java
│   │   ├── AdaptiveService.java
│   │   └── LearningLogService.java
│   ├── repository/
│   │   ├── GameRepository.java
│   │   ├── AdaptiveRepository.java
│   │   └── LearningLogRepository.java
│   └── dto/
│       ├── GameDtos.java
│       ├── AdaptiveDtos.java
│       └── LearningLogDtos.java
└── AlgoVentureApplication.java
```

**Ưu điểm:**
- Feature grouping hợp lý theo nghiệp vụ thực tế
- Auth tách riêng vì dùng bởi cả portal và game
- Classroom gộp Instructor và Learner vì chia sẻ cùng dữ liệu (classrooms, assignments, quizzes)
- Game gộp Game, Adaptive, Learning Log vì đều liên quan đến learning progress
- Shared components tách rõ ràng

**Nhược điểm:**
- PortalService vẫn nằm trong classroom nhưng được dùng bởi admin (cần import cross-package)
- UserRepository nằm trong auth nhưng được dùng bởi tất cả feature

---

## 7. RECOMMENDED PACKAGE STRUCTURE

### 7.1 Cấu trúc đề xuất (Feature-based với shared)

```
edu.algoventure/
├── AlgoVentureApplication.java
│
├── shared/                    # Shared components
│   ├── config/
│   │   ├── SecurityConfig.java          # Portal security (session, CSRF)
│   │   ├── ClassroomSecurity.java      # Game/Learner security (opaque token)
│   │   ├── OpenApiConfig.java           # Swagger/OpenAPI
│   │   └── LocalPostgresStartup.java    # Local dev utility
│   ├── security/
│   │   ├── AccountDetailsService.java   # UserDetailsService for Spring Security
│   │   └── LearnerSessions.java        # Opaque token management
│   ├── exception/
│   │   ├── ApiException.java           # Domain exception
│   │   └── ApiErrors.java              # Global exception handler
│   ├── model/
│   │   ├── Account.java                # Public account data
│   │   ├── Catalog.java                # Curriculum catalog
│   │   ├── BubbleTrace.java            # Bubble sort simulation
│   │   └── PracticeCatalog.java        # Practice exercises
│   ├── integration/
│   │   └── AdaptiveGateway.java        # AI service HTTP client
│   ├── repository/
│   │   ├── UserRepository.java         # User CRUD (shared across all features)
│   │   ├── JdbcValues.java             # JDBC utility
│   │   └── SeedRepository.java         # Seed data
│   └── bootstrap/
│       └── SeedData.java               # Seed data loader
│
├── auth/                      # Authentication (Portal + Game)
│   ├── controller/
│   │   ├── AuthController.java         # Portal: login, csrf, me
│   │   └── GameAuthController.java     # Game: register, login, logout
│   ├── service/
│   │   ├── AuthService.java            # Portal auth service
│   │   ├── GameAuthService.java        # Game auth service
│   │   └── LearnerSessions.java       # Moved from shared/security
│   ├── repository/
│   │   ├── SessionRepository.java     # Learner sessions
│   │   └── GameAuthRepository.java     # Game registration
│   └── dto/
│       ├── AuthDtos.java              # Portal auth DTOs
│       └── GameAuthDtos.java          # Game auth DTOs
│
├── admin/                     # Admin management
│   ├── controller/
│   │   └── AdminController.java       # /api/admin/**
│   ├── service/
│   │   ├── AdminService.java          # Admin business logic
│   │   └── AdminServiceImpl.java     # Implementation (if using interface)
│   ├── repository/
│   │   └── AdminRepository.java      # Admin queries
│   └── dto/
│       └── AdminDtos.java             # Admin DTOs
│
├── classroom/                 # Classroom management (Instructor + Learner)
│   ├── controller/
│   │   ├── InstructorController.java  # /api/instructor/**
│   │   └── LearnerController.java     # /api/learner/**
│   ├── service/
│   │   ├── InstructorService.java     # Instructor business logic
│   │   ├── InstructorServiceImpl.java
│   │   ├── LearnerService.java        # Learner classroom logic
│   │   ├── LearnerServiceImpl.java
│   │   └── PortalService.java        # Shared classroom/assignment/quiz logic
│   ├── repository/
│   │   ├── InstructorRepository.java  # Instructor queries
│   │   ├── LearnerRepository.java     # Learner queries
│   │   └── PortalRepository.java     # Shared classroom queries
│   └── dto/
│       ├── PortalDtos.java            # Classroom, Assignment, Quiz DTOs
│       └── LearnerDtos.java          # Learner DTOs
│
└── game/                      # Game progress + Adaptive + Learning Log
    ├── controller/
    │   ├── GameController.java        # /api/game/**
    │   ├── AdaptiveController.java    # /api/game/me/practice/**
    │   └── LearningLogController.java # /api/game/me/learning-attempts/**
    ├── service/
    │   ├── GameService.java           # Game progress logic
    │   ├── GameServiceImpl.java
    │   ├── AdaptiveService.java       # Adaptive AI logic
    │   ├── AdaptiveServiceImpl.java
    │   └── LearningLogService.java    # Learning log logic
    │   └── LearningLogServiceImpl.java
    ├── repository/
    │   ├── GameRepository.java       # Game progress queries
    │   ├── AdaptiveRepository.java   # Adaptive recommendation queries
    │   └── LearningLogRepository.java # Learning log queries
    └── dto/
        ├── GameDtos.java              # Game DTOs
        ├── AdaptiveDtos.java          # Adaptive DTOs
        └── LearningLogDtos.java       # Learning log DTOs
```

### 7.2 Trách nhiệm từng package

**shared/** - Components dùng chung toàn hệ thống
- config: Spring configuration (security, OpenAPI, dev utilities)
- security: Security components không thuộc feature cụ thể
- exception: Exception handling
- model: Domain models không phụ thuộc feature
- integration: External HTTP clients
- repository: Repositories dùng chung (UserRepository)
- bootstrap: Seed data

**auth/** - Authentication cho cả Portal và Game
- Portal authentication (session-based)
- Game authentication (opaque token)
- Token management (issue, verify, revoke)

**admin/** - Quản trị hệ thống
- User management
- Algorithm configuration
- Feature toggles
- System settings
- Analytics and export
- Classroom management (admin view)

**classroom/** - Quản lý lớp học (Instructor + Learner)
- Instructor: tạo class, assignment, quiz, materials
- Learner: tham gia class, nộp quiz
- Shared: classroom, assignment, quiz logic

**game/** - Trò chơi và adaptive learning
- Game progress tracking
- Bubble sort challenges
- Adaptive AI recommendations
- Learning interaction logs

### 7.3 Dependency Direction

```
Controller (feature)
    ↓
Service (feature)
    ↓
Repository (feature + shared)
    ↓
Shared (model, exception, security)
```

**Quy tắc:**
- Feature không được import từ feature khác (trừ shared)
- PortalService trong classroom có thể import UserRepository từ shared/repository
- GameService có thể import LearnerSessions từ auth/service
- Không được circular dependency

### 7.4 Placement rules

**Repository placement:**
- UserRepository → shared/repository (dùng bởi tất cả feature)
- SessionRepository, GameAuthRepository → auth/repository
- AdminRepository → admin/repository
- InstructorRepository, LearnerRepository, PortalRepository → classroom/repository
- GameRepository, AdaptiveRepository, LearningLogRepository → game/repository

**Service placement:**
- AuthService, GameAuthService → auth/service
- LearnerSessions → auth/service (moved from shared/security)
- AdminService → admin/service
- InstructorService, LearnerService, PortalService → classroom/service
- GameService, AdaptiveService, LearningLogService → game/service

**DTO placement:**
- AuthDtos, GameAuthDtos → auth/dto
- AdminDtos → admin/dto
- PortalDtos, LearnerDtos → classroom/dto
- GameDtos, AdaptiveDtos, LearningLogDtos → game/dto

---

## 8. NAMING CONVENTIONS

### 8.1 Controller

**Pattern:** `{Feature}Controller`

**Quy tắc:**
- Sử dụng REST mapping theo resource
- Method name: HTTP verb + resource (ví dụ: getAllUsers, createUser, updateUser)
- Request path: `/api/{feature}/{resource}`

**Ví dụ:**
- AdminController → /api/admin/**
- InstructorController → /api/instructor/**
- LearnerController → /api/learner/**
- GameController → /api/game/**

### 8.2 Service

**Pattern:** `{Feature}Service` (interface) và `{Feature}ServiceImpl` (implementation)

**Quy tắc:**
- Interface: `{Feature}Service`
- Implementation: `{Feature}ServiceImpl`
- Method name: verb + noun (ví dụ: createUser, updateUser, getAllUsers)
- Đặt @Service ở implementation, không ở interface

**Ví dụ:**
- AdminService (interface)
- AdminServiceImpl (@Service)

**Nếu không cần interface:**
- `{Feature}Service` (@Service)

### 8.3 Repository

**Pattern:** `{Feature}Repository` hoặc `{Domain}Repository`

**Quy tắc:**
- Sử dụng singular (UserRepository, không UsersRepository)
- Method name: find + {what} (ví dụ: findByEmail, findAllUsers)
- Method query: find + {domain} + {criteria} (ví dụ: findActiveUsersByRole)
- Update methods: update + {what} (ví dụ: updateUser, deleteUser)

**Ví dụ:**
- UserRepository.findByEmail()
- AdminRepository.findAllUsers()
- PortalRepository.findOwnedClass()

### 8.4 Request DTO

**Pattern:** `{Operation}{Resource}` hoặc `{Resource}{Operation}`

**Quy tắc:**
- Tên rõ ràng về ý định (CreateUser, UpdateUser, Login)
- Sử dụng record nếu có thể (Java 14+)
- Validation annotations trên DTO

**Ví dụ:**
- CreateUser, UpdateUser
- Login, Register
- Join (class), Submit (quiz)

### 8.5 Response DTO

**Pattern:** `{Resource}Response` hoặc `{Resource}Dto`

**Quy tắc:**
- Có thể dùng Map<String, Object> nếu response phức tạp
- Không bao gồm password hash
- Định dạng timestamp theo ISO 8601

**Ví dụ:**
- UserResponse
- ClassroomDto
- Hoặc sử dụng Account record hiện tại

### 8.6 Model / Entity

**Pattern:** `{Domain}` (singular)

**Quy tắc:**
- Sử dụng record nếu có thể (immutable)
- Không phụ thuộc Spring annotations
- Domain logic trong model (ví dụ: BubbleTrace)

**Ví dụ:**
- Account (record)
- Catalog (@Component)
- BubbleTrace (final class)

### 8.7 Security Filter

**Pattern:** `{Purpose}Filter` hoặc `{Purpose}Security`

**Quy tắc:**
- Sử dụng @Configuration cho security chain
- Custom filter extend OncePerRequestFilter

**Ví dụ:**
- SecurityConfig (portal)
- ClassroomSecurity (game/learner)
- LearnerSessions (token management)

### 8.8 Configuration

**Pattern:** `{Purpose}Config`

**Quy tắc:**
- Sử dụng @Configuration
- Bean method name: descriptive (ví dụ: securityFilterChain, passwordEncoder)

**Ví dụ:**
- SecurityConfig
- ClassroomSecurity
- OpenApiConfig

### 8.9 Exception

**Pattern:** `{Domain}Exception` hoặc descriptive

**Quy tắc:**
- ApiException cho domain errors
- HTTP status trong exception

**Ví dụ:**
- ApiException (current)
- Có thể thêm: ValidationException, NotFoundException

---

## 9. TRANSACTION MANAGEMENT REVIEW

### 9.1 Current Transaction Management

**@Transactional placement:**
- AdminService: @Transactional ở class level
- InstructorService: @Transactional ở class level
- LearnerService: @Transactional ở class level
- GameService: @Transactional ở class level
- AdaptiveService: @Transactional chỉ ở method recommend()
- LearningLogService: @Transactional ở class level
- PortalService: @Transactional ở class level
- LearnerSessions: @Transactional ở class level
- AuthService: KHÔNG có @Transactional (delegated cho Spring Security)
- GameAuthService: @Transactional ở class level

**Repository:**
- Không có @Transactional ở repository
- Tất cả SQL operations nằm trong transaction của service

### 9.2 Transaction Boundary Analysis

**Quy tắc hiện tại:**
- Transaction bắt đầu ở service layer
- Mỗi service method là một transaction (nếu @Transactional ở class level)
- Multiple repository calls trong cùng service method nằm trong cùng transaction

**Vấn đề:**
- PortalService được inject vào nhiều service khác, mỗi service có @Transactional riêng
- Khi AdminService gọi PortalService.saveClass(), transaction của AdminService bao gồm cả PortalService
- Không rõ ràng khi nào transaction nên rollback

### 9.3 Sử dụng @Transactional(readOnly = true)

**Hiện tại:**
- Không sử dụng @Transactional(readOnly = true)

**Nên dùng cho:**
- Read-only operations (GET endpoints)
- Operations chỉ SELECT, không INSERT/UPDATE/DELETE
- Có thể cải thiện performance với PostgreSQL

**Ví dụ:**
```java
@Transactional(readOnly = true)
public Object allUsers() {
    return repository.findAllUsers(...);
}
```

### 9.4 Transaction Propagation

**Hiện tại:**
- Sử dụng default propagation (REQUIRED)
- Khi service A có @Transactional gọi service B có @Transactional, B join vào transaction của A

**Vấn đề:**
- Không rõ ràng khi nào nên bắt transaction mới
- Không có isolation level rõ ràng

### 9.5 Rollback Behavior

**Hiện tại:**
- RuntimeException trigger rollback (default Spring behavior)
- ApiException extends RuntimeException → trigger rollback
- DataIntegrityViolationException (constraint violation) → trigger rollback

**Đánh giá:**
- Phù hợp với nghiệp vụ hiện tại
- Không cần thay đổi

### 9.6 Checked Exception

**Hiện tại:**
- Không có checked exception trong business logic
- Tất cả exception là RuntimeException

**Đánh giá:**
- Đúng best practice với Spring @Transactional
- Không cần thay đổi

### 9.7 Transaction với External API

**AdaptiveService.recommend():**
- Gọi AdaptiveGateway.recommend() (HTTP client)
- Method có @Transactional
- Nếu HTTP call fail hoặc timeout, transaction rollback

**Vấn đề:**
- HTTP call trong transaction có thể giữ database lock lâu
- Nên cân nhắc gọi HTTP ngoài transaction

**Đề xuất:**
```java
public Object recommend(Authentication auth, Recommend request) {
    // Transaction cho database operations
    var history = loadHistory(auth); // transaction
    var exercises = eligible(auth, request.assignmentId()); // transaction
    
    // HTTP call ngoài transaction
    var result = gateway.recommend(...); // không transaction
    
    // Transaction cho save result
    saveRecommendation(auth, request, result); // transaction
}
```

### 9.8 Concurrency

**Hiện tại:**
- Sử dụng `FOR UPDATE` trong một số query để lock rows
- Ví dụ: SessionRepository.findProfile(), AdminRepository.findUpdateUser(), PortalRepository.findOwnedClass()

**Đánh giá:**
- Phù hợp cho bảo toàn ít nhất một admin active
- Phù hợp cho serialize writes trong classroom
- Có thể gây deadlock nếu không cẩn thận

**Rủi ro:**
- Concurrent updates trên game progress (score, leaderboard)
- Concurrent submissions trong quiz

**Đề xuất:**
- Giữ nguyên FOR UPDATE cho các operations cần serialize
- Sử dụng optimistic locking với version column cho game progress nếu cần
- Cân nhắc sử PostgreSQL advisory locks cho các operations phức tạp

### 9.9 Transaction Boundary Đề xuất

**Quy tắc 1: @Transactional ở class level cho service có cả read và write**
- AdminService, InstructorService, LearnerService, GameService, LearningLogService, PortalService, LearnerSessions, GameAuthService

**Quy tắc 2: @Transactional(readOnly = true) cho read-only methods**
- Trong các service trên, đánh dấu read-only methods với @Transactional(readOnly = true)
- Ví dụ: AdminService.allUsers(), InstructorService.curriculum(), GameService.curriculum()

**Quy tắc 3: @Transactional ở method level cho service chủ yếu read**
- AdaptiveService: chỉ method recommend() có @Transactional

**Quy tắc 4: KHÔNG @Transactional cho service delegate**
- AuthService: delegate cho Spring Security

**Quy tắc 5: External API calls ngoài transaction**
- AdaptiveService.recommend(): tách HTTP call ra khỏi transaction

---

## 10. PORTAL AUTHENTICATION REVIEW

### 10.1 Architecture

**Mechanism:**
- Spring Security với UserDetailsService
- Session-based authentication
- Session cookie (JSESSIONID)
- CSRF protection với XSRF-TOKEN cookie
- Account status và role validation trên mỗi request

**Components:**
- SecurityConfig: Portal security chain
- AccountDetailsService: UserDetailsService implementation
- AuthService: Login logic
- UserRepository: User CRUD

### 10.2 Flow Analysis

**Login flow:**
1. Client gọi GET /api/auth/csrf → nhận XSRF-TOKEN cookie
2. Client gọi POST /api/auth/login với email, password, XSRF-TOKEN header
3. AuthService.login() authenticate với AuthenticationManager
4. Nếu thành công, tạo session, rotate CSRF token
5. Return Account object (không có password hash)

**Request flow (authenticated):**
1. Client gửi request với JSESSIONID cookie và XSRF-TOKEN header
2. SecurityConfig filter chain validate session
3. Custom filter sau AnonymousAuthenticationFilter check:
   - Account status == "Active"
   - Role trong SecurityContext match role trong database
4. Nếu không match, invalidate session và return 401

**Logout flow:**
1. Client gọi POST /api/auth/logout với CSRF token
2. Spring Security invalidate session
3. Clear JSESSIONID và XSRF-TOKEN cookies
4. Return 204 No Content

### 10.3 Security Assessment

**Điểm mạnh:**
- CSRF protection enabled
- Session timeout 8 hours
- HttpOnly cookie
- SameSite=Lax (balance between security và usability)
- Account status validation trên mỗi request
- Role validation trên mỗi request
- Password hash với BCrypt (strength 12)
- Session rotation sau login (changeSessionId)
- CSRF token rotation sau login

**Điểm cần lưu ý:**
- Session timeout 8 giờ có thể dài cho sensitive operations
- Không có rate limiting trên login endpoint
- Không có account lockout sau failed login attempts
- Session fixation protection: có changeSessionId sau login (đúng)

### 10.4 Recommendations

**Giữ nguyên:**
- Session-based authentication
- CSRF protection
- HttpOnly cookie
- SameSite=Lax
- Account status validation
- Role validation

**Có thể cải thiện:**
- Thêm rate limiting trên /api/auth/login
- Thêm account lockout sau N failed attempts (tùy chọn)
- Cân nhắc giảm session timeout cho admin operations (tùy chọn)
- Thêm logging cho failed login attempts

---

## 11. LEARNER AUTHENTICATION REVIEW

### 11.1 Architecture

**Mechanism:**
- Opaque Bearer token (không JWT)
- Token generated với SecureRandom (256-bit entropy)
- Token hashed với SHA-256 trước khi lưu vào database
- Client nhận raw token, server chỉ lưu hash
- Token expiration: 8 hours
- Stateless security chain
- Account status và role validation trong filter

**Components:**
- ClassroomSecurity: Game/Learner security chain (@Order(1))
- LearnerSessions: Token management (issue, verify, revoke)
- SessionRepository: Token persistence
- GameAuthService: Register and login logic

### 11.2 Flow Analysis

**Register flow:**
1. Client gọi POST /api/game/auth/register với email, password, fullName
2. GameAuthService.register() validate password (max 72 bytes UTF-8)
3. Tạo user với role "learner", status "Active"
4. Gọi LearnerSessions.issue() để tạo token
5. Return token, tokenType, expiresIn, expiresAt, account info

**Login flow:**
1. Client gọi POST /api/game/auth/login với email, password
2. GameAuthService.login() authenticate với AuthenticationManager
3. Nếu thành công, gọi LearnerSessions.issue() để tạo token
4. Return token, tokenType, expiresIn, expiresAt, account info

**Token generation:**
1. LearnerSessions.issue() tạo 32 random bytes với SecureRandom
2. Encode với Base64 URL-safe (without padding)
3. Hash với SHA-256
4. Save hash vào learner_sessions với expires_at = now + 8 hours
5. Delete expired tokens trước khi insert
6. Return raw token

**Request flow (authenticated):**
1. Client gửi request với Authorization: Bearer {token} header
2. ClassroomSecurity filter validate token format
3. Gọi LearnerSessions.verify(authorization header)
4. LearnerSessions.verify() hash token và lookup trong database
5. Nếu token hợp lệ và chưa expired, return Account
6. Validate role == "learner" và status == "Active"
7. Set Authentication vào SecurityContext với ROLE_LEARNER
8. Chain tiếp tục đến controller

**Logout flow:**
1. Client gọi POST /api/game/auth/logout với Authorization: Bearer {token}
2. GameAuthService.logout() gọi LearnerSessions.revoke(authorization)
3. LearnerSessions.revoke() delete token hash từ database
4. Return 204 No Content

### 11.3 Security Assessment

**Điểm mạnh:**
- 256-bit entropy (đúng best practice)
- SHA-256 hash (server không lưu raw token)
- Base64 URL-safe encoding
- Token expiration 8 hours
- Immediate logout (delete from database)
- Account status validation
- Role validation
- Stateless (không phụ thuộc session)
- SecureRandom (cryptographically secure)

**Điểm cần lưu ý:**
- Token có thể bị replay nếu bị intercept (nhưng chỉ trong 8 giờ)
- Không có refresh token mechanism
- Không có rate limiting trên register/login
- Không có account lockout sau failed attempts
- Mỗi request require database lookup để validate token

### 11.4 Recommendations

**Giữ nguyên:**
- Opaque token mechanism
- SHA-256 hash
- 256-bit entropy
- 8-hour expiration
- Immediate logout
- Account status validation
- Role validation

**Có thể cải thiện:**
- Thêm rate limiting trên register/login
- Thêm account lockout sau N failed attempts (tùy chọn)
- Cân nhắc thêm refresh token mechanism (tùy chọn, xem section 12)
- Thêm logging cho failed authentication attempts

---

## 12. OPAQUE TOKEN VS JWT COMPARISON

### 12.1 Opaque Token (Current Implementation)

**Architecture:**
- Server generates random token (256-bit)
- Client stores token
- Server stores SHA-256 hash in database
- Client sends token in Authorization header
- Server validates by looking up hash in database

**Ưu điểm:**
- **Immediate logout:** Delete from database → token invalid immediately
- **Account status validation:** Mỗi request check account status trong database
- **Security:** Server không lưu raw token, chỉ hash
- **Simplicity:** Không cần key management, signing, verification
- **Control:** Server có thể revoke bất kỳ token nào
- **Audit:** Có thể log tất cả active sessions

**Nhược điểm:**
- **Database lookup:** Mỗi request require database query
- **Scalability:** Database load tăng với số lượng request
- **Performance:** Extra latency cho mỗi request
- **Multi-instance:** Cần database shared giữa instances

**Phù hợp với:**
- Quy mô nhỏ-trung bình (<10,000 concurrent learners)
- Yêu cầu immediate logout
- Yêu cầu per-request account status validation
- Hạ tầng database có thể chịu load

### 12.2 JWT (Alternative)

**Architecture:**
- Server signs token với private key
- Token contains claims (userId, role, expiration, etc.)
- Client stores token
- Client sends token in Authorization header
- Server verifies signature with public key

**Ưu điểm:**
- **Performance:** Không cần database lookup cho validation
- **Scalability:** Stateless, scale horizontally dễ dàng
- **Latency:** Giảm latency cho mỗi request
- **Standard:** Widely adopted, many libraries

**Nhược điểm:**
- **Logout không immediate:** Token valid cho đến expiration trừ khi:
  - Sử dụng denylist (cần database lookup)
  - Short expiration + refresh token (phức tạp hơn)
  - Token versioning (cần database lookup)
- **Account status validation:** Không thể validate account status trên mỗi request trừ khi:
  - Short expiration (ví dụ: 5-15 phút)
  - Denylist check (cần database lookup)
  - Embed status trong token (stale nếu status thay đổi)
- **Key management:** Cần quản lý signing key, rotation
- **Complexity:** Phức tạp hơn opaque token

**Phù hợp với:**
- Quy mô lớn (>10,000 concurrent learners)
- High-throughput requirements
- Không yêu cầu immediate logout
- Chấp nhận short-lived access tokens (5-15 phút)

### 12.3 Architecture với JWT (nếu chọn)

**Components cần thêm:**
- JwtEncoder và JwtDecoder (Spring Security OAuth2 Resource Server)
- Signing key (RSA hoặc HMAC-SHA)
- Refresh token mechanism (nếu cần long-lived session)
- Denylist (nếu cần immediate logout)
- Token versioning (nếu cần account status validation)

**Migration path:**
1. Thêm JWT dependencies (spring-boot-starter-oauth2-resource-server)
2. Tạo JwtEncoder/Decoder configuration
3. Cập nhật ClassroomSecurity để verify JWT thay vì opaque token
4. Cài đặt refresh token flow (nếu cần)
5. Cài đặt denylist (nếu cần immediate logout)
6. Migrate existing sessions hoặc force re-login

**Complexity:**
- Thêm ~200-300 lines code
- Key management complexity
- Refresh token flow complexity
- Testing overhead

### 12.4 Trade-off Analysis cho AlgoVenture

**Yêu cầu nghiệp vụ hiện tại:**
- Immediate logout: **CÓ** (LearnerSessions.revoke() delete immediately)
- Account status validation: **CÓ** (mỗi request check status)
- Token expiration: 8 hours
- Quy mô dự kiến: Không rõ từ source code, nhưng có vẻ small-medium
- Multi-instance: Không rõ từ source code

**Đánh giá:**
- Nếu immediate logout và account status validation là bắt buộc → **Opaque token phù hợp hơn**
- Nếu quy mô lớn và high-throughput là ưu tiên → **JWT phù hợp hơn**
- Nếu có thể chấp nhận short-lived token (5-15 phút) + refresh token → **JWT có thể cân nhắc**

### 12.5 Recommendation

**GIỮ NGUYÊN OPAQUE TOKEN**

**Lý do:**
1. **Immediate logout là yêu cầu nghiệp vụ quan trọng:** Teacher/Admin có thể cần revoke learner session ngay lập tức
2. **Account status validation trên mỗi request:** Nếu learner bị suspend, cần chặn access ngay lập tức
3. **Performance hiện tại chấp nhận được:** Database lookup cho mỗi request không phải là bottleneck ở quy mô hiện tại
4. **Simplicity:** Opaque token đơn giản hơn, ít code hơn, ít error-prone
5. **Migration cost:** Chuyển sang JWT tốn nhiều effort, testing, và risk
6. **No JWT dependency hiện tại:** Project chưa có JWT dependency, thêm dependency tăng complexity

**Khi nào nên chuyển sang JWT:**
- Quy mô tăng lên >10,000 concurrent learners
- Database load trở thành bottleneck
- Có yêu cầu high-throughput low-latency
- Có thể chấp nhận compromise:
  - Short-lived access token (5-15 phút)
  - Refresh token flow
  - Account status validation không immediate (chấp nhận stale trong 5-15 phút)
  - Logout không immediate (chấp nhận token valid đến expiration)

---

## 13. FINAL ARCHITECTURE RECOMMENDATION

### 13.1 Package Structure

**Chọn: Feature-based với shared (Section 7.1)**

**Lý do:**
- Feature boundaries rõ ràng (auth, admin, classroom, game)
- Phù hợp với modular monolith
- Dễ refactor từng feature độc lập
- Giảm dependency chéo
- DTOs được nhóm theo feature

### 13.2 Service Interface Strategy

**Quy tắc (Section 5.5):**
- **Interface bắt buộc cho:** PortalService, LearnerSessions, AdminService, InstructorService, GameService, AdaptiveService, LearningLogService
- **Interface tùy chọn cho:** LearnerService
- **KHÔNG interface cho:** AuthService, GameAuthService

**Lý do:**
- Shared services cần interface để decouple
- Services lớn (>150 lines) cần interface để testability
- Services đơn giản không cần interface

### 13.3 Transaction Strategy

**Quy tắc (Section 9.9):**
- @Transactional ở class level cho services có cả read và write
- @Transactional(readOnly = true) cho read-only methods
- @Transactional ở method level cho AdaptiveService.recommend()
- External API calls ngoài transaction
- Giữ nguyên FOR UPDATE cho serialize operations

### 13.4 Authentication Architecture

**Giữ nguyên:**
- Portal: Session-based với CSRF
- Game/Learner: Opaque token (KHÔNG chuyển JWT)

**Lý do:**
- Immediate logout và account status validation là yêu cầu nghiệp vụ quan trọng
- Performance hiện tại chấp nhận được
- Simplicity quan trọng hơn performance ở quy mô hiện tại

### 13.5 Dependency Direction

**Quy tắc:**
- Feature → Shared (OK)
- Feature → Feature (KHÔNG, trừ qua shared)
- Shared → Feature (KHÔNG)

**Ví dụ:**
- admin/service có thể import shared/repository/UserRepository
- admin/service KHÔNG được import classroom/service/PortalService (nếu cần, chuyển PortalService sang shared)
- game/service có thể import auth/service/LearnerSessions

---

## 14. REFACTORING ROADMAP

### Phase 1: Baseline (Planning)

**Mục tiêu:**
- Document current state
- Identify all files and dependencies
- Verify API contracts
- Verify database schema
- Verify tests pass

**Steps:**
1. Chạy tất cả tests hiện tại: `./mvnw test`
2. Ghi lại API contracts từ Swagger/OpenAPI
3. Ghi lại database schema từ Flyway migrations
4. Document dependency graph giữa các service
5. Create branch `refactor/package-structure`

**Files affected:** Không có file thay đổi

**Risks:** Không có

**Completion criteria:**
- Tất cả tests pass
- API contracts documented
- Database schema documented
- Dependency graph documented

### Phase 2: Create New Package Structure

**Mục tiêu:**
- Create new package structure
- Không thay đổi code, chỉ di chuyển file

**Steps:**
1. Create directories:
   - shared/config, shared/security, shared/exception, shared/model, shared/integration, shared/repository, shared/bootstrap
   - auth/controller, auth/service, auth/repository, auth/dto
   - admin/controller, admin/service, admin/repository, admin/dto
   - classroom/controller, classroom/service, classroom/repository, classroom/dto
   - game/controller, game/service, game/repository, game/dto
2. Move files theo mapping trong Section 7.1
3. Update package declarations
4. Update imports

**Files affected:** Tất cả Java files (~45 files)

**Risks:**
- Import errors
- Circular dependencies
- Tests fail

**Completion criteria:**
- Compilation successful
- Tất cả imports đúng
- Không circular dependencies

### Phase 3: Fix Imports and Dependencies

**Mục tiêu:**
- Fix import errors sau khi di chuyển file
- Resolve cross-package dependencies

**Steps:**
1. Fix imports trong mỗi file
2. Resolve PortalService placement (để trong classroom/service, import UserRepository từ shared/repository)
3. Resolve LearnerSessions placement (để trong auth/service)
4. Verify không circular dependencies
5. Chạy tests

**Files affected:** Tất cả Java files

**Risks:**
- Circular dependencies chưa phát hiện
- Logic thay đổi vô ý

**Completion criteria:**
- Compilation successful
- Tất cả tests pass
- Không circular dependencies

### Phase 4: Add Service Interfaces

**Mục tiêu:**
- Create interfaces cho services cần interface
- Move implementation to *Impl classes

**Steps:**
1. Create interfaces:
   - PortalService → PortalService + PortalServiceImpl
   - LearnerSessions → LearnerSessions + LearnerSessionsImpl
   - AdminService → AdminService + AdminServiceImpl
   - InstructorService → InstructorService + InstructorServiceImpl
   - GameService → GameService + GameServiceImpl
   - AdaptiveService → AdaptiveService + AdaptiveServiceImpl
   - LearningLogService → LearningLogService + LearningLogServiceImpl
2. Move implementation logic to *Impl classes
3. Update all injection points to inject interface
4. Chạy tests

**Files affected:** ~14 files (7 interfaces + 7 implementations + injection points)

**Risks:**
- Injection errors
- Logic thay đổi vô ý

**Completion criteria:**
- Compilation successful
- Tất cả tests pass
- Injection works correctly

### Phase 5: Add @Transactional(readOnly = true)

**Mục tiêu:**
- Optimize read-only operations với @Transactional(readOnly = true)

**Steps:**
1. Identify read-only methods trong mỗi service
2. Add @Transactional(readOnly = true) cho read-only methods
3. Remove @Transactional từ class level nếu method support read và write
4. Chạy tests

**Files affected:** ~10 service files

**Risks:**
- Sai nhận diện read-only operations
- Transaction behavior thay đổi

**Completion criteria:**
- Tất cả tests pass
- Read-only operations optimized

### Phase 6: Extract External API Call from Transaction

**Mục tiêu:**
- Tách AdaptiveGateway HTTP call ra khỏi transaction

**Steps:**
1. Refactor AdaptiveService.recommend() để tách HTTP call
2. Transaction cho load history và save result
3. HTTP call nằm ngoài transaction
4. Chạy tests

**Files affected:** AdaptiveService.java (~10 lines thay đổi)

**Risks:**
- Logic thay đổi
- Tests fail

**Completion criteria:**
- Tất cả tests pass
- HTTP call nằm ngoài transaction

### Phase 7: Update Documentation

**Mục tiêu:**
- Update README.md với package structure mới
- Update INTEGRATION.md nếu cần
- Document architecture decisions

**Steps:**
1. Update README.md với package structure mới
2. Document service interface rules
3. Document transaction rules
4. Document authentication architecture
5. Update code comments nếu cần

**Files affected:** README.md, INTEGRATION.md

**Risks:** Không có

**Completion criteria:**
- Documentation updated
- Package structure documented

### Phase 8: Quality Assurance

**Mục tiêu:**
- Verify tất cả functionality vẫn hoạt động
- Run integration tests
- Manual testing nếu cần

**Steps:**
1. Chạy tất cả tests: `./mvnw test`
2. Manual test:
   - Portal login/logout
   - Game register/login/logout
   - Admin operations
   - Instructor operations
   - Learner operations
   - Game progress
3. Verify Swagger documentation

**Files affected:** Không có

**Risks:** Không có

**Completion criteria:**
- Tất cả tests pass
- Manual testing successful
- Swagger documentation correct

### Phase 9: Merge and Deploy

**Mục tiêu:**
- Merge refactor branch to main
- Deploy to staging
- Monitor for issues

**Steps:**
1. Code review
2. Merge to main
3. Deploy to staging
4. Monitor logs and metrics
5. Deploy to production sau staging verified

**Files affected:** Không có

**Risks:**
- Deployment issues
- Runtime errors

**Completion criteria:**
- Staging successful
- Production successful
- No critical issues

---

## 15. TESTING STRATEGY

### 15.1 Current Tests

**Integration tests hiện tại:**
- PortalIntegrationTest (463 lines)
- LearnerIntegrationTest (90 lines)
- AdaptiveGatewayTest
- AdaptiveIntegrationTest
- BubbleInteractionIntegrationTest
- SharedGameIntegrationTest
- TreeIntegrationTest

**Coverage:**
- Portal authentication (login, logout, CSRF, roles)
- Admin operations (user management, class enrollment)
- Instructor operations (class, assignment, quiz, material)
- Learner operations (class membership, quiz submission)
- Game authentication (register, login, logout)
- Bubble sort interactions
- Adaptive AI integration

### 15.2 Testing sau Refactor

**Giữ nguyên:**
- Tất cả integration tests hiện tại
- Test coverage không giảm

**Cần thêm:**
- Unit tests cho service interfaces (nếu thêm interfaces)
- Tests cho @Transactional(readOnly = true) behavior
- Tests cho external API call isolation (AdaptiveService)

### 15.3 Portal Authentication Tests

**Current coverage:**
- Login success/failure
- CSRF token flow
- Logout
- Role authorization (admin vs instructor)
- Session invalidation sau account suspend

**Recommendations:**
- Giữ nguyên
- Thêm test cho rate limiting (nếu implement)
- Thêm test cho account lockout (nếu implement)

### 15.4 Learner Authentication Tests

**Current coverage:**
- Register success/failure
- Login success/failure
- Token validation
- Logout (token revocation)
- Invalid token
- Expired token

**Recommendations:**
- Giữ nguyên
- Thêm test cho token entropy (đảm bảo 256-bit)
- Thêm test cho token hash (đảm bảo SHA-256)
- Thêm test cho rate limiting (nếu implement)

### 15.5 Business Logic Tests

**Current coverage:**
- Classroom creation and validation
- Assignment creation and configuration
- Quiz creation and validation
- Material upload/download
- Quiz submission and scoring
- Game progress tracking
- Bubble sort challenge validation
- Adaptive recommendation flow

**Recommendations:**
- Giữ nguyên
- Thêm unit tests cho complex business logic (ví dụ: prerequisite validation trong AdminService.configure())
- Thăn unit tests cho BubbleTrace simulation

### 15.6 Database Tests

**Current coverage:**
- JdbcTemplate mapping
- SQL parameterization
- Integration tests với H2 in-memory

**Recommendations:**
- Giữ nguyên
- Cân nhắc thêm integration tests với PostgreSQL (nếu cần verify PostgreSQL-specific behavior)

### 15.7 Regression Tests

**Sau refactor:**
- Chạy tất cả integration tests
- Manual testing của critical flows:
  - Portal login/logout
  - Game register/login/logout
  - Admin create user
  - Instructor create class
  - Learner join class
  - Game complete lesson
- Verify API contracts không thay đổi (Swagger)

---

## 16. RISKS AND MITIGATION

### 16.1 Package Refactor Risks

**Risk 1: Import errors sau khi di chuyển file**
- **Mitigation:** Di chuyển từng feature một, chạy test sau mỗi feature
- **Mitigation:** Sử dụng IDE refactor tools (IntelliJ "Move" refactor)

**Risk 2: Circular dependencies chưa phát hiện**
- **Mitigation:** Check dependency graph trước khi refactor
- **Mitigation:** Sử dụng tool như jdeps hoặc IntelliJ dependency analyzer
- **Mitigation:** Chạy compilation sau mỗi move

**Risk 3: Tests fail sau refactor**
- **Mitigation:** Chạy test sau mỗi phase
- **Mitigation:** Giữ nguyên test code, chỉ update imports

### 16.2 Service Interface Risks

**Risk 1: Injection errors sau khi tách interface**
- **Mitigation:** Cập nhật tất cả injection points cùng lúc
- **Mitigation:** Chạy test sau khi thêm mỗi interface

**Risk 2: Logic thay đổi vô ý khi move implementation**
- **Mitigation:** Sử dụng IDE refactor tools
- **Mitigation:** Review diff sau khi move

### 16.3 Transaction Refactor Risks

**Risk 1: @Transactional(readOnly = true) sai nhận diện**
- **Mitigation:** Review kỹ từng method
- **Mitigation:** Chạy test sau khi thay đổi

**Risk 2: External API call tách ra khỏi transaction thay đổi behavior**
- **Mitigation:** Unit test riêng cho AdaptiveService
- **Mitigation:** Review logic kỹ trước khi refactor

### 16.4 Deployment Risks

**Risk 1: Runtime errors sau deploy**
- **Mitigation:** Deploy to staging trước
- **Mitigation:** Monitor logs và metrics
- **Mitigation:** Rollback plan sẵn sàng

**Risk 2: Performance regression**
- **Mitigation:** Benchmark trước và sau refactor
- **Mitigation:** Monitor database load sau deploy

### 16.5 General Mitigation

**Mitigation 1: Feature flags**
- Không cần (không có feature flag mechanism)

**Mitigation 2: Rollback plan**
- Giữ branch cũ (trước refactor)
- Git revert nếu cần

**Mitigation 3: Incremental deployment**
- Deploy từng phase
- Monitor sau mỗi phase

---

## 17. DECISIONS REQUIRING APPROVAL

### 17.1 Package Structure

**Decision:** Chọn feature-based với shared (Section 7.1)

**Alternatives:**
- Giữ nguyên layer-based
- Feature-based thuần túy
- Hybrid approach

**Recommendation:** Feature-based với shared

**Reason:**
- Feature boundaries rõ ràng
- Phù hợp modular monolith
- Dễ refactor từng feature

**Approval needed:** [ ] Approved / [ ] Rejected / [ ] Need discussion

### 17.2 Service Interface Strategy

**Decision:** Interface cho shared services và large services (Section 5.5)

**Interfaces to create:**
- PortalService
- LearnerSessions
- AdminService
- InstructorService
- GameService
- AdaptiveService
- LearningLogService

**No interface for:**
- AuthService
- GameAuthService

**Approval needed:** [ ] Approved / [ ] Rejected / [ ] Need discussion

### 17.3 Transaction Strategy

**Decision:** @Transactional(readOnly = true) cho read-only methods (Section 9.9)

**Approval needed:** [ ] Approved / [ ] Rejected / [ ] Need discussion

### 17.4 Authentication Architecture

**Decision:** GIỮ NGUYÊN opaque token, KHÔNG chuyển JWT (Section 12.5)

**Reason:**
- Immediate logout là yêu cầu nghiệp vụ quan trọng
- Account status validation trên mỗi request
- Performance hiện tại chấp nhận được
- Simplicity quan trọng hơn

**Approval needed:** [ ] Approved / [ ] Rejected / [ ] Need discussion

### 17.5 Refactor Timeline

**Decision:** Chia thành 9 phases (Section 14)

**Estimated effort:** 2-3 days (bao gồm testing)

**Approval needed:** [ ] Approved / [ ] Rejected / [ ] Need discussion

### 17.6 Testing Strategy

**Decision:** Giữ nguyên integration tests, thêm unit tests cho service interfaces

**Approval needed:** [ ] Approved / [ ] Rejected / [ ] Need discussion

---

## 18. SUMMARY

### 18.1 Current Architecture Assessment

**Strengths:**
- Layer-based architecture rõ ràng
- Transaction management tốt với @Transactional
- Two-factor authentication (Portal session + Game opaque token)
- Repository chỉ chứa SQL, không business logic
- Exception handling thống nhất
- Integration tests tốt

**Weaknesses:**
- Feature boundaries không rõ ràng
- PortalService là shared service tạo dependency chéo
- Không có service interface
- Một số service khá lớn
- @Transactional(readOnly = true) không được sử dụng

### 18.2 Proposed Changes

**Package structure:**
- Chuyển từ layer-based sang feature-based với shared
- Tạo packages: shared, auth, admin, classroom, game

**Service interfaces:**
- Thêm interfaces cho 7 services (PortalService, LearnerSessions, AdminService, InstructorService, GameService, AdaptiveService, LearningLogService)
- Giữ 2 services không interface (AuthService, GameAuthService)

**Transaction management:**
- Thêm @Transactional(readOnly = true) cho read-only methods
- Tách external API call ra khỏi transaction

**Authentication:**
- GIỮ NGUYÊN opaque token (KHÔNG chuyển JWT)

### 18.3 Files Affected

**Total files:** ~45 Java files

**Breakdown:**
- Controllers: 9 files (di chuyển)
- Services: 10 files (di chuyển + 7 interfaces + 7 implementations)
- Repositories: 12 files (di chuyển)
- DTOs: 7 files (di chuyển)
- Config: 4 files (di chuyển)
- Security: 2 files (di chuyển)
- Exception: 2 files (di chuyển)
- Model: 4 files (di chuyển)
- Integration: 1 file (di chuyển)
- Bootstrap: 1 file (di chuyển)

### 18.4 Estimated Effort

**Phase 1 (Baseline):** 0.5 day
**Phase 2 (Create package structure):** 1 day
**Phase 3 (Fix imports):** 0.5 day
**Phase 4 (Add interfaces):** 0.5 day
**Phase 5 (Add @Transactional):** 0.5 day
**Phase 6 (Extract external API):** 0.5 day
**Phase 7 (Update docs):** 0.5 day
**Phase 8 (QA):** 0.5 day
**Phase 9 (Deploy):** 0.5 day

**Total:** 4-5 days

### 18.5 Next Steps

1. Review và approve decisions trong Section 17
2. Create branch `refactor/package-structure`
3. Bắt đầu Phase 1 (Baseline)
4. Thực hiện từng phase theo roadmap
5. Merge và deploy sau khi tất cả tests pass

---

**Document prepared by:** Senior Java Backend Architect  
**Date:** 2026-11-06  
**Version:** 1.0
