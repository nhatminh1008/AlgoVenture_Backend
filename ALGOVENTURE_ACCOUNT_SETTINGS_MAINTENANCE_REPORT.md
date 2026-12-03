# Account, Platform Settings và Maintenance — 03–04/12/2026

## Trạng thái triển khai

Đã hoàn thành các chức năng được yêu cầu và các kiểm thử thực tế nêu dưới đây. Feature Flag Notification chỉ audit/đề xuất, không triển khai. Chỉ kiểm thử trên PostgreSQL QA; không chạy vào DB gốc hoặc sửa `.env`.

## Git và bảo vệ local

Đã backup 128 file local có sẵn và hash `.env`, pull fast-forward main: Backend `6af5070` → `8e44676`; ADMIN_UI `a0927e3` → `4629e98`; Unity `91d4002` → `2e86431`. Không conflict hoặc thay đổi tracked chưa commit trước nhiệm vụ. Backup ở runtime local, không đưa vào Git.

Fetch trước phát hành phát hiện Unity có commit mobile mới `4d13a92`. Đã kết thúc Editor, bảo vệ diff/hash 11 file local và fast-forward `2e86431` → `4d13a92`, không conflict, hash các thay đổi local giữ nguyên. Chạy lại Unity trên baseline mới; giữ nguyên các chỉnh sửa mobile của nhóm.

Pull ngay trước phát hành nhận thêm Unity `c37c53c` (font, profile và World Map). Fast-forward không conflict; tạo backup metadata/font mới theo commit này, chạy lại gate Unity trước commit. Không phục hồi font từ baseline cũ đè lên tài nguyên mới.

Backend `6a7d23d` và ADMIN_UI `58fde4c` đã push main thành công. Lần push Unity đầu bị non-fast-forward do remote nhận `95093c2` (panel gợi ý AI). Đã fetch và merge không conflict thành `9ec53f6`, giữ cả audio/localization/AI mới và Maintenance; không force push hoặc sửa lịch sử. Kiểm thử lại bản merge trước lần push tiếp theo.

Trong lượt kiểm thử đó, remote nhận tiếp `deb2277` (animation Bubble/Merge/World Map). Đã giữ test locale bằng commit `f35e39a`, merge không conflict thành `3b722a1` và kiểm tra lại trước push. Mọi merge giữ nguyên các commit của nhóm; không ghi đè hoặc force push.

## Audit và thiết kế ảnh hưởng

| Phần | Hiện trạng | Thiết kế triển khai |
|---|---|---|
| Reactivate | Deactivate có row lock, authVersion và audit; Unlock chỉ dành Suspended | API Admin reactivate riêng, chỉ Deactive → Active, retry Active là no-op; giữ mọi dữ liệu và thu hồi token cũ qua authVersion |
| Email | PasswordResetMail có SMTP/executor và listener AFTER_COMMIT | Tái sử dụng executor/sender; một event cho mỗi transition Deactivate thành công; retry đồng thời được row lock/status guard chặn; không gửi cho thất bại/no-op; log lỗi SMTP, không rollback trạng thái |
| Lesson name | DTO/service/entity vẫn cho đổi | DTO nhận thiếu name để cập nhật cấu hình; legacy name giống tên đang lưu vẫn được; tên khác bị 400 với lỗi field; mapping entity giữ tên cũ; UI chỉ hiển thị |
| Platform name | Settings cho đổi và client đọc tên trong DB | UI bỏ input; server dùng tên chính thức AlgoVenture, giữ nguyên giá trị DB cũ; reject request đổi tên, giữ payload legacy không đổi tương thích |
| Maintenance | Chỉ bool trong system_settings; Unity polling và trả về map, chưa có màn riêng hoặc API gate | Mở rộng metadata bằng migration mới; API trạng thái không cache, gate ở request Backend; trả 503/MAINTENANCE có lý do/thời gian; Admin API/auth/logout/config/trạng thái vẫn hoạt động |
| Unity đang chơi | RefreshAccess 10 giây; chưa có Maintenance Screen | Đồng bộ qua settings và phản hồi 503; màn bảo trì riêng chặn input/đồng hồ/scene, giữ session và queue/attempt; hết bảo trì refresh rồi về màn chính, không tự tiếp tục lượt cũ |

