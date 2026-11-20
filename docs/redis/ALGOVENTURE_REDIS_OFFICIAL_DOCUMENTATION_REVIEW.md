# Đối chiếu tài liệu Redis và Spring
Đọc README, DATABASE, INTEGRATION, BACKEND_ARCHITECTURE_REVIEW và các điểm liên quan leaderboard trong ba repo. Chưa có Redis dependency, config hoặc lớp cache dùng chung. Tài liệu ERD cũ không thay schema SQL hiện hành.

Nguồn chính thức đọc ngày 19/11/2026:
- https://redis.io/docs/latest/develop/data-types/sorted-sets/ — ZSET cho top/rank; score double, member trùng cập nhật tại chỗ.
- https://redis.io/docs/latest/develop/using-commands/transactions/ — MULTI/EXEC chỉ nguyên tử trong Redis, không thể commit chung với PostgreSQL.
- https://redis.io/docs/latest/develop/using-commands/pipelining/ — giảm round-trip; không thay giao dịch hoặc Lua.
- https://redis.io/docs/latest/develop/clients/client-side-caching/ — client tracking khác cache React/Unity; không cần bật tracking cho client game.
- https://redis.io/docs/latest/operate/oss_and_stack/management/security/ — network riêng, ACL, TLS; không public credential.
- https://redis.io/docs/latest/operate/oss_and_stack/management/persistence/ — AOF/RDB giảm thời gian hồi phục, không thay source of truth.
- https://redis.io/docs/latest/develop/use/patterns/ — URL chuyển tới clients/patterns; dùng cache-aside phù hợp workload.
- https://docs.spring.io/spring-boot/3.5/appendix/application-properties/index.html — prefix spring.data.redis, Boot 3.5.16 quản lý phiên bản Lettuce/Spring Data.

Chọn StringRedisTemplate, JSON DTO có schema version trong key, không Java native serialization hoặc polymorphic class name. Dùng Lua đọc top/rank/profile cùng snapshot; pipeline khi ghi batch rebuild. Outbox PostgreSQL đảm bảo rollback không sinh cập nhật. Rebuild có PostgreSQL advisory transaction lock chung với worker, không lock Redis hết hạn có thể để writer cũ ghi đè.

Không chọn write-behind Redis→PostgreSQL, Redis làm authority, Redlock, Pub/Sub làm cơ chế invalidation duy nhất, hoặc Redis session migration trong đợt này. Session là yêu cầu định hướng trong bản capstone, thay đổi auth/session không cần cho tối ưu leaderboard và có phạm vi riêng.

Thiết kế dùng lệnh Redis phổ biến (ZADD/ZRANGE/ZRANK/HSET/EVAL/SET NX PX), target Redis >=7, kiểm chứng bằng Redis thực tế ghi trong implementation report. Redis Cluster cần các key cùng hash tag; mọi key cùng leaderboard tag.


Bổ sung tài liệu Spring Data JPA transactionality: https://docs.spring.io/spring-data/jpa/reference/jpa/transactions.html . Query method tự khai báo không tự nhận transaction mặc định như CRUD kế thừa; lookup mới được gắn readOnly rõ ràng. Spring Data JPA/Redis thực tế 3.5.13 do Boot 3.5.16 quản lý.
