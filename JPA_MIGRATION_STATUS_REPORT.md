# JPA/Hibernate Migration Status Report

**Ngày kiểm tra:** 09/11/2026  
**Mục tiêu:** giữ nguyên PostgreSQL schema và API contract, chuyển dần persistence sang JPA/Hibernate.

## Kết quả xác minh

```text
Maven test (cache riêng .m2-cache): PASS
39 tests — 0 failures — 0 errors
```

Các test tích hợp Portal, Learner, Game, Bubble, Tree và Adaptive đều pass sau refactor hiện tại.

## Đã chuyển sang JPA/Hibernate

| Domain | Entity/repository JPA | Luồng đã dùng JPA |
|---|---|---|
| Account | `AccountEntity`, `AccountJpaRepository` | login lookup, user create/update/list, game registration, seed account |
| Audit | `AuditEventEntity`, `AuditEventJpaRepository` | audit events |
| Classroom | `ClassroomEntity`, `ClassroomJpaRepository` | đổi instructor, join theo invite code |
| Enrollment | `EnrollmentEntity`, `EnrollmentJpaRepository` | admin enroll/unenroll; learner join/leave |
| Material | `MaterialEntity`, `MaterialJpaRepository` | upload/delete material |
| Assignment | `AssignmentEntity`, `AssignmentJpaRepository` | create/update assignment |
| Quiz | `QuizEntity`, `QuizJpaRepository` | create/update quiz |
| Quiz-material | `QuizMaterialEntity`, `QuizMaterialJpaRepository` | thay material links của quiz |

## Cấu hình an toàn

- `spring.jpa.hibernate.ddl-auto=validate`: Hibernate chỉ xác thực mapping, không tự đổi schema.
- Flyway tiếp tục là cơ chế duy nhất được phép thay đổi database schema.
- `spring.jpa.open-in-view=false`: entity không bị lazy-load ngầm trong controller/serialization.
- `.m2-cache/` là Maven cache riêng của workspace, đã nằm trong `.gitignore`, tránh lỗi file-lock của cache Windows dùng chung.

## Các lỗi migration đã phát hiện và xử lý

1. `app_users.joined` và audit/material/quiz timestamps cần gán tại `@PrePersist`, vì Hibernate gửi giá trị `NULL` thay vì để database default áp dụng.
2. Các luồng JPA ghi rồi JDBC đọc trong cùng transaction cần `saveAndFlush`/`flush` trong giai đoạn chuyển tiếp.
3. Security cần đọc trạng thái account mới nhất để suspend/role change mất hiệu lực ngay.
4. `materials.content` là PostgreSQL `BYTEA`/H2 `VARBINARY`; không dùng `@Lob` vì Hibernate sẽ validate thành BLOB sai schema.
5. Duplicate game registration được kiểm tra trước khi persist, trả `409` domain error mà không làm persistence context lỗi.

## Chưa hoàn tất — không nên gọi là “100% JPA”

Các repository dưới đây vẫn dùng `JdbcTemplate`, chủ yếu là **query đọc/projection phức tạp** và các event/game write model:

- `AdminRepository`
- `AdaptiveRepository`
- `GameRepository`
- `InstructorRepository`
- `LearnerRepository`
- `LearningLogRepository`
- `PortalRepository`
- `SessionRepository`
- `SeedRepository`
- `GameAuthRepository` (không còn được dùng cho đăng ký nhưng vẫn là mã JDBC cũ)

Do đó, code hiện ở trạng thái **hybrid migration đã test**, không phải full replacement. Xóa `spring-boot-starter-jdbc` lúc này sẽ làm hỏng các module trên và Java Flyway migrations V9/V10.

## Điều kiện để hoàn tất 100%

1. Thay toàn bộ read model `Map<String,Object>`/`RowMapper` bằng DTO projection JPA hoặc native query qua `EntityManager`/Spring Data `@Query`.
2. Tạo entity/projection cho game tables: learner profile, practice event, lesson/assignment completion, quiz attempt, bubble challenge, learning attempt/interaction, adaptive recommendation.
3. Xóa hoặc thay thế các JDBC repository nêu trên; bỏ dependency JDBC chỉ khi Java Flyway migrations cũng được refactor để không dùng `JdbcTemplate`.
4. Chạy PostgreSQL Testcontainers ngoài H2 cho các mapping `BYTEA`, timestamp timezone, lock và native query.

## Kết luận

API contract và schema hiện hữu đang được giữ nguyên; toàn bộ automated tests hiện pass. Tuy nhiên, migration sang JPA mới hoàn tất phần transactional write core của Portal. Cần tiếp tục refactor các read-model/game/adaptive logs trước khi có thể xác nhận kiến trúc persistence “hoàn toàn JPA/Hibernate”.
