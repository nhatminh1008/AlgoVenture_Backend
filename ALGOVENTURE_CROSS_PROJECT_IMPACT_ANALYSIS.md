# Cross-project impact and implementation contract

Ngày: 02/12/2026. Nhánh triển khai hiện tại: main của cả ba repository.

## Phạm vi và hợp đồng

| Thay đổi | Backend | ADMIN_UI | Unity | Database |
|---|---|---|---|---|
| Độ khó mở sẵn | Kiểm tra khi cấp đề cá nhân: Easy mở Easy, Medium mở Easy/Medium, Hard mở cả ba. Kết quả thực đã xác minh tiếp tục mở mức kế tiếp | Đổi nhãn Initially unlocked difficulty; giữ field difficulty | Mở các mức thấp hơn; không đánh dấu hoàn thành giả | Đọc cấu hình/proof/completion hiện có |
| Unpublished | Giữ chặn cấp đề; thông báo từ bài từng chơi đang Unpublished | Giữ Published/Unpublished hiện tại | Hiện thông báo giữ tiến độ, dừng mở lượt mới; polling hiện có | Không xóa attempt/award/history |
| Username/Email | Chuẩn hóa, kiểm tra unique Username lúc tạo; chặn đổi định danh sau tạo ở profile/Game API | Tạo, xem, tìm Username; copy hai định danh read-only | Giữ đăng nhập Email/Username hiện tại; định danh không sửa được | Username đã tồn tại từ V33; giữ NULL của tài khoản cũ |
| Deactivate | Giữ API/audit/guard hiện có; giữ API Suspended tương thích | Bỏ Lock/Unlock tài khoản; dùng dialog xác nhận có loading/error | Giữ thu hồi phiên và thông báo hiện tại | Không chuyển đổi trạng thái cũ |
| Nhãn audit | Không đổi action code đã lưu | Map VN/EN, fallback human-readable | Không ảnh hưởng | Không sửa log cũ |
| Archive/Restore lớp | Dùng archivedAt và API lock/unlock hiện có; kiểm tra read-only/ownership | Đổi tên Archive/Restore, dialog rõ tác dụng | Thông báo owner/enrolled, đọc lịch sử, chặn thao tác khi archive; refresh sau restore | Giữ thành viên/quiz/assignment/kết quả |

Thông báo thêm kind `lesson_unpublished`, `classroom_archived` và trường title tùy chọn; giữ cấu trúc/kind cũ. Endpoint thông báo hiện có được cho phép cho các vai trò game Active, nhưng truy vấn lớp chỉ trả lớp tham gia hoặc do chính Instructor sở hữu. Không mở các API Learner còn lại cho vai trò khác.

Username: người dùng xác nhận tùy chọn khi Admin tạo mới, cả UI và Backend. Backend giữ tương thích payload cũ không có Username; nếu có phải hợp lệ và duy nhất. Không tự backfill tài khoản cũ. Có thể lập migration riêng sau khi thống kê NULL/collision trên bản sao và được duyệt.

## Thứ tự, kiểm tra và rollback

1. Backend: định danh, gate độ khó cá nhân, thông báo và kiểm tra archive. Unit/integration test success + denied + dữ liệu giữ nguyên.
2. ADMIN_UI: Username/copy, dialog Deactivate/Archive, nhãn độ khó/audit VN/EN. Build, lint, test, kiểm tra giao diện thực.
3. Unity: picker, thông báo, đồng bộ archive. Edit Mode, Play Mode và API thực trên PostgreSQL riêng.
4. Kiểm tra không thay đổi .env/DB gốc/migration; fetch lại ba repo; chỉ commit/push các file thuộc phạm vi nếu các kiểm tra cần thiết đạt. Conflict phải báo trước khi xử lý.

Rollback: revert các commit ứng dụng theo từng repo; không rollback/xóa dữ liệu PostgreSQL. Không cần migration mới, không repair Flyway, không thay đổi lịch sử migration. API legacy và dữ liệu cũ được giữ.

## Môi trường và giới hạn

Chỉ dùng PostgreSQL localhost riêng, API/Portal cổng riêng. Không khởi động cấu hình trỏ DB gốc. Không đưa secret, generated files hoặc bản sao dữ liệu vào Git. Kết quả kiểm tra và mã commit sẽ ghi trong báo cáo cuối; chưa có kết luận PASS tại bước thiết kế.

## Bổ sung checklist sau đồng bộ

Tên bài giữ contract hiện có: bắt buộc, tối đa 100 ký tự, trim; chỉ thêm validation/feedback tại field trên ADMIN_UI và test API, không thay đổi DTO hoặc DB. Thông báo lớp dùng component EN/VN chung cho chi tiết/sửa lớp Instructor, nguồn trạng thái vẫn là `archivedAt`. Không thêm API hoặc luồng nghiệp vụ mới cho hai bổ sung này. V67 là thay đổi log/ngày từ remote đã có, không do nhiệm vụ tạo hoặc sửa; đã kiểm tra trên DB riêng.

## Hợp nhất validation thời gian và múi giờ

Backend 0e8ce63 giữ validation thời gian số nguyên theo range hiện có; ADMIN_UI 58a5e3a giữ parse/field errors của thời gian. Cộng validation tên/trim và selector độ khó của local, không bỏ một trong hai luồng. Unity 61ac768 giữ VietnamTime và bố cục Stack cùng notification/gate local. Không thêm endpoint hoặc migration cho lần hợp nhất này. Tất cả thay đổi được kiểm thử lại trước push.
