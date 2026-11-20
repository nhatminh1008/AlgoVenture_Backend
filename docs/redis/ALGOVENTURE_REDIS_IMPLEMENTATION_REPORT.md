> Bản ghi trước khi pull ngày 20/11/2026, dựa trên c6af543 và quy tắc ranking cũ. Không dùng số liệu/công thức này làm nghiệm thu bản tích hợp mới. Xem ../../redis.md và evidence/publish-summary.json cho bản hiện hành.

# Báo cáo triển khai Redis AlgoVenture
Ngày 19–20/11/2026, Asia/Saigon. Đã triển khai và kiểm thử trong worktree/DB riêng; chưa commit hoặc push, chưa migrate DB gốc, chưa bật Redis trong .env thật.

## Source và tài liệu
| Repo | Branch được đồng bộ | Commit nền |
|---|---|---|
| Backend | main | c6af543626fe5cd20be39199b844535d27453e63 |
| ADMIN_UI | main | 98083b30750a4419929334d8e01fd9380fc6152c |
| Unity | main | bb58f96997b138c4e25b1427f9f72d238204c0aa |

Backend fast-forward 3 commit, Unity 8 commit, Portal đã mới nhất trước audit. Không xung đột tracked; giữ các file local Neon/.run/Node và .vsconfig. Không reset, clean, repair hay sửa lịch sử Flyway. Hash .env, .env.local và .vsconfig được đối chiếu trước/sau; không công bố nội dung credential.

Đã đọc tài liệu repository, master prompt, phần chức năng/kỹ thuật của file đăng kí capstone.docx và đối chiếu tài liệu Redis/Spring chính thức. Chi tiết tại:
- ALGOVENTURE_REDIS_PRE_IMPLEMENTATION_GIT_REPORT.md
- ALGOVENTURE_REDIS_OFFICIAL_DOCUMENTATION_REVIEW.md
- ALGOVENTURE_REDIS_ARCHITECTURE_AUDIT.md
- ALGOVENTURE_REDIS_ARCHITECTURE_DESIGN.md
- ALGOVENTURE_REDIS_PERFORMANCE_BASELINE.md
- ALGOVENTURE_REDIS_PERFORMANCE_COMPARISON.md
- REDIS_OPERATIONS.md

## Kết quả triển khai
PostgreSQL là nguồn dữ liệu chính thức. Redis chỉ giữ projection và cấu hình dùng chung. Backend kiểm tra attempt, chống trùng, lưu kết quả và dirty outbox trong cùng PostgreSQL transaction. Worker đọc bản đã commit, tính tổng tuyệt đối rồi cập nhật ZSET; chỉ ack revision thực sự xử lý. Redis down hoặc crash trước ack không làm mất sự kiện, retry không cộng lại 100 điểm.

Leaderboard giữ nguyên 100 Ranking Points/bài hoàn thành hợp lệ trên bản đồ, không thay bằng Gameplay Score. Learner Active có game_id mới tham gia rank; Admin/Instructor vẫn xem/chơi theo quyền hiện có. Top 100, hạng riêng ngoài top, người 0 điểm, ID tăng dần khi hòa, player/isPlayer được tính đúng người gọi. Linked chỉ tính đủ stage 1–3; tuần bắt đầu thứ Hai 00:00 Asia/Ho_Chi_Minh.

ZSET dùng score nội bộ âm để ZRANGE/ZRANK giữ điểm giảm dần và ID tăng dần, response trả số dương. ZADD tổng tuyệt đối + fencing revision + generation UUID. Lua publish generation hoàn chỉnh, không công bố batch đang dựng. Advisory transaction lock PostgreSQL serialize worker/rebuild giữa instance. GET kiểm tra dirty row của chính người gọi để giữ read-your-writes; top chung vẫn eventual theo worker mặc định 1s và backlog.

Key có namespace môi trường/DB/schema, version v1 và hash tag leaderboard, tuần có ngày thứ Hai. Không chứa email/password/token. Shared cache JSON kiểu cụ thể, không native Java serialization hay polymorphic class metadata. TTL shared 5 phút + jitter 1–30s; generation đang dùng/tuần cũ 8 ngày, generation đang dựng hoặc cũ cùng tuần khoảng 2 phút.

Invalidation dùng revision PostgreSQL theo algorithms/features/settings/achievement_availability, tăng trong transaction cập nhật của Admin. Đọc sau commit chọn revision mới, không chờ TTL hay phụ thuộc Pub/Sub. Trong transaction ghi, bỏ qua cache để không phát tán DTO chưa commit. Redis SET NX PX lock + local stripes/single-flight chống stampede; local fallback giới hạn 64 entry.