Lý do bảo trì bắt buộc khi bật, tối đa 500 ký tự. Thời điểm bắt đầu/người thực hiện lấy từ server. Giờ kết thúc dự kiến tùy chọn, không suy đoán. Metadata trạng thái public không lộ tài khoản Admin.

SMTP hiện không có delivery outbox bền vững. Phương án tái sử dụng bảo đảm không gửi trùng do API retry/no-op, không tự retry SMTP để tránh gửi trùng sau timeout không rõ kết quả. Lỗi/hết queue được ghi log; crash sau commit trước khi gửi có thể mất email. Không tuyên bố SMTP exactly-once. Email Reactivate chưa triển khai vì chưa thống nhất.

## Chính sách Maintenance

- Chặn API gameplay, learning và hoạt động người dùng ở Backend, kể cả Admin/Instructor chơi game. API quản trị vẫn theo phân quyền hiện có.
- Cho phép đọc trạng thái/cấu hình và thông báo, auth/logout, health; không khóa toàn Backend khiến client mất lý do bảo trì.
- Chặn request mới ngay sau khi trạng thái được đọc là enabled; request đã được xử lý trước đó tuân theo transaction hiện có. Không tin/cấp điểm từ payload client, không tự Completed hay xóa Attempt.
- Client đang online nhận trạng thái trong chu kỳ polling tối đa khoảng 10 giây hoặc ngay khi API trả 503. Client mất mạng không thể nhận một thay đổi remote mới; không xóa tiến độ/queue vì lỗi mạng, trạng thái bảo trì đã biết giữ cho tới khi xác nhận server đã tắt.
- Không thay đổi thuật toán chấm điểm, Sandbox offline hoặc ID bài học.

## Feature Flags — pending business discussion

API Admin `/api/admin/features/{id}` cập nhật flag và audit; Game đọc `/api/game/features`, dùng cache version hiện có và polling settings/features 10 giây. Unity áp dụng guard cho các tính năng liên quan. Chưa có thông báo mới cho flag trong nhiệm vụ này.

| Flag | Ảnh hưởng hiện tại cần cân nhắc khi thông báo |
|---|---|
| `practice`, `adaptive` | Quyền mở luyện tập và đề xuất; phiên luyện tập đang mở có guard sẵn |
| `sandbox` | Quyền mở Sandbox cho người đăng nhập; không thay đổi cách chấm offline |
| `leaderboard` | Đọc/mở bảng xếp hạng; đóng bảng đang mở khi bị tắt |
| `badges` | Hiển thị thành tựu và celebration; không xóa award cũ |
| `xp` | Hiển thị điểm trên bảng xếp hạng |
| `offline` | Chính sách fallback khi mất kết nối |
| `bilingual` | Khả năng chuyển ngôn ngữ |

Nguồn trạng thái: bảng `feature_toggles`; Admin chỉ được truy cập qua chain bảo vệ `/api/admin/**`. Cache `GameFeatures` và invalidation phiên bản PostgreSQL/Redis hiện có được giữ nguyên. Riêng Maintenance đọc trực tiếp PostgreSQL để quyết định khả dụng không bị trễ TTL/cache.

Phương án đề xuất: chỉ thông báo flag ảnh hưởng trực tiếp phiên đang hoạt động, hiển thị toast một lần khi giá trị chuyển trạng thái; không tạo feed tồn tại lâu hoặc thông báo hàng loạt khi đăng nhập. Chi phí nhỏ ở client nhưng cần chốt danh sách flag và cách dừng hoạt động đang chạy. Nếu cần lịch sử/đọc lại sau đăng nhập, phải có revision/audience/read-state phía Backend, chi phí và schema lớn hơn. WebSocket/SSE chưa cần vì polling đã có.

## Kiểm thử và phát hành

