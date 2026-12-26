# Tải hồ sơ và nhận đề với 2.000 người chơi

Đo ngày 26/12/2026 trên nhánh `codex/http-sync-performance`. Mã kiểm thử nằm trong [GamePlayerLoadTest.java](../../src/test/java/edu/algoventure/GamePlayerLoadTest.java). Đối chiếu [bản trước](./isolated-before.json) với [bản sau](./isolated-after.json) bằng cùng mã kiểm thử. [Đợt đo ban đầu](./paced.json) từng ghi nhận p95 tải hồ sơ 598 ms và nhận đề 2.163 ms.

## Kết quả chính

Với 2.000 người vào trong 20 giây, p95 tải hồ sơ giảm từ 477 xuống 12 ms và nhận đề từ 1.375 xuống 8 ms. Nhóm 200 người đầu vẫn chờ lâu hơn. Khi 2.000 người gửi cùng lúc, p95 lần lượt là 1.721 và 703 ms. Hai đợt dồn tải này đều đạt đỉnh 2.000 yêu cầu đang chờ và không gặp lỗi kết nối. Lượng SQL giảm từ 25 xuống 18 câu cho mỗi hồ sơ sau khi chơi, từ 6 xuống 3 câu cho mỗi đề.

**Hai điểm cần theo dõi trước khi triển khai**

- Khi 2.000 người cùng kiểm tra phiên, 72 phiên phải thử lại, so với 30 trên bản trước. Tỷ lệ 3,6% vượt mục tiêu 0,1%. Tất cả thành công sau một lần thử lại. Cần đo riêng đường truyền, hàng đợi kết nối của hệ điều hành và proxy trên môi trường đích.
- P95 gửi bản ghi cuối tăng từ 17 lên 124 ms và nộp kết quả từ 28 lên 136 ms. Lượt đo khi máy bận cũng ghi nhận độ trễ tăng ở hai thao tác này. P95 nộp vẫn dưới mục tiêu 1 giây. Dữ liệu hiện có chưa xác định nguyên nhân tăng. Khi thử trên staging cần đo riêng thời gian ghi và chờ khóa ở cuối lượt.

## Người chơi cùng hoạt động

Cả 2.000 tài khoản đã có mã game. Người chơi vào trong 20 giây, mỗi người tải hồ sơ, đọc thông báo và nhận đề tìm kiếm tuyến tính mức dễ. Mỗi phiên gửi bản ghi đầu sau 15–30 giây. Máy chủ phải xác nhận đủ 2.000 lượt đang mở rồi mới cho người đầu tiên nộp. Sau khi tất cả nộp xong, mỗi tài khoản đọc lại hồ sơ. P95 là mốc thời gian mà 95% yêu cầu hoàn tất trong khoảng đó hoặc nhanh hơn. Thời gian HTTP tính từ lúc gửi đến lúc nhận đủ phản hồi, trước khi phân tích JSON.

| API | Trước p50 | Trước p95 | Trước p99 | Sau p50 | Sau p95 | Sau p99 |
| --- | ---: | ---: | ---: | ---: | ---: | ---: |
| Hồ sơ khi vào bản đồ | 11 ms | 477 ms | 970 ms | 4 ms | 12 ms | 147 ms |
| Nhận đề | 5 ms | 1.375 ms | 1.770 ms | 3 ms | 8 ms | 333 ms |
| Hồ sơ sau khi chơi | 8 ms | 10 ms | 12 ms | 6 ms | 9 ms | 11 ms |
| Thông báo | 4 ms | 166 ms | 306 ms | 2 ms | 9 ms | 58 ms |
| Bản ghi đầu | 7 ms | 13 ms | 27 ms | 7 ms | 12 ms | 22 ms |
| Bản ghi cuối | 7 ms | 17 ms | 70 ms | 7 ms | 124 ms | 393 ms |
| Nộp kết quả | 12 ms | 28 ms | 85 ms | 10 ms | 136 ms | 405 ms |

P95 đọc hồ sơ lần đầu giảm 97,5%. P95 nhận đề giảm 99,4%. Pha chơi trước và sau dùng lần lượt 233.800 và 176.677 câu SQL do ứng dụng gửi, giảm 24,4%. Đỉnh số luồng chờ kết nối PostgreSQL ghi nhận được là 190 trước và 54 sau. Lấy mẫu mỗi 25 ms nên có thể bỏ sót đỉnh ngắn. Số lệnh SQL là chênh lệch thống kê từ `pg_stat_statements`, có thể thiếu một phần nếu PostgreSQL loại các mục thống kê ít dùng.

| P95 từ lúc gửi đến khi đọc xong JSON | 200 người đầu, trước | 200 người đầu, sau | 1.800 người sau, trước | 1.800 người sau, sau |
| --- | ---: | ---: | ---: | ---: |
| Hồ sơ | 1.024 ms | 241 ms | 217 ms | 7 ms |
| Nhận đề | 1.780 ms | 357 ms | 136 ms | 5 ms |