Worker batch 100, retry/cooldown tối đa 30s; reconciliation 10 phút so PostgreSQL và rebuild khi lệch. Redis thiếu/corrupt key có rebuild, không ghi dữ liệu Redis ngược về PostgreSQL. Fallback leaderboard PostgreSQL coalescing + snapshot ngắn 2s, người đang dirty không nhận snapshot cũ; có thể 503 khi contention để bảo vệ DB.

## API và client
| Dữ liệu | Cách tích hợp |
|---|---|
| GET /api/game/leaderboard | ZSET + top100/rank riêng; PostgreSQL fallback |
| GET /api/game/lesson-rules | Shared algorithms DTO cache |
| GET /api/game/curriculum | Shared algorithms/rules; giữ kiểm tra nghiệp vụ |
| GET /api/instructor/curriculum | Tái dùng cache catalog topics |
| GET /api/game/features | Versioned shared feature flags |
| GET /api/game/settings | Versioned settings + achievement availability |
| GET /api/game/me/state | Chỉ tái dùng rules shared; không cache response cá nhân |
| Login/session/role/status/attempt/completion/progress/enrollment/quiz | Giữ nguồn PostgreSQL; không dùng Redis làm thẩm quyền |

Không đổi endpoint, method hoặc JSON contract hiện có. Không thêm endpoint quản trị Redis công khai. ADMIN_UI và Unity tiếp tục gọi Backend API, không có Redis credential trong client.

Portal mutation hiện tại đã thay state/refetch từ response; không cần đổi UI/API service. Đã test qua Vite proxy 15174 → Backend 18081: health, đăng nhập Admin, cập nhật settings và Game đọc cấu hình mới ngay, khôi phục cấu hình test sau kiểm tra. Đây là HTTP integration, không phải thao tác click trình duyệt.

Unity giữ đăng nhập, refresh khoảng 10s/focus, offline cache và Sandbox offline; không thêm live push. Chỉ bổ sung Play Mode integration test cho contract mới, không đổi gameplay client. Không đánh giá Google/SMTP trong phạm vi Redis.

## Migration, dependency, cấu hình và quan sát
V49__redis_projection_outbox.sql chỉ thêm sequence fencing, leaderboard_outbox, shared_cache_versions, function và trigger. Outbox gộp theo user_id/revision, không FK để vẫn xử lý được account đã xóa. Function giữ search_path lúc Flyway migrate. Giữ V1–V48 và dữ liệu cũ; không repair. V49 chỉ chạy trên PostgreSQL test riêng.

Spring Boot 3.5.16 quản lý Spring Data Redis 3.5.13, Lettuce 6.6.0.RELEASE và Micrometer 1.15.12. Redis test 8.0.5 standalone, PostgreSQL 18. Thêm starter-data-redis và actuator bằng version BOM của Boot.

.env.example bổ sung biến opt-in REDIS_ENABLED=false, namespace, host/port, ACL/password/TLS và timeout; không chép credential thật. .gitignore bảo vệ .env.* và giữ .env.example. Timeout connect/command mặc định 300ms. Redis health không làm /api/health nghiệp vụ fail. Actuator chỉ health/info qua Security hiện có; không expose env/configprops.

Micrometer có hit/miss/error/load, source queries, dirty lookups, pending/lag, sync errors, drift/reconciliation. Chưa dựng dashboard/alerts production. REDIS_OPERATIONS.md hướng dẫn namespace, ACL/TLS, memory/noeviction, persistence, rebuild, restore và rollback tính năng.

## Build và test đã chạy
| Phần | Kết quả |
|---|---|
| Backend clean verify + PostgreSQL/Redis thật | 445 tests: 0 failure, 0 error, 3 skipped; BUILD SUCCESS |
| Redis functional mới | 21 ca trong suite: rank/tie/week/linked, rollback/trùng/concurrent, role/status, fencing, crash/ack, dirty revision, reconciliation, invalidation và multi-instance stampede |
| Benchmark opt-in | Đã chạy riêng thành công, gồm hit/miss metrics thật |
| ADMIN_UI npm ci/build/lint/test | Build đạt; lint exit 0 với 1 warning có sẵn; 39/39 test đạt |
| Unity Edit Mode | 321/321 đạt |
| Unity Play Mode toàn bộ | 42 đạt, 0 lỗi, 10 bỏ qua do điều kiện/fixture |
| Unity live API, Redis bật | 1/1 đạt trên bản JAR đã verify |
| Unity live API, Redis tắt thật | 1/1 đạt; chơi, nộp, đăng xuất và login client mới vẫn khôi phục |
| Redis khởi động lại | Tự xử lý outbox 1→0, completion giữ 4, ZSET đúng 100 điểm; không restart Backend |
| /api/health | UP cả khi Redis chạy và ngừng |