| Gate | Kết quả thực tế |
|---|---|
| Backend `clean verify` | BUILD SUCCESS; 690 test, 0 failure/error; 666 đạt, 24 opt-in skip (22 Redis/benchmark, 2 SimpleKT live) |
| Backend trọng tâm | 24/24 đạt, gồm 11 ca mới: Reactivate, phân quyền, giữ dữ liệu, mail sau commit, rollback, SMTP failure, retry/concurrency, Maintenance cho 3 role |
| Flyway/Hibernate | Validate 74 migration thành công; DB mới và các schema nâng cấp/compatibility trong verify đạt; JAR khởi động trên snapshot QA nâng cấp tới V72; Hibernate `ddl-auto=validate` đạt |
| API thật | `/api/health` UP trên JAR verify cuối; Maintenance metadata/audit lưu trong PostgreSQL QA |
| ADMIN_UI | Build/lint đạt; 68 test: 67 đạt, 1 opt-in Redis contract skip |
| Portal Browser | Thao tác thật các luồng settings, Reactivate và cấu hình tên bài chỉ đọc đạt |
| Unity Edit Mode | 411/411 đạt trên bản merge cuối `3b722a1`, gồm cập nhật main tới `deb2277` |
| Unity Play Mode toàn bộ | 273 ca: 249 đạt, 0 thất bại/inconclusive, 24 ca explicit/thiếu fixture skip; renderer D3D12 thật |
| Unity Maintenance + Backend thật | Ca explicit `MaintenanceStopsAnActiveGameAndReactivationKeepsVerifiedProgress`: 1/1 đạt, chạy riêng trên DB QA |

Edit Mode, toàn bộ Play Mode và ca Maintenance live đã chạy lại trên `c37c53c`; sau khi nhận thêm `95093c2`, tiếp tục chạy lại trên bản hợp nhất. Không chỉ dùng kết quả từ trước khi pull cập nhật font/World Map hoặc panel AI.

Lượt cuối trên `3b722a1` cũng đạt Edit Mode 411/411, Play Mode 249/273 (24 opt-in skip, không failure/inconclusive) và Maintenance live 1/1. Các file metadata/font do Editor tự đổi đã được phục hồi; source, font mới và lịch sử của nhóm được giữ nguyên.

XML tổng Play Mode ghi nhãn `Skipped:Ignored` vì các fixture opt-in; đã đối chiếu từng test-case: 249 Passed, 16 Explicit và 8 Ignored, không có Failed hoặc Inconclusive. Ca Maintenance nằm trong nhóm explicit của lượt toàn bộ nhưng đã được chạy riêng và đạt. Không tính các ca chưa chạy là PASS.

Đã thao tác Portal thật qua Browser trên API/DB QA: không còn ô đổi tên nền tảng; thiếu lý do không bật được bảo trì; xác nhận/hủy bật/tắt dùng modal riêng; hủy không đổi trạng thái; lưu tên nhóm bài không tắt bảo trì; Reactivate đổi đúng sang Active và chỉ còn nút Deactivate; tên bài chỉ đọc và lưu cấu hình không gửi name thành công. Đã xem giao diện tối, thông báo và lý do đọc được.

SMTP thật được kiểm tra bằng sink localhost nhận duy nhất địa chỉ `example.test`: API Deactivate gửi một MIME email, retry không gửi trùng, Reactivate không gửi mail. Đã kiểm tra subject/nội dung/hướng dẫn liên hệ/thời gian UTC+7. Không gửi Gmail hoặc sử dụng SMTP credential của người dùng. Các ca rollback, lỗi SMTP và hai request đồng thời dùng sender mock để gây lỗi có kiểm soát, chạy cùng transaction/executor thật.

Lượt Play Mode không đồ họa thất bại do `RenderTexture.Create failed` của các test giao diện; đã chạy lại renderer thật, không bỏ assertion hoặc che log lỗi. Lần khởi động Unity trước đó vướng license và cache PID ILPP đã chết; đã giữ log, chuyển cache PID vào runtime và chạy lại Edit Mode thành công.

