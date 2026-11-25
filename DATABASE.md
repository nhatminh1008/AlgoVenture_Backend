# Database hiện hành — Flyway V59

Schema tạo mới ở V59 có **38 bảng**, gồm 37 bảng của ứng dụng và bảng lịch sử `flyway_schema_history`. Schema còn có view `admin_interaction_log`. Database nâng cấp từ các phiên bản cũ có thể có thêm bảng lưu dữ liệu lịch sử.

Spring Data JPA/Hibernate ánh xạ các bảng; Flyway quản lý DDL và nâng cấp dữ liệu.

Flyway nạp SQL từ `src/main/resources/db/migration` và bốn migration Java trong package `db.migration`. V9 tách Stack/Queue, V10 tách các bài Tree, V14 chuyển role/status sang SMALLINT và V50 hoàn tất tính điểm cho những lượt chơi đã tải lên đủ dữ liệu.

Các lớp ID ghép như `LearningAttemptId`, `LearningInteractionId`, `AssignmentTemplateAlgorithmId` là kiểu khóa Java. Danh mục chủ đề nằm trong `curriculum.json`; `algorithms` lưu cấu hình và trạng thái của bài học.

## Các bảng của ứng dụng

| Nhóm | Bảng | Dữ liệu |
| --- | --- | --- |
| Tài khoản | `app_users` | Tài khoản, vai trò, trạng thái, thông tin cá nhân và hồ sơ game tùy chọn |
| Tài khoản | `google_onboarding_grants` | Phiên hoàn thiện tài khoản Google, lưu hash token và thời hạn |
| Tài khoản | `password_reset_tokens` | Hash token đặt lại mật khẩu, thời hạn và trạng thái sử dụng |
| Xác thực | `email_registrations` | Email chờ xác thực, MAC của OTP, hash link, thời hạn và số lần thử sai |
| Xác thực | `auth_rate_limits` | Bộ đếm theo luồng xác thực, cửa sổ thời gian và khóa giới hạn |
| Xác thực | `password_reset_otps` | MAC của OTP đặt lại mật khẩu, phiên bản tài khoản, thời hạn và giới hạn thử/gửi |
| Lớp học | `classrooms` | Lớp, giảng viên, mã mời và trạng thái lưu trữ |
| Lớp học | `enrollments` | Thành viên của lớp |
| Bài giao | `assignment_templates` | Đề gốc của giảng viên và thời điểm khóa nội dung |
| Bài giao | `assignment_template_algorithms` | Thuật toán, thứ tự và cấu hình trong đề gốc |
| Bài giao | `assignments` | Từng lần giao, đề nguồn, lớp nhận, hạn nộp và trạng thái |
| Bài giao | `assignment_recipients` | Sinh viên được chọn nhận từng lần giao |
| Quiz | `quizzes` | Đề quiz và câu hỏi JSON |
| Quiz | `quiz_attempts` | Bài nộp quiz, kết quả chấm và điểm |
| Nội dung/cấu hình | `algorithms` | Bài học và cấu hình thuật toán |
| Nội dung/cấu hình | `feature_toggles` | Cờ bật/tắt tính năng |
| Nội dung/cấu hình | `system_settings` | Cấu hình nền tảng |
| Audit | `audit_events` | Nhật ký quản trị, gồm vai trò cũ, vai trò yêu cầu, nguồn và kết quả cho thao tác đổi vai trò được ghi từ V35 |
| Gameplay | `game_challenges` | Đề server đã cấp cho Bubble và các bài khác |
| Gameplay | `learning_attempts` | Metadata, trạng thái, số sự kiện của lượt chơi và gợi ý Bubble đã trả cho lượt đó |
| Gameplay | `learning_interactions` | Sự kiện gốc theo thứ tự và kết quả server đánh giá |
| Hoàn thành | `accepted_attempts` | Biên nhận chống ghi trùng, lịch sử thực hành và kết quả chấm của lượt chơi |
| Hoàn thành | `completion_records` | Hoàn thành trên bản đồ và kết quả/tiến độ bài giao |
| Tiến độ | `lesson_progress` | Dữ liệu tổng hợp tiến độ bài học |
| Tiến độ | `learner_activity_days` | Ngày hoạt động phục vụ hồ sơ/streak |
| AI | `adaptive_recommendations` | Ngữ cảnh, phản hồi và trạng thái lần yêu cầu AI |
| Gameplay | `guest_bubble_transfers` | Biên nhận chuyển tiến độ Bubble của khách sang tài khoản |
| Gameplay | `game_map_courses` | Kế hoạch chơi trên bản đồ và chặng đã vượt qua |
| Chấm điểm | `lesson_scoring_versions` | Phiên bản cấu hình chấm điểm của bài học |
| Chấm điểm | `game_stage_scores` | Điểm đã xác minh theo chặng và điều kiện xếp hạng |
| Thành tích | `player_achievements` | Các thành tích người chơi đã nhận |
| Thành tích | `achievement_availability` | Trạng thái bật/tắt của danh mục thành tích cố định |
| Cache | `leaderboard_outbox` | Người chơi cần đồng bộ lại điểm trên bảng xếp hạng Redis |
| Cache | `shared_cache_versions` | Phiên bản dữ liệu dùng để kiểm tra cache |
| Audit | `gameplay_log_player_codes` | Mã thay cho ID người chơi trong view log dành cho quản trị |
| Phiên Portal | `spring_session` | Thông tin phiên, principal và thời hạn |
| Phiên Portal | `spring_session_attributes` | Các thuộc tính theo phiên Spring Session JDBC |

