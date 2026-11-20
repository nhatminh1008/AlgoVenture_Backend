# Redis AlgoVenture — thay đổi và luồng hoạt động

Cập nhật ngày 20/11/2026. Báo cáo này mô tả bản tích hợp sau khi pull code mới; các báo cáo trong docs/redis có ghi chú lịch sử không thay thế bản này.

## 1. Đã pull và xử lý gì?

| Repo | main lấy từ GitHub |
|---|---|
| Backend | dfac230 — đề cây/đồ thị mới và điểm từng chặng |
| ADMIN_UI | e2661fb — giao diện cấu hình bài học mới |
| Unity | b3f8a13 — gameplay, điểm theo thời gian và đề ngẫu nhiên mới |

Backend có 3 xung đột: GameServiceImpl, LegacyFlywayIntegrationTest và FlywayCompatibilityIntegrationTest. Đã giữ gameplay/điểm từ main, giữ tầng Redis và kiểm tra đầy đủ cả migration cũ lẫn mới. ADMIN_UI và Unity pull fast-forward, không có conflict source.

GitHub đã phát hành V48__store_verified_stage_scores.sql. Migration Redis chưa phát hành được chuyển sang V49__redis_projection_outbox.sql, không sửa V48 hoặc checksum lịch sử. Mọi migration/test chỉ chạy trên PostgreSQL riêng. Thay đổi local Neon, .env, .env.local và .vsconfig không đưa vào commit.

Bản Redis từ origin/dev đã được duyệt hợp nhất vào origin/main ngày 20/11/2026 cho cả ba repo. Code được giữ nguyên so với các commit dev đã nghiệm thu; lần hợp nhất chỉ bổ sung cập nhật trạng thái trong redis.md. Các JSON publish ghi lại lần kiểm thử trên dev và tiếp tục áp dụng cho cùng code trên main. Các file Redis đã bàn giao trước pull được giữ bằng stash riêng trong Backend; không xóa stash hoặc reset công việc local.

## 2. Công thức điểm: theo main mới nhất

Nguồn chính thức cho bảng xếp hạng hiện là game_stage_scores, không còn phép đếm completion × 100 của phiên bản trước pull.

- Chỉ xét hàng ranked=true do Backend xác minh; bài giao có ranked=false không góp điểm bảng xếp hạng.
- Với mỗi người/bài/chặng, lấy MAX(time_score); sau đó cộng các điểm tốt nhất.
- All-time lọc earned_at từ Unix epoch; weekly lọc từ thứ Hai 00:00 Asia/Ho_Chi_Minh, rồi mới lấy MAX. Điểm cao tuần trước không che điểm hợp lệ trong tuần này.
- Làm lại chặng thấp điểm hơn không giảm tổng; đạt điểm cao hơn chỉ thay phần tốt nhất của chặng đó.
- Một lượt/chặng không được ghi trùng nhờ khóa chính của V48.
- Không tạo điểm giả cho completion lịch sử chưa có bằng chứng chấm chặng. Không backfill hoặc sửa tiến độ cũ.
- Learner Active có game_id được xếp hạng. Admin/Instructor vẫn đăng nhập và chơi theo chính sách hiện hành, không tự trở thành Learner trong bảng hạng.
- Đồng điểm: ID tăng dần. Có Top 100, hạng cá nhân ngoài Top 100 và người 0 điểm.

Điều kiện hoàn thành bài/đủ các chặng vẫn do gameplay service quyết định riêng. Redis không đổi công thức, không chấp nhận điểm do client tự gửi và không quyết định quyền truy cập.

## 3. Luồng chấm bài và cập nhật Redis

~~~text
Unity gửi thao tác / nộp bài qua API hiện có
    ↓
Backend kiểm tra tài khoản, attempt, đề, thao tác và thời gian
    ↓
PostgreSQL transaction
    ├─ lưu điểm chặng đã xác minh / completion / tiến độ theo nghiệp vụ
    └─ trigger V49 đánh dấu leaderboard_outbox cùng transaction
    ↓ COMMIT
Redis worker lấy dirty revision đã commit
    ↓
Tính lại tổng điểm chính thức của người chơi từ PostgreSQL
    ↓
Lua cập nhật ZSET bằng tổng tuyệt đối + revision fencing
    ↓
Ack đúng revision trong outbox khi Redis thành công
    ↓
GET /api/game/leaderboard → Top 100 + hạng người gọi
    ↓
Unity hiển thị qua Backend API
~~~

Outbox gộp tối đa một hàng dirty/người, không chứa điểm client yêu cầu. Worker mặc định 1 giây, tối đa 100 người/batch. Nếu có bản ghi mới trong khi worker xử lý, revision mới không bị ack nhầm.