Các lỗi test đã sửa: hai kỳ vọng cũ về đổi tên nền tảng/tên Bubble; assertion chuyển động thông báo Queue từ trục Y sang trục X theo UI hiện tại, vẫn giữ kiểm tra fade/hide/kết quả/điểm và chuyển động Stack; cleanup HTTP của test Maintenance mới chạy ngoài Unity synchronization context để không deadlock phần finally. Không sửa gameplay để vượt qua các lỗi test này.

Sau bản merge AI, cập nhật riêng test chuông thông báo để mong tên bài đúng ngôn ngữ VN/EN, giữ kiểm tra không trùng card và các action. Backend bổ sung assertion đăng nhập mới của cả 3 role trong bảo trì vẫn nhận 503/MAINTENANCE khi gọi gameplay, và cờ bảo trì cũ thiếu reason/start có thông điệp fallback mà không bịa thời gian. Chạy lại nhóm 24 test trọng tâm đạt; không có thay đổi code Backend sau lượt `clean verify`.

Ca Unity thật đã hoàn thành Bubble, chờ kết quả chính thức, bắt đầu lượt mới chưa hoàn thành rồi bật bảo trì. Xác nhận màn riêng có lý do, timescale 0, phiên còn hợp lệ, không cho mở bài và API trực tiếp trả 503. Sau tắt bảo trì, scene chính được tải mới, PendingLesson trống; lượt dở dang trả 404 ở API completion. Sau đăng xuất → Deactivate → Reactivate → đăng nhập mới, cùng tài khoản còn tiến độ Bubble và điểm/sao chính thức khớp trước bảo trì. Đối chiếu DB QA: Learner Active, số completion record đã xác nhận vẫn 1; challenge đã cấp được giữ lại và tăng theo lượt kiểm thử, không xóa attempt; audit có enable/disable/deactivate/reactivate. QA được để maintenance=false sau test.

## API contract

| API | Thay đổi |
|---|---|
| `PUT /api/admin/users/{id}/reactivate` | Mới, 204 cho Deactive → Active hoặc retry khi đã Active; 400 nếu trạng thái khác, 401/403 theo phân quyền |
| `PUT /api/admin/users/{id}/deactivate` | Giữ contract; phát event gửi email sau commit, không gửi ở no-op/thất bại |
| `GET /api/maintenance` | Mới, public/no-store; `enabled`, `reason`, `startedAt`, `estimatedEndAt`, `updatedAt` |
| `GET/PUT /api/admin/settings` | Thêm `maintenanceState`, `maintenanceUpdatedBy`; PUT maintenance tri-state, reason và estimated end tùy chọn; payload chỉ topicNames không đổi maintenance |
| `GET /api/game/settings` | Giữ field cũ và thêm `maintenanceState`, không lộ tài khoản thực hiện |
| API bị hạn chế lúc bảo trì | HTTP 503/no-store, `code: MAINTENANCE`, `message`, `maintenance` cùng cấu trúc public |
| `PUT /api/admin/algorithms/{id}` | `name` tùy chọn; thiếu/echo y nguyên được, đổi tên bị 400 với lỗi `name`; các cấu hình khác tiếp tục cập nhật |

Không thêm endpoint Feature Flag Notification hoặc email Reactivate. Không đổi role, chính sách chấm điểm hoặc reset phiên vì bảo trì.

## Database và dữ liệu cũ

Migration mới duy nhất: `V72__maintenance_state_metadata.sql`, thêm 5 cột nullable vào `system_settings`, FK người cập nhật tới `app_users`. Không đổi checksum/nội dung các migration đã áp dụng; không repair; không xóa/reset bảng hoặc lịch sử. Giữ nguyên legacy `platform_name` trong DB và tên bài hiện có. Hibernate entity `Algorithm.name` không tham gia UPDATE.

DB QA mới nằm ở PostgreSQL riêng `127.0.0.1:55491`: `algoventure_maintenance_20261203` cho verify và `algoventure_maintenance_live_20261203` cho API/Unity. DB live QA được tạo từ snapshot QA cũ có tiến độ, không phải DB gốc. Backend QA dùng cổng 18081, Portal 18174; SMTP sink 11025 với API QA phụ 18082. Các tiến trình đều bỏ `.env` import và đặt datasource rõ ràng.