**Trường hợp lần đầu vào game.** [Thử riêng với 2.000 tài khoản chưa có hồ sơ game](./first-login.json) ghi nhận p95 tạo và tải hồ sơ 52 ms, nhận đề 39 ms, đọc lại hồ sơ 21 ms. Lượt này dùng cùng mã xử lý hồ sơ và nhận đề, trước điều chỉnh kiểm tra bảo trì cho giao dịch JPA lồng nhau. Không gồm xác thực mật khẩu.

## Dồn 2.000 yêu cầu vào từng API

Sau khi chơi xong, các phiên giả lập cùng chờ một tín hiệu mới gửi GET hồ sơ. Khi đợt này kết thúc, 2.000 phiên lại cùng chờ tín hiệu để POST xin thêm một đề. Đề bổ sung chỉ dùng để đo thời gian cấp đề. Không tạo lượt hoàn thành thứ hai. Tại thời điểm này máy chủ đã xử lý một lượt cho mỗi người chơi.

| API | Trước p50 | Trước p95 | Trước p99 | Sau p50 | Sau p95 | Sau p99 |
| --- | ---: | ---: | ---: | ---: | ---: | ---: |
| GET /api/game/me/state | 2.141 ms | 2.456 ms | 2.463 ms | 1.456 ms | 1.721 ms | 1.726 ms |
| POST /api/game/me/search-challenges | 1.152 ms | 1.405 ms | 1.408 ms | 430 ms | 703 ms | 720 ms |

| API | Đỉnh HTTP trước | Đỉnh HTTP sau | Lỗi kết nối ban đầu trước | Lỗi kết nối ban đầu sau | Xong cả nhóm trước | Xong cả nhóm sau |
| --- | ---: | ---: | ---: | ---: | ---: | ---: |
| Hồ sơ | 2.000 | 2.000 | 0 | 0 | 2.469 ms | 1.791 ms |
| Nhận đề | 2.000 | 2.000 | 0 | 0 | 1.448 ms | 726 ms |

Đỉnh HTTP đếm yêu cầu đang chờ ở client khi cùng phát lệnh cho 2.000 luồng. Khi chưa kết nối được, bộ thử đợi 2–5 giây rồi thử lại tối đa một lần. Không gửi lại POST khi chưa rõ máy chủ đã xử lý hay chưa. Thời gian xong cả nhóm gồm cả chờ thử lại. Các phân vị tính theo từng yêu cầu HTTP, kể cả lần kết nối thất bại. Riêng đợt kiểm tra kết nối ban đầu của `sync-status` có 30 lỗi kết nối lần đầu trước và 72 sau, tất cả được khôi phục sau thử lại.

Tổng thời gian xử lý cả đợt kiểm tra kết nối ban đầu của bản mới là 5.720 ms. Tỷ lệ lỗi kết nối lần đầu là 3,60%. Khi rải lượt quay lại trong 4 giây, không có lỗi và p95 là 6 ms. Đây là pha kiểm tra phiên, tách riêng khỏi cấp đề và đọc hồ sơ.

## Lượt đo khi máy còn chạy kiểm thử khác

Trong điều kiện máy bận, cả hai API khi vào bài cũng nhanh hơn trên bản mới. Đợt này chạy trước cặp đo chính. [Bản trước](./before-entry.json) có sẵn 4.000 tài khoản thử và [bản sau](./after-entry.json) có 6.000. Các bộ kiểm thử khác cùng dùng CPU và ổ đĩa trong một phần thời gian, với mức tải khác nhau. Vì thế không thể quy toàn bộ chênh lệch cho thay đổi mã. [Đối chiếu PostgreSQL](./integrity.json) cũng khớp đủ lượt, điểm và biên nhận.

| Thao tác | Trước p95 | Sau p95 |
| --- | ---: | ---: |
| Tải hồ sơ | 849 ms | 40 ms |
| Nhận đề | 1.437 ms | 23 ms |
| Tải lại hồ sơ | 10 ms | 7 ms |
| Tải hồ sơ đồng loạt | 2.568 ms | 1.749 ms |
| Nhận đề đồng loạt | 940 ms | 871 ms |
| Bản ghi cuối | 32 ms | 127 ms |
| Nộp kết quả | 30 ms | 100 ms |

Đợt kiểm tra kết nối đầu tiên qua `sync-status` có 21 lỗi trước và 70 lỗi sau. Tất cả đều thành công sau một lần thử lại. Cả hai đợt dồn tải riêng cho hồ sơ và nhận đề đều không có lỗi kết nối. Gửi bản ghi cuối và nộp kết quả chậm hơn ở p95 trong lần đo khi máy bận.

## Kiểm tra dữ liệu

