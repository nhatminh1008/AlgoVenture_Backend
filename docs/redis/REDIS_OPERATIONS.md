# Vận hành Redis AlgoVenture

PostgreSQL tiếp tục xác nhận tài khoản, quyền, attempt, điểm chính thức, sao và tiến độ. Redis chỉ giữ dữ liệu dẫn xuất; không cache session, token hoặc quyết định chấp nhận completion.

## Cấu hình và triển khai

REDIS_ENABLED=false mặc định. Chưa thay .env thật, chưa nâng DB gốc, chưa bật Redis trên môi trường dùng chung. Mọi instance nối cùng database/schema phải dùng cùng Redis/namespace; database, schema, môi trường hoặc bản restore khác phải dùng namespace khác.

.env.example có REDIS_ENABLED, REDIS_NAMESPACE, REDIS_HOST, REDIS_PORT, REDIS_USERNAME, REDIS_PASSWORD, REDIS_TLS, REDIS_DATABASE, REDIS_CONNECT_TIMEOUT, REDIS_TIMEOUT, REDIS_SYNC_DELAY, REDIS_RECONCILE_DELAY. Mặc định connect/command timeout 300ms, worker 1s và tối đa 100 người/batch, reconciliation 10 phút. Namespace chỉ dùng chữ/số, dấu hai chấm, gạch ngang/gạch dưới, không chứa dữ liệu cá nhân, credential hoặc dấu ngoặc nhọn.

Boot 3.5.16 quản lý Spring Data Redis 3.5.13, Lettuce 6.6.0.RELEASE, Micrometer 1.15.12. Đã kiểm chứng bằng Redis 8.0.5 standalone và PostgreSQL 18. Chưa kiểm chứng Redis Cluster/Sentinel failover hoặc Redis Cloud TLS/ACL thật.

Redis dùng chung cần mạng riêng, ACL tối thiểu và TLS khi qua mạng không tin cậy. Client cần nhóm lệnh string/hash/sorted-set, EVAL/EVALSHA/SCRIPT và EXPIRE/PEXPIRE/DEL cho namespace ứng dụng; không cần FLUSHDB/FLUSHALL/CONFIG. Kiểm tra script/cluster policy của nhà cung cấp trước bật. Không đưa credential vào Frontend hoặc Unity.

Có thể dùng Redis Docker chính thức cho local, chỉ bind loopback. Máy này dùng binary Redis test giải nén trong .runtime, không cài hoặc thay dịch vụ hệ thống. Binary và dữ liệu test không đưa vào Git.

## Migration

V49 chỉ thêm sequence, leaderboard_outbox, shared_cache_versions, function và trigger. Giữ V1–V48, dữ liệu cũ và lịch sử Flyway. Không repair. Trigger function giữ search_path của schema lúc Flyway chạy để không ghi outbox nhầm schema.

Trước nâng cấp môi trường có dữ liệu: backup có thể phục hồi, chạy cùng source trên bản phục hồi riêng, đối chiếu migration/checksum và dữ liệu. Sau quy trình triển khai của nhóm mới migrate DB thật. Không xóa migration đã phát hành.

Khi Redis tắt/down, outbox gộp tối đa một hàng/người cần đồng bộ. Bật lại có thể rebuild từ PostgreSQL. Không xóa outbox để xử lý lỗi.

## Nhất quán và giới hạn

Điểm chặng đã xác minh (game_stage_scores) và dirty outbox commit cùng transaction. Worker/rebuild dùng PostgreSQL advisory transaction lock để serialize trên nhiều instance trong cùng DB. Worker chỉ ack đúng revision đã đọc; revision mới phát sinh trong khi đang xử lý không bị xóa.

Redis dùng ZADD tổng điểm tuyệt đối, không ZINCRBY. Sequence fencing chặn gói cũ đến trễ. GET leaderboard lookup dirty row của người gọi theo primary key và đồng bộ riêng người đó khi cần, giữ read-your-writes. Top chung có độ trễ worker mặc định khoảng 1s, lâu hơn khi backlog; PostgreSQL và Redis không phải giao dịch đồng bộ.

Shared cache đọc version PostgreSQL rồi chọn JSON theo version. Sau commit, key cũ không còn được chọn dù chưa hết TTL. Trong transaction ghi, bỏ qua cache; rollback không công bố DTO.

Profile đã khởi tạo không bị khóa lại chỉ để đọc leaderboard. Khởi tạo lần đầu vẫn lock và kiểm tra lại để không cấp trùng game_id. Luồng completion giữ lock xác minh của chính nó.

## Rebuild và lỗi Redis

Cold miss/mất key: chỉ một worker/rebuild giữ advisory lock. Generation chỉ publish khi đủ ZSET all-time/weekly và cards. Batch chưa publish và generation cũ cùng tuần hết hạn khoảng 2 phút. Generation đang dùng và snapshot tuần cũ retention 8 ngày. Week key là ngày thứ Hai theo Asia/Ho_Chi_Minh.

