> Bản ghi trước khi pull ngày 20/11/2026, dựa trên c6af543 và quy tắc ranking cũ. Không dùng số liệu/công thức này làm nghiệm thu bản tích hợp mới. Xem ../../redis.md và evidence/publish-summary.json cho bản hiện hành.

# Baseline trước Redis
Đo code gốc c6af543 trước sửa application source, PostgreSQL 18 riêng loopback:55571, 1.000 learner và 4.697 completion tổng hợp. MockMvc chạy qua security/controller/service/JPA thật. 10 warm-up, 160 request/16 threads, Hikari test tối đa 4 kết nối. Không có HTTP socket/TLS, không đại diện production hay 2.000 concurrent.

Average 575.76 ms; P50 572.99 ms; P95 734.47 ms; P99 835.38 ms; throughput 26.66 request/s. Hibernate prepare count 960 = 6/request (không tính JDBC trực tiếp). Heap cuối mẫu 78,938,688 bytes, không phải peak. EXPLAIN aggregate 4.294 ms, 4.697 rows, shared hit 103, partial unique index được dùng. Không thêm index khi chưa có bằng chứng thiếu index. Chưa đo CPU peak hoặc pool time series.

Lần đầu fixture chưa bật leaderboard nên API 404; đã sửa fixture, không sửa nghiệp vụ. Baseline đo thành công lần sau. JSON raw lưu ở evidence/redis-benchmark-baseline.json.

## Đối chiếu cuối
Số trên là lượt baseline ban đầu, không dùng làm cặp so sánh cuối. Đã chạy lại main sau ANALYZE fixture: P95 773,05 ms. Xem ALGOVENTURE_REDIS_PERFORMANCE_COMPARISON.md và raw baseline-analyzed.json cho phương pháp và so sánh công bằng với SQL-only/Redis.