- Cả hai lượt chính có 2.000 tài khoản riêng, mỗi lượt xác nhận 2.000 người cùng chơi, 2.000 lượt hoàn thành, 2.000 biên nhận, 2.000 mục lịch sử luyện tập và 2.000 bản ghi điểm.
- Có 200 người gửi lại cùng nhật ký cuối và yêu cầu hoàn thành với mã lượt cũ. Cả 2.000 tài khoản đọc lại đúng tên, có quy tắc bài học và có đúng một mục lịch sử cho bài vừa chơi. Mỗi tài khoản có đúng hai đề sau cả đợt dồn tải.
- [Kiểm tra chéo bằng SQL](./check-entry.sql) trên hai cơ sở dữ liệu ghi nhận 11.970 sự kiện trước và 12.037 sự kiện sau. Số sự kiện tùy vào đề ngẫu nhiên. [Kết quả đối chiếu](./isolated-integrity.json) khớp với bộ đếm và số thứ tự sự kiện cuối của từng lượt. Mỗi lượt có đúng một bản ghi điểm. Không phát hiện thiếu hoặc trùng kết quả trong các lần chạy này.
- Bộ Maven mặc định có 735 bài, 710 qua, không có lỗi và 25 bỏ qua. Trong số đó có 22 bài Redis và 2 bài kết nối AI thật không bật, cùng bài tải chạy riêng. Đã kiểm tra 507 tệp nguồn và tài nguyên trùng với bản dùng trong bài tải và bộ kiểm thử cuối. Mã tạo tải của hai bản giống nhau.

## Các thay đổi chính

1. Xác thực JWT bằng một truy vấn lấy các trường cần thiết và trạng thái bảo trì. Vẫn so khớp email, mã tài khoản, vai trò, trạng thái và phiên bản xác thực ở mỗi yêu cầu. Khi có sẵn giao dịch JPA, dùng trạng thái bảo trì của giao dịch để thấy cả thay đổi chưa ghi xuống PostgreSQL.
2. Hồ sơ dùng một truy vấn tổng hợp để xác định những dữ liệu đã có. Chỉ đọc các phần cần thiết, vẫn giữ khóa đọc tài khoản, lịch sử tối đa 50 lượt, dữ liệu khách, điểm và quyền mở bài.
3. Chuẩn bị quy tắc bài học dùng chung và bộ chuyển đổi JSON khi khởi động. Kiểm tra phiên bản danh mục khi đọc và chỉ cập nhật bản lưu chung sau khi giao dịch thành công. Toàn bộ dữ liệu cá nhân vẫn được đọc riêng.
4. Giảm bước tra lại tài khoản khi nhận đề. Ghi trực tiếp đề có UUID mới, giữ xác minh quyền, độ khó và cấu hình. Phân tích chuỗi độ khó một lần theo các giá trị hợp lệ. Kiểm thử giữ quy tắc chỉ nhận chữ thường.

## Phạm vi và cách chạy lại

Máy Windows 20 luồng logic, 32 GB RAM. Java 21, Spring Boot, Tomcat và PostgreSQL 19 trên cùng máy. Hikari tối đa 10 kết nối, Redis và AI ngoài tắt. Dùng JWT riêng cho từng tài khoản giả lập và HTTP qua loopback. Cặp đo chính chạy nối tiếp sau khi bộ kiểm thử backend kết thúc. Bản mới chạy trước, tiếp theo là bản cũ. Mỗi bản dùng một bản sao riêng từ cùng dữ liệu PostgreSQL có sẵn 8.000 người thử và thêm 2.000 tài khoản mới. Mỗi tiến trình khởi động lại JVM. Trước khi đo có 50 lượt gọi kiểm tra phiên, chưa tải hồ sơ hay nhận đề. Thời gian có thể dao động theo tải máy, khởi động JVM và dữ liệu hiện có. Không suy rộng thành công suất production. Bài thử không bao gồm Internet, TLS, 2.000 Unity Player, đăng nhập bằng mật khẩu đồng loạt, hồ sơ có lịch sử dài hoặc các loại đề khác. Chưa triển khai lên máy chủ thật.

Dùng [hướng dẫn tạo cơ sở dữ liệu thử riêng](./README.md#chạy-lại-bài-tải). Giữ nguyên các biến kết nối và cờ bật thử tải trong hướng dẫn, rồi đặt thêm các tùy chọn sau trước khi chạy Maven.

```powershell
$env:AV_TEST_PLAYERS = '2000'
$env:AV_TEST_IMMEDIATE_CHECKPOINT = 'false'
$env:AV_TEST_NEW_PROFILE = 'false'
$env:AV_TEST_BURST_ENTRY = 'true'
.\mvnw.cmd -B -ntp '-Dtest=GamePlayerLoadTest' test
Get-Content .\target\game-load.json
```

Đặt `AV_TEST_NEW_PROFILE=true` và `AV_TEST_BURST_ENTRY=false` nếu muốn đo riêng người chưa có hồ sơ game. Mỗi lần chạy tạo dữ liệu giả mới. Để đối chiếu bằng SQL, chạy [check-entry.sql](./check-entry.sql) trên cơ sở dữ liệu thử ngay sau đợt 2.000 tài khoản với `AV_TEST_BURST_ENTRY=true`, trước khi tạo nhóm tiếp theo. Cột `http` trong JSON tách theo từng pha. Trường `server` tổng hợp theo đường dẫn trong bộ lọc HTTP, gồm cả đợt đọc lại và đợt dồn tải. Trường `byArrival` đo hai nhóm người vào đầu và sau trong pha chơi.