Ba skipped Backend: hai ca SimpleKT cần dịch vụ AI thật và benchmark opt-in (đã chạy benchmark riêng). Tên skipped Unity và tổng kết có trong evidence/unity-test-summary.json. Không tắt validation, quyền, OTP hoặc xóa test để suite xanh.

Main nguyên bản trên DB riêng có lỗi test nền đã đối chứng: cleanup FK player_achievements, assertion Bubble scope toàn DB và số migration cũ. Chỉ sửa các test liên quan và tắt mail health trong profile test để sử dụng JavaMailSender mock. Giữ test last-admin và constraints; suite nghiệm thu dùng DB sạch mới, không dùng lại dữ liệu suite từng bị ngắt.

Unity live chơi Bubble nhận 100 Ranking Points và 3 sao, lấy lại completion từ PostgreSQL bằng client mới. Trường GameplayScore của contract Bubble hiện trả null; test xác nhận giữ đúng null và sao, không tuyên bố đã có điểm GameplayScore số. Đây không phải thay đổi Redis hoặc thay công thức điểm.

## Performance
Cùng 1.000 người/4.697 completion, 160 request/16 threads: P95 main 773.05 ms; SQL tối ưu 335.99 ms; Redis warm 272.53 ms. Redis giảm thêm 18.9% P95 trong cặp bản cuối; hit-rate đo riêng 160/160 (100%) sau warm-up. Không quy lợi ích SQL/lock cho Redis. Không suy ra SLA 2.000 concurrent.

Chi tiết raw EXPLAIN, DB query count và biến động các lượt đo ở ALGOVENTURE_REDIS_PERFORMANCE_COMPARISON.md/evidence. Shared cache đã test tính đúng, chưa benchmark riêng từng API.

## File thay đổi
Danh sách chính xác ở evidence/change-manifest.json.
- Backend mới: cache/ (3 class), leaderboard/ (6 class), V49, 4 test mới, tài liệu và evidence tóm tắt.
- Backend sửa: pom.xml, application.properties, .env.example/.gitignore, README/DATABASE; AccountRepository, AchievementService, GameFeatures, AdminServiceImpl, CatalogServiceImpl, GameServiceImpl; 4 test cũ và application-test.properties.
- Unity mới: RedisBackendContractTests.cs + .meta; không đưa ProjectSettings tự sinh bởi Editor test sang repo.
- ADMIN_UI: không đổi source; đã build/lint/test và test HTTP integration.
- Không đưa binary, JAR, log chứa token, mật khẩu, database test hoặc .runtime vào Git.

## Giới hạn và việc tiếp theo
1. Chưa triển khai Redis server production, TLS/ACL thật, Cluster/Sentinel hoặc dashboard/alert. Runbook có hướng dẫn; cần cấu hình dịch vụ thật trước bật.
2. Chưa có benchmark k6/HTTP dài hạn/2.000 concurrent; local MockMvc không chứng minh mục tiêu đó.
3. Shared cache có thêm một lookup revision PostgreSQL; cần benchmark workload thật để quyết định lợi ích từng API.
4. Unity vẫn có khoảng chờ refresh client hiện hành; invalidation Backend không phải push ngay lên màn hình đang mở.
5. Khi Redis down và load cao, fallback có thể trả 503 có giới hạn, không cam kết mọi GET luôn 200. Dữ liệu chính thức vẫn ở PostgreSQL.
6. Việc nâng DB gốc cần quy trình backup/restore thử và triển khai riêng; không tự chạy ứng dụng hiện tại với migration mới vào DB gốc.
7. Giữ nguyên local Neon config chưa commit của người dùng; suite chạy trên source main trong worktree riêng và fixture explicit, không xác nhận cấu hình DB gốc/extension local.
8. Chưa commit/push. Thay đổi sẵn để review; bật Redis cần thêm cấu hình môi trường do nhóm kiểm soát. Mặc định tiếp tục chạy PostgreSQL khi Redis tắt.

Bằng chứng không chứa secret ở docs/redis/evidence; log đầy đủ và database test nằm trong .runtime ignored của worktree test. Không đụng DB gốc, không chạy Flyway repair.
