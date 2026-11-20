> Bản ghi trước khi pull ngày 20/11/2026, dựa trên c6af543 và quy tắc ranking cũ. Không dùng số liệu/công thức này làm nghiệm thu bản tích hợp mới. Xem ../../redis.md và evidence/publish-summary.json cho bản hiện hành.

# Audit hiệu năng AlgoVenture trước Redis
PostgreSQL là nguồn chính. Audit source tại commit trong Git report; số tần suất dưới đây là call-site, không phải traffic production.

| API | Project đọc/ghi | Query DB hiện tại | Tần suất theo code | Thay đổi | Ưu tiên Redis | Lý do |
|---|---|---|---|---|---|---|
| GET /api/game/leaderboard | Unity, Backend | Feature, account/profile; tải tất cả Learner Active có game_id, group completion, sort Java | Mở bảng/đổi weekly/all-time | Completion, role/status/profile | HIGH | Top100 và rank cần ZSET, không quét tất cả mỗi request |
| GET /api/game/lesson-rules | Unity | Tải algorithms hiện hành rồi decode config | Mở map/bài + AppBootstrap mỗi khoảng 10s/focus | Admin configure | HIGH | Dùng chung, ít đổi |
| GET /api/game/curriculum | Game | algorithms + features; topics file đã ở memory | Khi client tải danh mục | Cấu hình bài/feature | MEDIUM | Cache DTO, không cache quyền cá nhân |
| GET /api/instructor/curriculum | Portal | CatalogService.algorithmTopics tải algorithms | Mở trang danh mục | Admin configure | MEDIUM | Tái dùng cache algorithms thay vì response theo role |
| GET /api/game/features | Unity | feature_toggles toàn bộ | Startup, khoảng 10s/focus | Admin toggle | HIGH | Shared version, không chờ TTL |
| GET /api/game/settings | Unity | system_settings + availability achievement rules | Startup, khoảng 10s/focus | Admin settings/achievement | MEDIUM | DTO shared; cần version cả hai nguồn |
| GET /api/game/me/state | Unity | Profile, progress, accepted, achievement và rules | Login, sync/focus/hoàn thành | Mỗi người khác nhau | NOT RECOMMENDED | Không cache response cá nhân, chỉ shared rules |
| Completion / challenge / token / role / enrollment | Cả ba | Xác minh và mutation có lock | Gameplay/auth | Thường xuyên | NOT RECOMMENDED | Không quyết định quyền hoặc điểm chính thức từ cache |

Ranking thực tế: role=2, status=0, game_id không null; chỉ completion_records assignment_id null và award_recorded. Bài thường dùng min(completed_at), linked-* cần distinct stage=1,2,3 và max(completed_at). 100 điểm/bài, không phải Gameplay Score. Tuần bắt đầu thứ Hai 00:00 Asia/Ho_Chi_Minh. Tie-break ID tăng dần, có cả người 0 điểm. Admin/Instructor xem nhưng player=null.

Không có N+1 trong hai query tính leaderboard, nhưng toàn bộ hồ sơ (kể cả avatar_image) và completion phải tải, group/sort lại theo mỗi request. Unique partial index V28 bảo vệ user/lesson/stage; không thêm index mù trước EXPLAIN. Các endpoint auth/query cá nhân vẫn giữ truy vấn authoritative.

Portal không cài React Query: useApiDataWithErrorToast/useState; mutation settings/features/lesson thay state bằng response hoặc reload. Unity GameAccountService chỉ HTTP Backend, settings/rules lưu bản offline; AppBootstrap refresh khoảng 10s và focus. Redis không làm live push đến client, độ trễ refresh client vẫn như hiện tại. Sandbox giữ offline.

Bản capstone đã đọc toàn bộ phần chức năng/kỹ thuật: UC4 nêu sao/thành tựu/leaderboard; backend PostgreSQL + Redis, hỗ trợ 2.000 concurrent là mục tiêu cần load test, không phải kết quả đã chứng minh. Không cache session hoặc đổi nghiệp vụ để đạt mục tiêu này.

DB gốc không truy vấn. EXPLAIN và cardinality chỉ thu từ dữ liệu tổng hợp trên PostgreSQL riêng; kết quả baseline/implementation ghi riêng. Không có số latency production hoặc lưu lượng production để kết luận tiết kiệm chi phí.


## Lỗi test nền đã đối chứng với main nguyên bản
Main c6af543 trên DB riêng tái hiện 5 lỗi cleanup AssignmentClose do FK player_achievements → accepted_attempts và 2 assertion cũ ở Bubble/Flyway. Chỉ sửa test: xóa dữ liệu theo đúng thứ tự FK, scope truy vấn theo learner, không hardcode tổng migration cũ, so snapshot các cột lịch sử và kiểm tra client_time_score mới là NULL. Không sửa/xóa test hay business rule.

Một số test last-admin và các fixture không rollback có giả định database mới sạch. Không tái sử dụng DB của một suite bị ngắt/lỗi làm chứng cứ nghiệm thu. Báo cáo nêu riêng kết quả fresh suite và các lần chạy dữ liệu cũ, không vô hiệu hóa ràng buộc last-admin. SMTP health chỉ tắt trong profile test để dùng mail mock với Actuator; validation/OTP tests vẫn chạy.