## Dữ liệu trước khi hợp nhất ở V28 được chuyển đi đâu?

| Nguồn trước khi hợp nhất | Nơi lưu sau V28 | Quy tắc bảo toàn |
| --- | --- | --- |
| `learner_profiles` | Các cột profile trong `app_users` | Giữ `game_id`, tên hiển thị, avatar, nguyên văn ảnh và trạng thái sequence |
| `bubble_challenges` | `game_challenges`, `lesson_id='bubble'` | Giữ ID, chủ sở hữu, assignment, difficulty và JSON mảng đầu vào; thời điểm cấp không biết vẫn là `NULL` |
| `lesson_completion_receipts` + `practice_events` | `accepted_attempts` | Khóa `(user_id, client_attempt_id)`; giữ riêng dấu biên nhận, ID lịch sử, thời điểm và nguồn gốc |
| `lesson_completions` | `completion_records` với `assignment_id IS NULL` | Giữ ID, lesson, stage và thời điểm được công nhận |
| `assignment_completions` + `assignment_progress` | `completion_records` với `assignment_id IS NOT NULL` | Giữ độc lập dấu công nhận, dấu tiến độ và hai thời điểm gốc |
| `assignments.lesson_ids` + `assignments.lesson_configs` | `assignment_lessons` | Giữ thứ tự, cấu hình và phân biệt chưa cấu hình với cấu hình rỗng `{}` bằng `configured` |
| `game_attempts` + `game_events` | `learning_attempts` + `learning_interactions` đã có | Chỉ bỏ bản tương thích khi từng dòng và liên kết đề đã được đối chiếu; không mất log khác biệt |
| `learner_sessions` + `game_classroom_accounts` | Bỏ bảng tương thích không còn sử dụng | V28 yêu cầu hai bảng rỗng; dữ liệu chưa xử lý làm migration dừng |

`assignments` và `quizzes` lưu hai loại bài khác nhau. API Unity đọc `lessonIds` và `lessonConfigs` từ đề đã khóa qua `assignments.assignment_template_id`.

## Hồ sơ và xác thực

`app_users.id` là ID chuỗi UUID của tài khoản và là `userId` trong API đăng nhập. `game_id` là mã số game `BIGINT` duy nhất, không thay cho ID tài khoản. Các cột `game_id`, `display_name`, `avatar`, `avatar_image` cùng chưa được khởi tạo khi tài khoản chưa có hồ sơ game; đăng ký/đăng nhập không tự cấp mã game. Lần truy cập game đầu tiên khởi tạo hồ sơ dưới khóa tài khoản. Không có giá trị mặc định `nextval` trên cột `game_id`.

