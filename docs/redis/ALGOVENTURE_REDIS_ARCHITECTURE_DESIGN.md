> Bản ghi trước khi pull ngày 20/11/2026, dựa trên c6af543 và quy tắc ranking cũ. Không dùng số liệu/công thức này làm nghiệm thu bản tích hợp mới. Xem ../../redis.md và evidence/publish-summary.json cho bản hiện hành.

# Thiết kế Redis AlgoVenture
Luồng chính: Unity → xác minh attempt Backend → transaction PostgreSQL lưu completion + outbox → worker đọc sự kiện đã commit → tính lại điểm từ PostgreSQL → Redis ZSET → Backend trả API → Unity/Portal.

## Leaderboard
Giữ DTO cũ. Member là user ID; score nội bộ = -RankingPoints, đọc ZRANGE/ZRANK tăng dần để đồng điểm vẫn ID tăng dần, response trả điểm dương. Không dùng phần thập phân hoặc timestamp làm tie-break, không thay 100 điểm/bài.

Namespace app/environment/schema, ví dụ algoventure:local:v1:{leaderboard}:... . Bắt buộc environment độc lập theo DB/nhánh khi dùng Redis chung. Generation UUID chứa all-time, weekly có ngày bắt đầu tuần, cards hash và ready marker. Lua đọc top100 + rank/score cá nhân từ cùng generation. Chỉ pointer generation hoàn chỉnh được công bố. Generation cũ cùng tuần hết hạn khoảng 2 phút, generation đang dùng/tuần trước retention 8 ngày; không KEYS/FLUSHDB trên Redis dùng chung.

Outbox là bảng riêng, trigger transactional cho completion và thay đổi profile/role/status. Không event khi auth_version/password thay đổi đơn lẻ. PostgreSQL advisory try-lock serialize worker/rebuild trên nhiều instance; worker gộp tối đa một dirty row/người, xử lý batch có giới hạn và chỉ ack đúng revision đã đọc sau Redis thành công. Redis down giữ sự kiện, exponential cooldown bounded, không vòng retry vô hạn. Redis dùng ZADD tổng tuyệt đối, không ZINCRBY, nên crash sau Redis và trước ack không cộng trùng.

Rebuild từ PostgreSQL khi cold start/mất key và reconciliation định kỳ; không rebuild toàn bộ mỗi GET. Request concurrent chỉ một tiến trình rebuild bằng advisory lock; các request khác dùng fallback đã coalescing. Reconciliation so snapshot có thể sửa Redis, tuyệt đối không ghi ngược kết quả Redis về DB. Giữ tuần cũ theo generation TTL vận hành; API vẫn chỉ có tuần hiện tại/all-time như contract hiện tại.

## Shared cache
Cache-aside JSON theo version PostgreSQL transactional cho algorithms/features/settings/achievement rules. Cache key gồm domain + revision + DTO schema. Các trigger increment version cùng transaction cấu hình. Request đọc version rẻ, rồi Redis; bản cũ không còn được chọn ngay sau commit dù Redis down/mất message. Không chỉ xóa key sau commit vì concurrent loader có thể ghi lại dữ liệu cũ.

Trong transaction ghi, bypass cache để không công bố DTO chưa commit. TTL 5 phút + jitter, local stripes/single-flight và Redis SET NX PX lock chống stampede. Redis down có cooldown; chỉ fallback cấu hình theo version và bộ nhớ bounded, không dùng local stale flag sau version mới. Không cache role/session/state cá nhân.

## Vận hành và an toàn
Opt-in REDIS_ENABLED=false mặc định; .env.example có biến Redis không credential. Không sửa .env thật. Spring Boot 3.5.16 quản lý dependency, Lettuce shared connection, connect/command timeout giới hạn. TLS/ACL/password từ env; không credential client. Persistence AOF tùy SLA rebuild; giới hạn memory, ưu tiên noeviction nếu leaderboard và cache cùng instance; cảnh báo khi write lỗi. Cluster keys dùng chung hash tag trong Lua.

Theo dõi hit/miss/error/load, pending/oldest outbox, sync lag, retry/rebuild/reconciliation. Health nghiệp vụ không fail chỉ vì cache down. Không public actuator/env/config credential.

## Thứ tự nghiệm thu
1. Baseline thật trên PostgreSQL riêng trước thay code.
2. Migration additive V49, config opt-in, ZSET/worker/rebuild và test.
3. Chỉ khi leaderboard pass mới cache nhóm shared, kiểm tra invalidation/rollback/multi-instance.
4. Build/test Backend và Portal, Unity compile/Edit/Play khi môi trường cho phép; benchmark cùng dữ liệu và báo giới hạn.


## Chi tiết triển khai đã xác minh
V49 dùng leaderboard_outbox(user_id,revision,created_at), shared_cache_versions và sequence fencing. Function giữ search_path của schema khi Flyway migrate. Mọi lock xác minh gameplay giữ nguyên; chỉ leaderboard tránh lock khởi tạo profile khi game_id đã có. Lookup tồn tại profile chạy read-only transaction, việc đọc Redis tách khỏi empty SUPPORTS scope để không giữ connection khi worker mở transaction riêng.

GET kiểm tra dirty row của chính người gọi bằng primary-key lookup để giữ read-your-writes. Top chung vẫn eventual theo worker, không tuyên bố transaction chung hai hệ thống. Query cấu hình một feature khi Redis tắt hoặc đang ghi giữ findById như cũ.

SQL aggregate dùng MATERIALIZED để không tính lại phần earned/scores trong nested loop. Benchmark bulk fixture phải ANALYZE trước cả hai nhánh; đã phát hiện thống kê cũ có thể chọn nested-loop 999.000 phép so khớp dù chỉ 1.000 người. Không dùng số liệu đó để gán lợi ích cho Redis. Không đổi planner toàn cục hoặc thêm index thiếu bằng chứng.
