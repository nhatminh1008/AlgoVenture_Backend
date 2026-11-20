> Bản ghi trước khi pull ngày 20/11/2026, dựa trên c6af543 và quy tắc ranking cũ. Không dùng số liệu/công thức này làm nghiệm thu bản tích hợp mới. Xem ../../redis.md và evidence/publish-summary.json cho bản hiện hành.

# Đo hiệu năng Redis: kết quả và giới hạn

Đo ngày 19–20/11/2026 trên máy local, PostgreSQL 18 và Redis 8.0.5 riêng. Mỗi nhánh dùng 1.000 Learner, 4.697 completion tổng hợp, 10 warm-up, 160 request/16 threads, Hikari tối đa 4 connection. Baseline main và bản mới đều ANALYZE fixture trước đo. Request đi qua MockMvc + Security + controller + service + PostgreSQL/Redis thật. Không đo HTTP socket, TLS, trình duyệt hoặc 2.000 người đồng thời.

| Phiên bản | Avg ms | P95 ms | P99 ms | request/s | Tổng DB statements/160 request |
|---|---:|---:|---:|---:|---:|
| Main nguyên bản c6af543, sau ANALYZE | 566.46 | 773.05 | 895.93 | 27.08 | 960 |
| SQL đã tối ưu, Redis tắt | 210.51 | 335.99 | 397.96 | 70.74 | 800 |
| Bản cuối, Redis bật và warm | 163.24 | 272.53 | 387.71 | 95.62 | 800 |

Redis giảm P95 thêm 18.9% so với SQL đã tối ưu trong cặp đo bản cuối. So với main nguyên bản, phần cải thiện còn bao gồm thay đổi SQL, bỏ lock khởi tạo profile không cần thiết khi đọc leaderboard và single-flight. Không quy toàn bộ lợi ích cho Redis.

Lần đo riêng có instrumentation hit/miss: 160 hit, 0 miss, hit rate 100% sau warm-up; P95 257.49 ms. Hit rate này không đại diện production hoặc cold cache.

Các lượt đo chuẩn hóa trước đó cho P95 SQL khoảng 219–336 ms, Redis khoảng 179–273 ms. Kết quả biến động theo JIT, GC và tải máy. Đây là các mẫu ngắn, chưa có confidence interval hoặc long soak test.

Redis không loại bỏ mọi truy vấn PostgreSQL: auth/status vẫn kiểm tra nguồn chính; shared version và dirty row cá nhân vẫn được lookup. SQL-only và Redis đều ghi nhận 800 statements/160 request nhưng workload khác nhau: Redis bỏ aggregate toàn bộ completion trên đường đọc warm, thay bằng các lookup có giới hạn. Số statement không tự chứng minh chi phí DB bằng nhau.

## EXPLAIN và thống kê
Raw JSON đính kèm có EXPLAIN ANALYZE/BUFFERS của aggregate, source query, số prepared statements Hibernate và JDBC instrumented. Baseline query nguyên bản không có JDBC trực tiếp; bản mới đếm cả hai loại, không so riêng Hibernate rồi gọi đó là tổng query.

Bulk fixture lúc chưa ANALYZE từng gây kế hoạch nested-loop khoảng 999.000 lần so khớp cho 1.000 người. Bản mới materialize earned/scores để tránh tính lại aggregate. Không lấy lượt thiếu thống kê làm benchmark cuối; không sửa planner toàn cục hoặc thêm index khi chưa có bằng chứng.

## Phạm vi bằng chứng
- Các JSON delivery, baseline-analyzed, redis-hit-metrics là các lượt chính của báo cáo này.
- Những JSON khác giữ lại quá trình thử nghiệm và chẩn đoán, không dùng thay số đo cuối.
- Heap cuối mẫu không phải peak; không suy ra memory saving từ các mẫu chịu GC khác nhau.
- Chưa đo CPU/pool time series, Redis Cloud/TLS, Cluster/Sentinel failover, k6 qua HTTP hoặc mục tiêu 2.000 concurrent.
- Các nhóm shared configuration đã test tính đúng đắn/invalidation, chưa có benchmark tách riêng từng API. Một lookup version cộng Redis RTT có thể không nhanh hơn một query nhỏ; cần số liệu môi trường thật trước khi mở rộng.