`app_users.google_subject` có thể rỗng và có ràng buộc duy nhất. Backend điền mã Google subject khi đăng nhập Google lần đầu và xóa liên kết khi email AlgoVenture thay đổi.

`app_users.username` có thể rỗng và có ràng buộc duy nhất. Username lưu chữ thường. Phiên hoàn thiện tài khoản Google chỉ cấp thông tin tạo Learner cho email đã xác thực.

Tên tài khoản `name` và tên game `display_name` giữ ý nghĩa độc lập. Ảnh `avatar_image` không được ánh xạ vào entity `Account`; truy vấn profile lấy ảnh một cách tường minh. Đăng nhập và danh sách tài khoản vì thế không tải chuỗi ảnh. Leaderboard chỉ xét learner đang hoạt động và đã có `game_id`.

Portal dùng cookie phiên và CSRF. Game/Learner dùng JWT; logout xóa token ở client, không ghi bảng phiên. Backend kiểm tra trạng thái tài khoản và `auth_version`. Đổi mật khẩu hoặc thay đổi tài khoản theo quy tắc thu hồi sẽ làm token cũ mất hiệu lực.

V24 tạo `email_registrations` với khóa UUID `id`, email duy nhất, `otp_mac`, `link_hash`, `issued_at`, `expires_at`, `failed_attempts` và `verified_at`. Từ V56, `auth_rate_limits` dùng khóa `(flow, window_start, bucket_key)`. Đăng ký và Google dùng `registration`, đặt lại mật khẩu dùng `password_reset`.

V25 giữ `password_reset_otps` với khóa `user_id` tham chiếu `app_users`, các cột `code_mac`, `account_version`, `issued_at`, `expires_at`, `window_started_at`, `sent_in_window`, `failed_attempts` và `verified_at`. Migration này còn thêm `password_reset_tokens.otp_grant` (`BOOLEAN NOT NULL DEFAULT FALSE`) để phân biệt token cấp sau khi xác thực OTP. V28 không gộp hoặc xóa các bảng xác thực này.

## Đọc kết quả đúng phạm vi

Gộp bảng không gộp ý nghĩa nghiệp vụ. Khi viết SQL hoặc exporter, cần giữ các điều kiện sau:

| Mục đích | Điều kiện |
| --- | --- |
| Hoàn thành bản đồ | `completion_records.assignment_id IS NULL AND award_recorded` |
| Bảng xếp hạng | Điểm tốt nhất theo người chơi, bài và chặng trong `game_stage_scores` với `ranked = true`, lọc theo thời điểm của kỳ xếp hạng |
| Kết quả được công nhận của bài giao | `completion_records.assignment_id IS NOT NULL AND award_recorded` |
| Tiến độ bài giao đã lưu | `completion_records.assignment_id IS NOT NULL AND progress_recorded`; đọc `progress_status`, `progress_completed_at` |
| Kiểm tra lần nộp đã được chấp nhận | `accepted_attempts.receipt_recorded` |
| Lượt đã có kết quả chấm | `accepted_attempts.valid_moves IS NOT NULL`. Kết quả có thể chứa `score IS NULL` hoặc `time_score IS NULL` |
| Lịch sử thực hành bản đồ | `accepted_attempts.assignment_id IS NULL AND practice_event_id IS NOT NULL`; sắp `completed_at DESC, practice_event_id DESC` |

Bản ghi lịch sử thực hành cũ không có biên nhận mang `provenance='legacy_practice'`; nó không tự trở thành bằng chứng hoàn thành mới. Tương tự, dòng tiến độ assignment không có `award_recorded` không tự được tính như kết quả công nhận. Điểm linked lesson vẫn cần đủ ba chặng hợp lệ; số lần thử lại không làm tăng điểm.

