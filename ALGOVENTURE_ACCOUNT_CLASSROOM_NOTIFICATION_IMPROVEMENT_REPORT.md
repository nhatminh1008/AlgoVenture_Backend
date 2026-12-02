# Account, Classroom và Notification — báo cáo triển khai

Ngày 02/12/2026. Phạm vi: Backend, ADMIN_UI và Unity; giữ nhánh main hiện tại. Trạng thái phát hành và commit được ghi riêng trong `ALGOVENTURE_GITHUB_PUSH_REPORT.md` sau khi hoàn tất kiểm tra.

## Độ khó mở sẵn

| Admin cấu hình | Mức được chọn ngay | Mức còn lại |
|---|---|---|
| Easy | Easy | Mở theo kết quả thực đã xác minh |
| Medium | Easy, Medium | Hard mở theo kết quả thực |
| Hard | Easy, Medium, Hard | Không cần vượt các mức thấp trước |

Giữ field API `difficulty`, đổi nhãn UI thành **Độ khó mở sẵn / Initially unlocked difficulty**. Unity giữ mức mặc định theo cấu hình, đồng thời cho chọn các mức thấp hơn. Cấu hình mở mức không tạo completion, điểm, sao hoặc cờ đã thắng.

Backend kiểm tra lúc cấp đề cá nhân cho 13 bài có lựa chọn độ khó: Bubble, Selection, Insertion, Merge, Quick, Linear, Binary, Stack Mixed, Queue Mixed, Graph Basics, BFS, DFS, Dijkstra. Không thể bỏ tham số hoặc gọi thẳng API để vượt mức khóa. Cấp đề bài giao vẫn dùng cấu hình bài giao. Các bài chia chặng Linked List/Tree/Matrix giữ nguyên tiến trình chặng.

Bubble Easy có thể ghi nhận completion cấp bài theo nghiệp vụ cũ, nhưng không được dùng completion đó để mở nhầm Hard. Backend đối chiếu proof, receipt và tiến độ khách đã chuyển sang tài khoản; dữ liệu hoàn thành cũ vẫn giữ quyền chơi lại.

## Định danh tài khoản

Theo lựa chọn của người dùng, Username **tùy chọn** khi tạo mới. Có nhập thì dùng quy tắc hiện có: 3–30 ký tự, chữ/số và dấu `.`, `_`, `-`, chuẩn hóa chữ thường và kiểm tra duy nhất.

- Admin tạo, xem, tìm theo Username. Tạo qua UI mặc định Active; không còn lựa chọn Suspended trong form thông thường.
- Email và Username sau tạo đều chỉ xem/copy trên Portal. Unity đổi màn sửa Username thành màn xem/copy.
- Backend chặn sửa Email cho mọi vai trò; chặn thay Username qua profile và `/api/game/auth/username`. Gửi lại cùng định danh vẫn được chấp nhận.
- Kiểm tra Username trước khi cập nhật các thông tin cá nhân để request bị từ chối không thay tên/thông tin khác.
- Tài khoản không có Username tiếp tục đăng nhập bằng Email. Không tự gán Username hoặc thay password, role, trạng thái của tài khoản cũ.

Không cần migration: schema Username và unique constraint đã có từ V33. Nếu cần backfill, bước sau phải thống kê NULL/collision trên bản sao, lập mapping được duyệt rồi mới thực hiện migration riêng; không mở lại khả năng tự sửa định danh cho tài khoản đã tồn tại.

## Deactivate và audit

UI quản lý tài khoản chỉ giữ **Vô hiệu hóa / Deactivate**; bỏ nút Lock/Unlock. Giữ giá trị Suspended, API legacy và lịch sử cũ ở Backend. Quyền Admin, chặn tự vô hiệu hóa và bảo vệ Admin hoạt động cuối cùng được giữ nguyên.

Dialog dùng giao diện AlgoVenture: hiển thị tài khoản đích, giải thích đăng xuất/chặn đăng nhập và giữ dữ liệu; khóa nút khi xử lý, có hủy, toast thành công và lỗi. Không dùng `window.confirm` cho thao tác này.

Mã audit đã lưu không đổi. Overview/Analytics dùng nhãn VN/EN, bao gồm `assignment.deliver`, role change, deactivate, archive/restore và các action hiện có. Mã lạ được tách thành tên đọc được, kể cả tên trùng thuộc tính prototype; không làm hỏng trang.

## Unpublished và lưu trữ lớp

Thông báo dùng endpoint hiện có `GET /api/learner/game-notifications`. Bổ sung hai kind `lesson_unpublished`, `classroom_archived` và trường `title` tùy chọn, giữ các kind/field cũ.

Feed đọc trạng thái hiện tại, không cần bảng notification mới:

1. Bài từng chơi/hoàn thành đang Unpublished → thông báo bài không còn phát hành, tiến độ trước đây vẫn được lưu.
2. Lớp có `archivedAt` → thông báo cho học viên đang tham gia và giảng viên sở hữu lớp.
3. Publish/Restore trở lại → card trạng thái đó không còn trong feed. Không xóa lịch sử.