## Phạm vi file

- Backend: AdminService/controller; DTO settings/config; SystemSetting/repository và migration V72; MaintenanceService/controller/interceptor/exception; listener PasswordResetMail; test mới AccountSettingsMaintenanceIntegrationTest và các test contract liên quan.
- ADMIN_UI: UserManagementPage/UserList/userService; PlatformSettingsPage và helper thời gian/validation; LessonConfigurationForm; audit labels/English và test. Xóa helper/test validation tên bài không còn dùng.
- Unity: AccountGame/ApplicationServices; GameAccountService; AppBootstrap; MaintenanceScreen mới và localization; Edit Mode guard và Play Mode tích hợp mới. Không commit runtime, package/version do Editor tự đổi, credential hoặc dữ liệu người chơi.

Đã so hash `.env` gốc và 128 file local trước/sau: giữ nguyên byte. Metadata package/version/auditor/font do Editor tự đổi được phục hồi từ backup đúng baseline của nhiệm vụ. Rà soát chỉ cho phép migration mới V72; không đưa `.artifacts`, `output`, runtime, credential hoặc config máy vào commit.

## Cách kiểm tra nhanh khi demo

1. Chạy Backend đã cập nhật và Portal; mở Unity với cùng Backend. Kiểm tra health trước.
2. Admin vào Settings, nhập lý do, để trống hoặc nhập giờ kết thúc dự kiến UTC+7, bật và xác nhận. Hủy không đổi trạng thái; đổi tên nhóm bài không tác động maintenance.
3. Unity đang chơi nhận màn bảo trì trong chu kỳ polling khoảng 10 giây hoặc ngay khi API bị chặn. Điểm đã lưu giữ nguyên; lượt dở dang không tự hoàn thành.
4. Admin tắt và xác nhận. Unity refresh cấu hình/tiến độ, về màn chính mới, không tự mở lại lượt cũ. Estimated end chỉ để hiển thị, không tự động tắt bảo trì.
5. Ở Accounts, Deactivate một tài khoản QA, rồi Reactivate. Đăng nhập lại bằng mật khẩu hiện tại để xem dữ liệu giữ nguyên. Mail chỉ gửi khi SMTP đã cấu hình và transition Deactivate commit thành công.
6. Ở Lesson Configuration, tên bài chỉ để xem; các cấu hình khác vẫn lưu. Request trực tiếp đổi name trả 400.

## Nội dung chờ quyết định

- Có gửi email Reactivate không; hiện chưa gửi.
- Danh sách Feature Flag nào cần notification, chỉ phiên hiện tại hay cần lịch sử khi đăng nhập lại; chưa triển khai notification.
- Nếu cần bảo đảm email không mất khi crash/hết queue, cần delivery outbox bền vững và chính sách xử lý timeout không rõ đã gửi; bản hiện tại không tuyên bố bảo đảm exactly-once SMTP.

Đánh giá email Reactivate: hữu ích để người dùng biết đã có thể đăng nhập lại. Có thể dùng cùng listener sau commit/executor, chỉ gửi khi Deactive → Active và không gửi lại ở request retry. Chi phí thấp ở template và test; cần chốt nội dung, đối tượng nhận và chính sách khi quản trị viên bật/tắt liên tục trước khi triển khai.

## Phát hành

Đã push code main đúng repo: Backend `6a7d23d`, ADMIN_UI `58fde4c`, Unity `3b722a1` (bao gồm các bản merge không conflict). Backend có thêm commit cập nhật báo cáo và assertion test sau lượt kiểm tra mới đăng nhập/legacy metadata; code runtime giữ nguyên so với bản `clean verify`. Không force push; không commit `.env`, runtime hoặc dữ liệu QA. Cần chạy lại ứng dụng từ source main mới để sử dụng tính năng; DB gốc chưa được khởi động/migrate bởi phiên kiểm thử này.