Partial unique indexes bảo vệ riêng khóa hoàn thành bản đồ `(user_id, lesson_id, stage)` và bài giao `(assignment_id, user_id, lesson_id)`. Partial index lịch sử chỉ chứa các `accepted_attempts` có `practice_event_id`, khớp truy vấn 50 kết quả gần nhất của hồ sơ. Các kiểm tra nguồn gốc/thời điểm trong V28 ngăn dòng hợp nhất có trạng thái mâu thuẫn.

## Log 34 bài và dữ liệu AI

Với tài khoản đã đăng nhập, Bubble giữ contract log hiện có; 33 bài còn lại dùng `gameplay-v1`. Cả hai lưu trong `learning_attempts` và `learning_interactions`. Sự kiện bao gồm thao tác đã thử, lỗi, hoàn tác và vòng đời lượt chơi; snapshot và liên kết đề giúp backend phát lại quy tắc. Các bảng này độc lập với bảng công nhận hoàn thành: nhận log chưa đồng nghĩa cấp điểm hoặc hoàn thành bài.

Backend tạo observation từ đánh giá của server, giữ phân biệt nguồn đề server và snapshot client đã được kiểm tra. Chỉ phản hồi đầu tiên hợp lệ tại trạng thái được chọn làm dữ liệu học; nhãn `clientOutcome` không thay thế việc chấm của backend. Yêu cầu AI đi qua HTTP tới AI service; ngữ cảnh và phản hồi nằm trong `adaptive_recommendations`. Model/vocabulary vẫn phải phù hợp contract. Có log đầy đủ không chứng minh model đã sẵn sàng hoặc đã được kiểm định.

AdminUI và Unity gọi REST API, không đọc các bảng này trực tiếp. Exporter phục vụ AI đọc log/đánh giá đã lưu; việc hợp nhất các bảng hoàn thành không chuyển dữ liệu huấn luyện sang `completion_records`.

## Nâng cấp và kiểm chứng

Khi nâng qua V56, V58 hoặc V59, tạm ngừng lưu lượng tới backend cũ và chờ các giao dịch đang ghi kết thúc trước khi khởi động bản mới. Mở lại lưu lượng sau khi Flyway hoàn tất và `GET /api/health` trả `UP`.

V59 chuyển nguyên văn gợi ý từ `bubble_next_actions.action_json` sang `learning_attempts.bubble_next_action_json` theo khóa người chơi và lượt chơi. Backend dùng lại gợi ý đầu tiên khi Unity gửi lại yêu cầu. V59 cũng bỏ tính năng đính kèm tài liệu vào quiz và bảng phiên bản luật thành tích cũ. Nếu database còn tệp, liên kết quiz hoặc lịch sử luật cũ, migration dừng để các dữ liệu này được xử lý riêng trước khi nâng cấp.

V56 chuyển toàn bộ bộ đếm từ `email_registration_rate_limits` và `password_reset_rate_limits` vào `auth_rate_limits`, giữ nguyên số lần thử và thời điểm. V57 bỏ từng bảng `google_account_links` và `google_oidc_challenges` khi bảng đó trống. V57 cũng bỏ `achievement_rule_clock` khi chưa ghi nhận revision khác 0. Database có dữ liệu lịch sử giữ nguyên bảng tương ứng và các bản ghi.

V58 chuyển các cột của `lesson_attempt_scores` vào đúng biên nhận theo `(user_id, client_attempt_id)`. Migration giữ khóa ngoại đến `lesson_scoring_versions`, kiểm tra số dòng đã chuyển rồi mới bỏ bảng điểm cũ trong cùng transaction. Dữ liệu theo chặng của bảng xếp hạng tiếp tục nằm ở `game_stage_scores`.

V55 bỏ index `idx_achievement_rule_versions_latest` từng dùng để tra luật mới nhất theo từng thành tích. Từ V55 đến V58, phần thưởng theo luật cũ vẫn tham chiếu `achievement_rule_versions.revision`. V59 kiểm tra các tham chiếu này trước khi bỏ bảng.