Không dùng ZINCRBY để cộng điểm theo số lần nhận request. Nếu Backend dừng sau ghi Redis nhưng trước ack PostgreSQL, chạy lại vẫn ghi tổng tuyệt đối, không cộng trùng. PostgreSQL advisory lock serialize worker/rebuild giữa các Backend instance; revision chặn dữ liệu cũ đến trễ.

Redis key có namespace môi trường/DB/schema, version và ngày đầu tuần. ZSET lưu điểm âm nội bộ để ZRANGE/ZRANK giữ đúng điểm giảm dần + ID tăng dần; JSON trả điểm dương. Generation chỉ được publish khi đủ dữ liệu. Không FLUSHDB hoặc KEYS trên Redis dùng chung.

## 4. Luồng Admin đổi cấu hình → Game nhận mới

~~~text
ADMIN_UI service gọi PUT /api/admin/... qua cookie + CSRF
    ↓
Backend kiểm tra quyền, validate và lưu PostgreSQL
    ↓
Trigger tăng shared_cache_versions trong cùng transaction
    ↓ COMMIT
Lần GET kế tiếp đọc revision mới → không chọn cache cũ
    ↓
Backend tải cấu hình mới, ghi JSON cache theo revision mới
    ↓
Unity đọc API / refresh theo lịch khoảng 10 giây hoặc khi focus
~~~

Backend không đợi TTL hết để Admin thay đổi có hiệu lực. Cache-aside có JSON kiểu cụ thể; key chứa revision/view, TTL 5 phút + jitter. Trong transaction ghi, bỏ qua cache để không công bố dữ liệu chưa commit. SET NX PX lock và single-flight có giới hạn chống nhiều request cùng tải dữ liệu cold.

Invalidation Backend không phải push trực tiếp đến màn hình client đang mở. Portal dùng response/refetch hiện có; Unity giữ lịch refresh và bản offline hiện có.

## 5. Đồng bộ FE — BE — Unity

| Phần | Thực hiện |
|---|---|
| Backend | Redis configuration, ZSET, worker, reconciliation, versioned shared cache, V49, metrics và test |
| ADMIN_UI | Giữ API client/settings service; thêm test hợp đồng dùng chính service đăng nhập/settings qua Vite proxy thật |
| Unity | Giữ API/gameplay mới từ main; test Play Mode chơi Bubble, so điểm bảng hạng với TimeScore xác nhận, đăng xuất và login bằng client mới |
| Tất cả | Chỉ giao tiếp qua HTTP API Backend; Redis credential chỉ ở Backend |

Các API dùng Redis: /api/game/leaderboard, /api/game/lesson-rules, /api/game/curriculum, /api/instructor/curriculum (phần catalog dùng chung), /api/game/features, /api/game/settings và achievement availability.

Không cache toàn bộ /api/game/me/state. Chỉ tái dùng lesson rules chung bên trong. Không dùng Redis làm nguồn chính thức cho mật khẩu/OTP/token, session, role/status, attempt, điểm/sao/tiến độ, lớp học, bài giao hoặc quiz.

Không cần thêm Redis SDK/host/password vào React hay Unity. Sandbox vẫn offline, không phát sinh lưu dữ liệu Sandbox lên Backend.

## 6. Khi Redis lỗi, mất key hoặc dữ liệu lệch

- PostgreSQL vẫn lưu dữ liệu chính thức và outbox; /api/health không fail chỉ vì cache down.
- Worker có retry/cooldown tối đa 30 giây; Lettuce có reconnect riêng. Không đảm bảo khôi phục ngay lập tức khi Redis vừa online.
- Leaderboard fallback PostgreSQL có single-flight và snapshot ngắn 2 giây. Người đang có dirty revision được đọc dữ liệu mới; khi contention cao GET có thể 503 để bảo vệ DB.
- Redis thiếu/corrupt key có rebuild từ PostgreSQL, không lấy Redis ghi ngược vào DB.
- Reconciliation mặc định 10 phút so dữ liệu và thay generation khi cần. Không rebuild toàn bộ mỗi GET.
- Generation cũ cùng tuần/đang dựng có TTL ngắn khoảng 2 phút; active/tuần cũ retention 8 ngày.
- Restore DB về thời điểm cũ phải dùng namespace mới để tránh projection/revision từ tương lai.

## 7. Cấu hình cần dùng

Mặc định REDIS_ENABLED=false; .env thật giữ nguyên. .env.example có:

~~~dotenv
REDIS_ENABLED=false
REDIS_NAMESPACE=algoventure:dev:database-name
REDIS_HOST=127.0.0.1
REDIS_PORT=6379
REDIS_USERNAME=
REDIS_PASSWORD=
REDIS_TLS=false
REDIS_DATABASE=0
REDIS_CONNECT_TIMEOUT=300ms
REDIS_TIMEOUT=300ms
REDIS_SYNC_DELAY=1000
REDIS_RECONCILE_DELAY=600000
~~~