Chỉ endpoint feed được cho phép cho ba vai trò game Active; các endpoint Learner khác giữ phân quyền hiện có. Truy vấn lớp giới hạn theo thành viên/chủ sở hữu; không trả lớp người khác.

Archive/Restore tái sử dụng `PUT /api/admin/classes/{id}/lock` với `locked=true/false`, giữ contract cũ. UI đổi tên thành Lưu trữ/Khôi phục và giải thích tác dụng. `archivedAt` là nguồn quyết định, không tạo thêm trạng thái trùng lặp.

Unity đồng bộ theo polling 10 giây và khi mở lại/đăng nhập. Lớp lưu trữ vẫn hiển thị lịch sử; không bắt đầu hoặc nộp bài mới. Khi đang nhập quiz, giữ bản nháp trong bộ nhớ và chặn thao tác; không xóa câu trả lời do refresh. Restore tải lại quyền/trạng thái bài giao, vẫn áp dụng hạn nộp và trạng thái đóng của bài.

API Instructor Preview trước đây loại lớp lưu trữ; nay cho chủ lớp đọc snapshot lịch sử kèm cờ read-only. Không cấp đề hoặc ghi kết quả từ preview. Luồng chơi bản đồ của ba vai trò Active và Sandbox khách offline được giữ nguyên.

## Kiểm tra sau pull và hợp nhất cuối

Nguồn đã kiểm thử: Backend `0e8ce63`, ADMIN_UI `58a5e3a`, Unity `61ac768` cùng phần local của nhiệm vụ. Đã hợp nhất 5 đoạn conflict Config theo yêu cầu pull/push: giữ validation thời gian từ main và validation tên bài/cấu hình độ khó local. Không còn conflict.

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

## Đối chiếu checklist

| Mục | Kết quả thực hiện và xác minh |
|---|---|
| Validation tên bài trong Config | Backend đã có `@NotBlank`, tối đa 100 ký tự và trim. UI bổ sung lỗi ngay dưới ô tên cho rỗng/toàn khoảng trắng/quá dài; gửi tên đã trim, không thêm hạn chế chữ/số/ký tự ngoài API. API test null/rỗng/khoảng trắng/101 ký tự trả 400, giữ tên đã lưu; tiếng Việt và 100 ký tự lưu được. |
| 14 — Username khi Admin tạo tài khoản | Đã có ô Username tùy chọn, validate 3–30 ký tự và kiểm tra unique ở Backend; payload cũ không Username vẫn dùng được. Danh sách/tìm kiếm/xác nhận hiển thị Username. |
| 15 — Email/Username bất biến | Profile và account details chỉ hiển thị/copy. Backend từ chối payload đổi định danh, giữ đăng nhập Email cho tài khoản cũ chưa có Username; Unity chỉ xem/copy. |
| 16 — Lock và Deactivate trùng nhau | UI tài khoản chỉ cung cấp Deactivate; bỏ Lock/Unlock thông thường. API/status legacy và audit cũ được giữ để tương thích, không sửa dữ liệu tài khoản cũ. |
| 17 — Dialog Deactivate | Dialog AlgoVenture dùng chung, có tài khoản đích, tác dụng đăng xuất/chặn đăng nhập/giữ lịch sử, Hủy, busy và toast lỗi/thành công. Đã mở/hủy trực tiếp; không dùng `window.confirm`. |
| 18 — Action Analytics | Map VN/EN gồm `user.unlock`, Deactivate, role change và các action hiện có; action lạ có fallback dễ đọc. Không đổi mã audit trong DB. Giữ múi giờ Việt Nam của remote mới. |
| 19 — Thông báo lớp lưu trữ | Admin có xác nhận rõ tác dụng. Instructor có banner EN/VN ở chi tiết lớp và URL sửa lớp: chỉ xem, dữ liệu cũ còn, thao tác bị chặn, liên hệ Admin để khôi phục và hạn nộp vẫn áp dụng. Unity có card thông báo cho Learner/Instructor và chặn thao tác mới; Restore giữ lịch sử. |

## Bảo toàn và giới hạn

- Chỉ dùng PostgreSQL QA localhost:55491, API 18081, Portal 18174; không truy cập DB gốc.
- Hash .env gốc và 128 file local .artifacts/output không đổi. Không commit credential, runtime, backup, log, JAR hoặc database.
- Không thêm/sửa migration của nhiệm vụ; V67 lấy nguyên từ remote. Không repair, reset hoặc force push.
- Unity chạy bằng Editor 6000.6.8f1; metadata/package/font tự sinh đã khôi phục từ backup, giữ version 6000.6.0f1 của repo.
- Google thật tiếp tục để sau; các test AI/Redis opt-in bị skipped không được báo PASS.
- Code và báo cáo được commit/push trên main hiện tại. Kết quả push và commit thực xem ALGOVENTURE_GITHUB_PUSH_REPORT.md.
