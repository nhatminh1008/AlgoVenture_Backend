# Review trước push — 02/12/2026

Đã hợp nhất đủ ba remote và conflict đã báo. Source nền: Backend `0e8ce63`, ADMIN_UI `58a5e3a`, Unity `61ac768`.

## Gate kiểm thử

| Phần | Kết quả sau pull/hợp nhất cuối |
|---|---|
| Backend clean verify | 669 test, 0 failure/error, 24 opt-in AI/Redis skipped; BUILD SUCCESS |
| AccountAvailabilityIntegrationTest | 20/20, gồm gate độ khó, định danh, feed/archive và validation tên bài |
| ADMIN_UI | Build/lint đạt; 58 test đạt, 1 skipped |
| Unity Edit Mode | 402/402 đạt |
| Unity Play Mode | 194/194 ca phân biệt đạt: 193 không đồ họa + 1 raycast chạy riêng có rendering; gồm scene/Stack/telemetry và E2E API thật |
| API QA | /api/health UP, Flyway/Hibernate validate đạt; V67 checksum 1910137734, chỉ chạy trên DB riêng |
| Portal thật | Tên rỗng/khoảng trắng bị chặn tại field; 42.5 giây báo lỗi số nguyên từ Backend; 300 giây lưu được; giữ chọn độ khó, Published/Unpublished |
| Đăng nhập lại | Learner giữ điểm, sao và completion Bubble; lịch sử lớp/1 thành viên/1 bài giao giữ qua Archive/Restore |

## Scope

- Backend: gate độ khó cá nhân, định danh bất biến/khởi tạo Username, notification feed, lịch sử lớp Instructor, test/fixture và báo cáo.
- ADMIN_UI: validation tên bài, giữ validation thời gian vừa pull, Username/copy, dialog Deactivate/Archive/Restore, nhãn audit/độ khó, thông báo Instructor, test liên quan.
- Unity: picker, notification/refresh lớp/chặn thao tác, Username view/copy, localization và Edit/Play tests; giữ múi giờ/Stack của remote.
- Không stage .env, runtime, backup, fixture, credential, log/JAR/build output, .artifacts/output hoặc metadata Editor tự sinh.
- Không thêm/sửa migration; V67 từ remote được giữ nguyên. Giữ Sandbox offline, ID bài học, công thức điểm và dữ liệu cũ.

## Chốt Git

Đối chiếu hash local/.env, quét credential prefix và diff đúng manifest. Fetch lần cuối, chỉ stage file đã review; commit/push main bình thường, không force. Báo cáo mã commit và kết quả remote thực trong ALGOVENTURE_GITHUB_PUSH_REPORT.md. Nếu remote có thay đổi chưa kiểm thử mới, phải đánh giá trước khi push.