Reconciliation so điểm, thành viên và hồ sơ với PostgreSQL rồi thay generation. Không sửa PostgreSQL từ Redis.

Redis lỗi có timeout và cooldown tăng tối đa 30s; outbox được giữ. Leaderboard fallback PostgreSQL có single-flight và snapshot ngắn 2s; người đang dirty không nhận snapshot cũ. Khi nhiều request tranh tải snapshot, có thể trả 503 để bảo vệ DB. Client có thể thử lại; completion không mất.

Shared cache có lock theo key, TTL 5 phút + jitter 1–30s, fallback local giới hạn 64 entry theo version. Lock bận/tải quá chậm cũng có thể trả 503. Redis không quyết định role/status, quyền lớp hoặc điểm chính thức.

Unity giữ bản offline và lịch refresh khoảng 10s/focus như hiện tại; không có live push mới. Backend vẫn xác minh gameplay. Sandbox tiếp tục offline.

## Quan sát

Micrometer cung cấp algoventure.cache.requests (domain/result), errors, schema.errors, load, version.reads; algoventure.leaderboard.source.queries, dirty.reads, events, drift, sync.errors, outbox.pending, sync.lag.seconds, reconciliations.

Dùng counter tổng hợp, không log mọi request. Log retry/sự cố không chứa token/email/password. Cảnh báo pending/lag tăng, schema errors, eviction hoặc memory pressure. INFO MEMORY/STATS/COMMANDSTATS/CLIENTS nên lấy bằng tài khoản vận hành riêng. Chưa dựng dashboard/alert production hoặc hiệu chỉnh ngưỡng SLA.

Actuator chỉ expose health/info mặc định và đi qua Security hiện có; không expose env/configprops. Mail health chỉ tắt trong profile test vì JavaMailSender là mock; validation/OTP vẫn được kiểm tra. /api/health nghiệp vụ độc lập Redis.

Memory budget phụ thuộc số learner và kích thước avatar_image. Ưu tiên noeviction khi cache/leaderboard chung instance để lỗi ghi được phát hiện. Missing-key có rebuild. AOF/RDB giúp khôi phục nhanh hơn nhưng không thay PostgreSQL/outbox. Không FLUSHDB trên Redis chia sẻ.

Khi restore PostgreSQL về thời điểm cũ, dùng namespace mới để tránh fencing/projection từ tương lai rồi rebuild. Tắt REDIS_ENABLED và khởi động lại toàn bộ instance là rollback tính năng, không rollback migration/dữ liệu.

## Chạy kiểm thử

Luôn dùng PostgreSQL test mới riêng qua TEST_DB_URL, TEST_DB_USER, TEST_DB_PASSWORD và CONSOLIDATION_TEST_DB_URL. Không trỏ vào DB đang sử dụng. Một số fixture lâu đời của suite giả định DB sạch; không dùng lại DB của lần chạy bị ngắt/lỗi.

Đặt ALGOVENTURE_REDIS_TEST=true, APP_REDIS_ENABLED=true, SPRING_DATA_REDIS_HOST/PORT, namespace riêng, APP_REDIS_SCHEDULING_ENABLED=false rồi chạy RedisLeaderboardIntegrationTest, RedisSharedCacheIntegrationTest, LeaderboardPeriodTest. Test gọi worker trực tiếp để kiểm soát thứ tự.

Benchmark opt-in: ALGOVENTURE_BENCHMARK=true, ALGOVENTURE_BENCHMARK_PHASE=<tên>, chạy RedisLeaderboardBenchmarkTest. Tạo/xóa fixture redis-bench-*, tuyệt đối không dùng DB thật. Đo 160 request/16 threads qua MockMvc, không đo đường truyền HTTP/TLS hay 2.000 concurrent. JSON target có histogram, số statement Hibernate/JDBC và EXPLAIN; không commit log chứa token.

Unity RedisBackendContractTests cần ALGOVENTURE_REDIS_TEST_API trỏ Backend loopback trên DB riêng, bật leaderboard, Publish Bubble và legacy registration chỉ ở fixture. Ca này chơi gameplay thật, nộp bài, đọc bảng xếp hạng, đăng xuất, đăng nhập client mới và xác minh dữ liệu từ Backend. Không dùng Gmail/Google hoặc secret của người dùng.

## Đồng bộ main ngày 20/11/2026
V48__store_verified_stage_scores.sql giữ nguyên từ GitHub; Redis là V49 chưa phát hành trước lần tích hợp này. Ranking hiện hành cộng MAX(time_score) cho từng user/lesson/stage có ranked=true, lọc earned_at theo kỳ trước MAX. Không lấy completion cũ để tạo điểm 100 hoặc backfill điểm chưa được xác minh. Outbox theo thay đổi game_stage_scores và hồ sơ/role/status, không theo completion đơn thuần. Không thêm ngưỡng phải đủ 3 chặng cho rank vì main hiện ghi nhận từng chặng; điều kiện hoàn thành bài vẫn do gameplay service xác minh riêng.
