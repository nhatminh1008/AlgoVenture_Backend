# Báo cáo User Status và CRUD

## Kết quả đã triển khai

`UserStatus` hiện có bốn giá trị tương thích với dữ liệu/API hiện hữu: `Active`, `Pending`, `Suspended`, và `Deactive`.

- `Active` là trạng thái duy nhất được xác thực.
- `Deactive` là trạng thái soft-delete theo yêu cầu: bản ghi `app_users`, lịch sử học, lớp và audit vẫn được giữ lại.
- Admin có API mới `DELETE /api/admin/users/{userId}`. API trả `204 No Content`, đổi `status` thành `Deactive`, ghi audit event `user.deactivate`, và không gọi thao tác xóa vật lý.
- Khi status đổi khỏi `Active`, các phiên portal còn tồn tại bị từ chối ở request tiếp theo; đăng nhập mới cũng bị từ chối.
- Không thể deactive Admin đang hoạt động cuối cùng.

Flyway migration `V11__add_deactive_user_status.sql` mở rộng `CHECK` constraint trên database đã triển khai. `V1__portal.sql` cũng được cập nhật để database mới có đúng constraint ngay từ đầu.

## API user hiện có

| Mục đích | API | Ghi chú |
|---|---|---|
| Danh sách user | `GET /api/admin/users` | Có, hiện chưa phân trang/lọc. |
| Tạo user | `POST /api/admin/users` | Có validate email, role, status, mật khẩu. |
| Sửa role/status/tên | `PUT /api/admin/users/{userId}` | Có, bảo vệ Admin active cuối cùng. |
| Soft delete | `DELETE /api/admin/users/{userId}` | Mới; chuyển sang `Deactive`, không xoá hàng dữ liệu. |
| Admin sửa chính mình | `PUT /api/admin/me/profile` | Chỉ email, name. |
| Instructor sửa chính mình | `PUT /api/instructor/me/profile` | Chỉ email, name. |
| Admin sửa profile learner | `PUT /api/admin/learners/{learnerId}/profile` | Chỉ áp dụng learner. |

Không có API hard-delete user và không nên bổ sung hard-delete cho nghiệp vụ thông thường.

## CRUD khác đang có

- Admin: classroom/member enrollment, algorithm, feature toggle, settings, analytics/export.
- Instructor: classroom, assignment, quiz, material (upload/download/delete).
- Learner: join/leave classroom, xem/làm assignment, attempts.
- Game/Learning: profile game, challenge/completion, learning log, adaptive recommendations.

## Cải thiện đề xuất tiếp theo

1. Thêm `GET /api/admin/users/{id}` cùng phân trang/filter (`role`, `status`, keyword) cho danh sách user.
2. Thêm API restore rõ ràng, ví dụ `PATCH /api/admin/users/{id}/status` với audit `user.restore`; không dùng `PUT` profile tổng quát cho luồng restore.
3. Thêm cột `deactivated_at` và `deactivated_by` qua migration tiếp theo. Audit event hiện có đáp ứng truy vết cơ bản, nhưng hai cột này giúp truy vấn và báo cáo nhanh hơn.
4. Tách DTO/API đổi quyền, đổi status và đổi tên: role/status là thao tác quản trị nhạy cảm, profile là dữ liệu cá nhân.
5. Không tái sử dụng email của account `Deactive`; dùng restore account cũ để giữ toàn vẹn liên kết và lịch sử.
6. Hoàn tất migration JPA theo từng repository còn JDBC, sau đó xoá JDBC repository đã không còn được gọi.

## Kiểm thử

- `PortalIntegrationTest#adminSoftDeletesUserByChangingStatusToDeactive`: **PASS** — tạo user, soft-delete, xác nhận row còn tồn tại/status `Deactive`, và login bị `401`.
- Flyway trên H2 áp dụng đủ 11 migrations, gồm `V11`, thành công.
- Chạy toàn bộ suite trong môi trường hiện tại gặp 2 lỗi ở `AdaptiveGatewayTest`: test mở local `ServerSocket` nhưng sandbox không cho kết nối (`SocketTimeoutException: Accept timed out`). Đây là giới hạn môi trường test mạng, không liên quan User Status hoặc soft-delete. Các integration test đã chạy trước khi dừng đều pass.