V54 bỏ hàm trigger `snapshot_achievement_rules()` sau khi V45 đã gỡ trigger gọi hàm. V54 cũng bỏ index `idx_learner_activity_days_user_date`. Khóa chính `(user_id, activity_date)` phục vụ truy vấn lịch sử hoạt động theo thứ tự ngày của từng người chơi.

Giữ nguyên các migration đã phát hành V1–V23, V24 xác thực email, V25 OTP và V27 giới hạn yêu cầu đặt lại mật khẩu. Migration hợp nhất được đặt ở V28 để không trùng số V24 xác thực email. V28 khóa các bảng nguồn, kiểm tra xung đột, sao chép/đối chiếu dữ liệu rồi mới bỏ bảng/cột cũ trong transaction PostgreSQL. Nếu có nguồn mâu thuẫn, migration dừng thay vì tự chọn một bản ghi.

Với database đã chạy `V24__consolidate_game_persistence.sql` cũ, backend chỉ chuyển bản ghi lịch sử hợp nhất sang V28 khi script và checksum khớp chính xác bản đã biết; dữ liệu nghiệp vụ không bị chạy hợp nhất lần nữa. Các migration xác thực còn thiếu được áp dụng sau đó. Flyway vẫn validate các migration khác; lịch sử lạ hoặc không khớp cần được đối chiếu riêng, không dùng `flyway repair` tổng quát để bỏ qua sai lệch.

V30 cập nhật `algorithms.topic_id` sang `array`, `linked`, `stack`, `queue`, `tree` hoặc `graph` theo ID bài. V31 xóa `topic_id` và `topic_ids` khỏi `classrooms`. Danh mục bộ thử thách nhóm các bài theo `algorithms.topic_id`.

V34 chuyển nội dung từ `assignment_lessons` sang đề gốc và tạo danh sách người nhận bài cũ từ thành viên lớp tại thời điểm migration. Lượt nộp bài giao mới cập nhật kết quả và biên nhận của chính lần giao. Tiến độ, điểm xếp hạng và ngày hoạt động của bản đồ được cập nhật từ lượt chơi bản đồ.

V29 thêm giới hạn thời gian đã cấp vào `game_challenges`. V29.1 giữ nội dung của migration chủ đề lớp từng mang số V29 ở bản local. Khi checksum và tên script cũ khớp, backend cập nhật bản ghi lịch sử đó sang V29.1 và áp dụng V29 giới hạn thời gian còn thiếu.

Trước khi nâng database đang sử dụng, tạo backup có thể phục hồi, dừng ứng dụng ghi dữ liệu, chạy thử migration trên bản phục hồi riêng và so sánh dữ liệu/API. Dùng backend và frontend cùng bản khi thử luồng giao bài. Khôi phục về phiên bản trước cần bản backup và mã backend tương ứng; không có down-migration tự động.

Các regression test gồm `ConsolidationMigrationTest` (bảo toàn và từ chối dữ liệu mâu thuẫn), `AccountGameProfileIntegrationTest` (profile và SQL không tải ảnh khi auth), `ConsolidatedCompletionIntegrationTest`, `NormalizedAssignmentIntegrationTest`, cùng các test lịch sử Flyway từ schema cũ. Test dùng PostgreSQL riêng, không trỏ vào database đang sử dụng.

Các báo cáo ERD/kiến trúc mô tả bản hợp nhất V24 cũ hoặc schema trước V28 là ảnh chụp hoặc đề xuất lịch sử. Không dùng số bảng, tên bảng hoặc đoạn SQL trong những báo cáo đó làm mô tả schema hiện hành.


## Redis projection V49
V49 thêm leaderboard_outbox (gộp dirty revision theo user), shared_cache_versions, sequence fencing và trigger transactional trên game_stage_scores và app_users. Không chuyển điểm, sao, tiến độ, role/status hay xác thực sang Redis. Cache/reconciliation luôn lấy PostgreSQL làm chuẩn. Giữ lịch sử V1–V48 và dữ liệu cũ; không cần repair. Xem docs/redis/REDIS_OPERATIONS.md trước triển khai.