Cùng DB/schema và cùng môi trường phải dùng cùng namespace; môi trường/DB/restore khác phải dùng namespace khác. Production cần Redis private network, ACL và TLS thích hợp. Không commit mật khẩu. Tham khảo docs/redis/REDIS_OPERATIONS.md trước triển khai.

Đã kiểm tra Redis 8.0.5 standalone, PostgreSQL 18, Spring Boot 3.5.16, Spring Data Redis 3.5.13 và Lettuce 6.6.0.RELEASE. Chưa kiểm tra Redis Cloud TLS/ACL thật, Cluster/Sentinel hoặc SLA 2.000 người đồng thời.

## 8. Kết quả nghiệm thu sau pull

Kết quả chính xác của bản tích hợp được tổng hợp tại docs/redis/evidence/publish-summary.json. Bảng này được cập nhật sau khi chạy xong, trước commit/push cuối.

| Kiểm tra | Kết quả |
|---|---|
| Backend clean verify trên PostgreSQL/Redis riêng | 474 ca, 0 failure, 0 error, 3 skipped; BUILD SUCCESS |
| Flyway/Hibernate | V48/V49 hợp lệ; nâng cấp lịch sử và schema validation đạt |
| Redis functional | 14 ca leaderboard, 7 shared cache và 2 kỳ tuần đạt |
| ADMIN_UI build/lint/unit | Build/lint exit 0; 37 unit đạt, 1 opt-in bỏ qua; 1 warning duplicate key cũ |
| Portal service qua HTTP proxy thật | 1/1 đạt: login, cookie/CSRF, cập nhật settings, Game thấy revision mới, restore/logout |
| Unity Edit Mode | 320/320 đạt |
| Unity Play Mode suite | 48 đạt, 0 lỗi, 11 bỏ qua do fixture/điều kiện |
| Unity live khi Redis bật | 1/1 đạt; Bubble 1000 điểm, 3 sao; login client mới khôi phục Score/TimeScore/sao/tiến độ |
| Unity live khi Redis tắt thật | 1/1 đạt; stage/completion 1→2, pending outbox 1 |
| Redis phục hồi | Không restart Backend; pending 1→0, stage/completion giữ 2; ZSET đúng 1000 |
| /api/health | UP cả khi Redis chạy và tắt |
| Benchmark mới: SQL / Redis | Avg 230.13 / 188.89 ms; P95 364.62 / 373.02 ms |

Có 160/160 cache hit sau warm-up. Avg cải thiện trong mẫu nhưng P95/P99 chưa cải thiện; chưa đủ bằng chứng giảm tail latency hoặc đạt 2.000 concurrent. Không cherry-pick benchmark cũ hoặc bật Redis production từ số đo này.

Ba skipped Backend gồm hai ca cần AI thật và benchmark opt-in; benchmark đã chạy riêng ở cả hai nhánh. Tên skipped Unity và raw kết quả ở publish-summary.json. Lần setup fixture live đầu tiên chạy khi seed chưa commit gây rollback/deadlock ở SQL chuẩn bị và leaderboard chưa bật; đã chờ seed commit, chuẩn bị lại fixture và chạy đạt. Không sửa migration đã phát hành, validation hoặc business rule để bỏ lỗi. /api/health là health probe, không được dùng thay readiness/seed completion khi triển khai/test.

Benchmark cũ dùng completion × 100 không được đem so trực tiếp với công thức chặng mới. Số đo mới nếu có được gắn rankingModel=verified-stage-bests-v1. Benchmark local qua MockMvc không chứng minh hiệu năng HTTP/TLS production hoặc 2.000 concurrent.

## 9. Các file chính

- cache/: RedisCacheProperties, RedisAvailability, VersionedCache.
- leaderboard/: LeaderboardSource, LeaderboardService, LeaderboardRedisStore, LeaderboardProjection, LeaderboardJobs, LeaderboardPeriod.
- V49__redis_projection_outbox.sql; không sửa V1–V48.
- GameServiceImpl, GameFeatures, CatalogServiceImpl, AdminServiceImpl, AchievementService và AccountRepository.
- RedisLeaderboardIntegrationTest, RedisSharedCacheIntegrationTest, LeaderboardPeriodTest, RedisLeaderboardBenchmarkTest và các test Flyway/cleanup liên quan.
- ADMIN_UI: tests/redisContract.test.js.
- Unity: Tests/PlayMode/RedisBackendContractTests.cs.
- redis.md tại cả ba repo và runbook Backend.

Chưa bật Redis hoặc nâng migration trên DB gốc. Các dịch vụ dùng để test nằm ở cổng riêng và được dừng sau nghiệm thu. Không đưa .runtime, JAR, database, log chứa token hoặc credential vào Git.
