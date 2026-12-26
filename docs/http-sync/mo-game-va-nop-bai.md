# Mở game và nộp kết quả với 2.000 người chơi

Đo ngày 26/12/2026 trên nhánh cục bộ `codex/http-sync-performance`. Dùng [cùng kịch bản tạo tải](../../src/test/java/edu/algoventure/GamePlayerLoadTest.java) để so sánh [trước](./finish-clean-before.json) và [sau](./finish-warm.json). [Đợt trước](./ho-so-va-nhan-de.md) chưa phân biệt lần mở ứng dụng của khách với kiểm tra phiên sau đăng nhập.

P95 từ lúc gửi nhật ký cuối đến khi nhận biên nhận giảm từ **256 ms xuống 39 ms** trong lịch nộp trải đều 20 giây. Riêng POST nộp kết quả giảm từ 84 xuống 22 ms. Trong lượt đo chính của bản cuối, cùng nhóm 2.000 người kết nối thành công ngay lần đầu ở cả pha khách và pha có JWT. P95 cho khách giảm từ 3.647 xuống 2.779 ms. P95 kiểm tra phiên đã đăng nhập tăng từ 1.783 lên 2.039 ms, dù thời gian hoàn tất cả nhóm giảm từ 5.505 xuống 2.045 ms do không phải thử lại.

Có ba lượt đo riêng, lần lượt gồm bản trước tối ưu, [bản trung gian](./finish-clean-after.json) và bản cuối có chuẩn bị truy vấn đọc khi khởi động. Mỗi lần dùng bản sao mới của cùng dữ liệu. Phép đo chính đối chiếu hai đầu. Các số đo chỉ phản ánh các lượt chạy trên máy thử. Chưa đủ để xác nhận công suất trên máy chủ thật.

**Giới hạn còn lại**

Khi cả 2.000 người cùng nộp, p95 riêng bước POST đạt 5.067 ms, vượt mục tiêu 1 giây. Đợt kiểm tra phiên cá nhân dồn vào máy chủ vừa khởi động còn gặp lỗi kết nối ban đầu. Xem [bài thử nộp đồng loạt](#khi-2000-người-cùng-nộp-kết-quả).

## Mở game

Mỗi lượt bắt đầu bằng 2.000 phiên khách cùng được phát lệnh ở thời điểm ứng dụng sẵn sàng. Bản trước kiểm tra ngay. Bản sau rải lần gọi tự động từ 0 đến 1,5 giây, chọn riêng cho từng máy. Đăng nhập thủ công và gửi tiến độ vẫn có thể chạy ngay. Máy chủ thử nghiệm đóng kết nối sau mỗi phản hồi khách để bộ tạo tải không dùng lại kết nối của phiên khác. Máy chủ ghi nhận 2.000 cổng nguồn riêng trong mỗi lượt.

Tiếp theo là đợt 2.000 phiên đã đăng nhập cùng gửi yêu cầu, không thêm thời gian rải. Trước đợt này có 50 lượt làm nóng bằng JWT. Đo từ phía máy tạo tải. P95 nghĩa là 95% lượt hoàn tất trong khoảng thời gian đó hoặc nhanh hơn.

| Thao tác | Trước p50 | Trước p95 | Trước p99 | Sau p50 | Sau p95 | Sau p99 |
| --- | ---: | ---: | ---: | ---: | ---: | ---: |
| Khách từ lúc phát lệnh đến khi nhận phiên | 3.510 ms | 3.647 ms | 3.657 ms | 2.635 ms | 2.779 ms | 2.787 ms |
| HTTP khách lần đầu | 3.073 ms | 3.511 ms | 3.600 ms | 1.873 ms | 2.542 ms | 2.615 ms |
| Đã đăng nhập từ lúc phát lệnh đến khi nhận phiên | 1.425 ms | 1.783 ms | 3.187 ms | 1.871 ms | 2.039 ms | 2.044 ms |
| HTTP cá nhân lần đầu | 1.293 ms | 1.668 ms | 1.763 ms | 1.741 ms | 1.985 ms | 2.009 ms |
| Quay lại ứng dụng trong 4 giây | 4 ms | 16 ms | 31 ms | 3 ms | 4 ms | 6 ms |
| Đứng yên | 2 ms | 3 ms | 4 ms | 2 ms | 2 ms | 3 ms |

| Pha | Đỉnh HTTP trước | Đỉnh HTTP sau | Lỗi kết nối đầu trước | Lỗi kết nối đầu sau | Xong cả nhóm trước | Xong cả nhóm sau |
| --- | ---: | ---: | ---: | ---: | ---: | ---: |
| Khách | 1.996 | 2.000 | 5 | 0 | 5.367 ms | 2.790 ms |
| Đã đăng nhập | 2.000 | 2.000 | 22 | 0 | 5.505 ms | 2.045 ms |
| Hồ sơ đồng loạt | 1.901 | 2.000 | 0 | 0 | 2.045 ms | 1.881 ms |
| Nhận đề đồng loạt | 2.000 | 2.000 | 0 | 0 | 845 ms | 934 ms |

Đỉnh HTTP đếm các yêu cầu đang chờ ở phía máy tạo tải. Mốc bắt đầu của hai dòng đo đến khi nhận phiên tính từ lúc phát lệnh chung, gồm cả lịch chờ và thử lại. Hai dòng HTTP đo từng yêu cầu đầu tiên, kể cả kết nối lỗi. Chỉ khi chưa thiết lập được kết nối mới thử lại tối đa một lần sau 2–5 giây. Các lần nộp lặp bên dưới được chủ động gửi với cùng mã lượt.

## Nộp kết quả

Người chơi vào bài trong 20 giây, luyện tìm kiếm tuyến tính mức dễ. Mỗi phiên gửi bản ghi đầu sau 15–30 giây. Đợi đủ 2.000 người cùng có lượt chơi được máy chủ xác nhận, sau đó rải đợt kết thúc trong 20 giây. Thời gian từ lúc gửi nhật ký cuối đến khi nhận biên nhận được đo trực tiếp trên từng người, gồm cả phân tích phản hồi. Không cộng hai phân vị p95.

| Thao tác | Trước p50 | Trước p95 | Trước p99 | Sau p50 | Sau p95 | Sau p99 |
| --- | ---: | ---: | ---: | ---: | ---: | ---: |
| Gửi nhật ký cuối bằng PUT | 8 ms | 72 ms | 354 ms | 6 ms | 16 ms | 86 ms |
| Nộp kết quả bằng POST | 12 ms | 84 ms | 338 ms | 10 ms | 22 ms | 106 ms |
| Từ nhật ký cuối đến biên nhận | 21 ms | 256 ms | 579 ms | 16 ms | 39 ms | 164 ms |
| Gửi lại cùng nhật ký | 6 ms | 47 ms | 288 ms | 5 ms | 10 ms | 76 ms |
| Nộp lại cùng mã lượt | 7 ms | 47 ms | 151 ms | 6 ms | 19 ms | 89 ms |
| Tải hồ sơ | 5 ms | 32 ms | 240 ms | 5 ms | 26 ms | 171 ms |
| Nhận đề | 3 ms | 47 ms | 400 ms | 3 ms | 16 ms | 192 ms |
| Hồ sơ sau khi chơi | 6 ms | 9 ms | 11 ms | 5 ms | 8 ms | 9 ms |
| Gửi bản ghi đầu | 8 ms | 14 ms | 23 ms | 5 ms | 9 ms | 15 ms |

| P95 theo lịch vào bài | 200 người đầu trước | 200 người đầu sau | 1.800 người còn lại, bản trước | 1.800 người còn lại, bản sau |
| --- | ---: | ---: | ---: | ---: |
| Nhật ký cuối | 426 ms | 89 ms | 18 ms | 9 ms |
| Nộp kết quả | 390 ms | 124 ms | 25 ms | 14 ms |

| Pha | SQL trước | SQL sau | Đỉnh chờ kết nối DB trước | Đỉnh chờ kết nối DB sau |
| --- | ---: | ---: | ---: | ---: |
| Khách | 2.000 | 79 | 191 | 0 |
| Đã đăng nhập | 4.000 | 2.000 | 0 | 182 |
| Đứng yên | 4.000 | 2.000 | 0 | 0 |
| Chơi và nộp | 176.726 | 132.620 | 62 | 37 |

Đếm câu SQL ngoài cùng theo chênh lệch `pg_stat_statements` trong cơ sở dữ liệu của bài thử. Trong lần đo chính của bản cuối, 2.000 GET khách dùng 79 câu SQL do có thể gom các lần đọc đang chờ. Mỗi GET cá nhân giảm từ hai câu xuống một. Số luồng chờ kết nối PostgreSQL lấy mẫu mỗi 25 ms, có thể bỏ sót đỉnh ngắn.

## Vì sao đo lại sau khi giảm số truy vấn

Trong lượt chạy riêng của [bản trung gian](./finish-clean-after.json), số câu SQL pha chơi giảm từ 176.726 xuống 132.638. Tuy vậy p95 nộp kết quả là 155 ms, p95 nhật ký cuối 156 ms và cả hai bước 321 ms. Với 200 người đầu, p95 nộp của bản trung gian là 434 ms. [Đối chiếu biên nhận](./finish-clean-integrity.json) vẫn đủ. Bản cuối chuẩn bị các truy vấn chỉ đọc khi máy chủ khởi động, dùng một mã ngẫu nhiên và không tạo tài khoản hay ghi dữ liệu. P95 nộp của 200 người đầu trong lần đo cuối là 124 ms. Tải CPU, I/O và quá trình khởi động JVM đều có thể ảnh hưởng con số, nên cần theo dõi thêm trên staging.

## Khi 2.000 người cùng nộp kết quả

Đây là [đợt riêng trên bản cuối](./finish-stress.json). Sau khi cả 2.000 phiên đều có lượt chơi được xác nhận, mỗi phiên gửi nhật ký cuối ngay. Chờ xác nhận đủ 2.000 nhật ký rồi mới phát lệnh nộp cùng lúc cho cả nhóm. Đỉnh ghi nhận 2.000 lời gọi POST đang chờ ở phía tạo tải. Nhóm kiểm tra ghi trùng chỉ gửi lặp sau khi cả nhóm nộp xong. Đợt này bỏ pha đứng yên và pha khách. Mốc PUT và POST bên dưới tính đến khi xác nhận, kể cả thời gian chờ kết nối lại nếu có.

| Thao tác | p50 | p95 | p99 | Lớn nhất |
| --- | ---: | ---: | ---: | ---: |
| Nhật ký cuối | 3.922 ms | 4.009 ms | 4.037 ms | 4.054 ms |
| Nộp kết quả | 4.996 ms | 5.067 ms | 5.090 ms | 5.125 ms |
| Cả hai bước, gồm chờ cả nhóm | 9.078 ms | 9.182 ms | 9.202 ms | 9.223 ms |

Cột thời gian của hai bước gộp có cả thời gian đợi người cuối cùng tải xong nhật ký. Đây là điều kiện riêng của bài thử. [Kiểm tra PostgreSQL](./finish-stress-integrity.json) có 2.000 lượt hoàn thành và 12.061 sự kiện, mỗi người có đúng một điểm và biên nhận. Trong đợt này không có pha khách để khởi động máy chủ trước. Khi 2.000 phiên đã đăng nhập kiểm tra cùng lúc, 117 kết nối lần đầu gặp lỗi (5,85%). Cả 117 thành công sau một lần thử lại. P95 đến khi nhận phiên là 3.259 ms. Đây vẫn là rủi ro khi cả nhóm kết nối ngay sau khi máy chủ khởi động.

Trong [bài thử ban đầu chưa có thử lại khi gửi cuối lượt](./finish-stress-initial.json), 97 kết nối PUT không thiết lập được. Có 1.903 nhật ký cuối được xác nhận. Vì bài thử đợi đủ 2.000 xác nhận nên chưa gửi POST nào. Đây là nguyên nhân của 2.000 lượt thiếu lịch sử trong báo cáo thử ban đầu. Sau khi bổ sung thử lại, bài thử dùng một nhóm tài khoản mới. Ở lần đo lại, 2.000 PUT và 2.000 POST đều kết nối thành công ngay. Vì vậy bài tải mới chưa đo được việc khôi phục 97 yêu cầu ban đầu. Kiểm thử NUnit riêng kiểm tra điều kiện thử lại. Bộ tạo tải chỉ thử lại khi không mở được kết nối, giữ nguyên mã và nội dung.

## Đo thêm khi máy còn chạy kiểm thử khác

Trước khi chạy riêng, bộ kiểm thử backend cũng dùng CPU và ổ đĩa trên cùng máy với cơ sở dữ liệu độc lập. Hai lượt [trước](./finish-pair-before.json) và [bản trung gian](./finish-pair-after.json) dùng cùng mã thử tại thời điểm đó, trước khi chuẩn bị truy vấn khi khởi động và bổ sung lựa chọn nộp đồng loạt. [Dữ liệu kiểm tra chéo](./finish-pair-integrity.json) đủ điểm và biên nhận.

| Thao tác | Trước p95 | Sau p95 |
| --- | ---: | ---: |
| Mở game của khách, gồm thời gian chờ | 2.609 ms | 2.769 ms |
| Kiểm tra phiên đã đăng nhập, gồm thử lại | 895 ms | 1.942 ms |
| Nhật ký cuối | 598 ms | 134 ms |
| Nộp kết quả | 497 ms | 124 ms |
| Từ nhật ký cuối đến biên nhận | 1.041 ms | 310 ms |

Cả hai bản so sánh khi máy bận đều có 0 lỗi khi khách mở game. Số kết nối phải thử lại trong đợt kiểm tra phiên đã đăng nhập tăng từ 0 lên 5. Cả 5 thành công sau một lần thử lại. P95 từ lúc gửi nhật ký đến khi nhận biên nhận giảm, nhưng thời gian nhận phiên tăng. Các lần đo khác nhau về tình trạng máy và độ nóng của JVM nên cần đối chiếu cả hai cặp.

Ở các lần dò riêng trên máy bận, trước khi gộp lượt đọc công khai, rải trong 0,5 giây, 1 giây và 1,5 giây lần lượt ghi nhận 253, 14 và 0 kết nối khách phải thử lại. Mỗi giá trị chỉ là một lần đo. Mục tiêu của khoảng rải là giảm đỉnh kết nối, không bảo đảm hết lỗi mạng.
## Kiểm tra tiến độ

Trong mỗi lượt so sánh chính, máy chủ lưu đủ 2.000 lượt hoàn thành, 2.000 biên nhận, 2.000 điểm và 2.000 mục luyện tập. Có 200 người gửi lại cả nhật ký cuối và kết quả, máy chủ trả đúng mã lượt và điểm đã xác nhận. Cả 2.000 người đọc lại được đúng tên và một mục lịch sử. Hai đợt dồn thêm 2.000 GET hồ sơ rồi 2.000 POST nhận đề sau khi chơi xác nhận mỗi người có đúng hai đề, chỉ một lượt đã nộp.

[Đối chiếu bằng SQL](./check-entry.sql) cho thấy 12.086 sự kiện trước và 11.930 sau. Số thao tác phụ thuộc đề ngẫu nhiên. [Kết quả bản trước](./finish-clean-integrity.json) và [kết quả bản cuối](./finish-warm-integrity.json) khớp số thứ tự và số lượng sự kiện, tiến độ bài, điểm thời gian 1.000 và ba sao theo kịch bản. Không phát hiện ghi trùng hay thiếu trong các lượt so sánh đã hoàn tất.

Backend có 742 bài trong lần chạy Maven đầy đủ, 717 qua, 0 lỗi, 25 bỏ qua theo cấu hình. Có 22 bài Redis và 2 bài AI thật không bật, 1 bài tải chạy riêng. Các bài kiểm tra gồm hoàn tác khi ghi biên nhận lỗi, gửi lại cùng mã, nhật ký dài qua nhiều lô, phiên bị thu hồi và thay đổi bảo trì. Sau bộ đầy đủ, đã bổ sung chuẩn bị truy vấn đọc lúc khởi động và các lựa chọn tải cuối lượt. Đã chạy lại 160 kiểm thử liên quan trên bản cuối, cả 160 đều đạt. Đã biên dịch thành công bốn thành phần Unity với thư viện Unity 6000.6.0f1, còn cảnh báo CS1701 về netstandard của Newtonsoft.Json. Có 443 kiểm thử NUnit được chọn đã qua. Chưa chạy Unity Editor hoặc Unity Player.

## Thay đổi chính

Mỗi lần gửi trong hàng đợi Unity vẫn giữ mã lượt cũ. Khi có lỗi kết nối và chưa có phản hồi HTTP, ứng dụng đợi 2–5 giây rồi thử thêm một lần nếu tệp, phiên và trạng thái ứng dụng vẫn hợp lệ. Không áp dụng cơ chế này cho HTTP báo lỗi, cấp đề mới hoặc yêu cầu không bảo đảm xử lý lặp. Nếu đã có nhật ký mới, đổi tài khoản hoặc ứng dụng chuyển ra nền thì bỏ lần thử nhanh, để hàng đợi xử lý dữ liệu hiện hành.

1. Unity rải lần tự kiểm tra đầu tiên khi đang ở màn hình vào game. Sau đăng nhập, chỉ bỏ lần kiểm tra trùng khi phiên và cấu hình khớp, dữ liệu vừa tải còn mới và không còn thay đổi cần xử lý.
2. Backend khởi tạo bộ điều phối HTTP, xử lý JSON và siêu dữ liệu kiểm tra đầu vào khi khởi động. Những khách cùng chờ một truy vấn chưa bắt đầu có thể dùng chung kết quả của truy vấn đó. Khách đến sau khi truy vấn bắt đầu sẽ chờ lượt kế tiếp. Dữ liệu cá nhân luôn tách riêng.
3. Kiểm tra phiên cá nhân đọc phiên bản dữ liệu trong cùng câu SQL với trạng thái tài khoản. Phải kiểm tra JWT, mã tài khoản, vai trò và phiên bản xác thực trước khi trả dữ liệu.
4. Khi ghi nhật ký, chỉ đọc nội dung và thời điểm của những sự kiện đã có. Kiểm tra đầy đủ phần cũ, ghi thêm tối đa 64 sự kiện mỗi câu SQL. Nộp kết quả giữ khóa ghi của tài khoản đến hết giao dịch, kiểm tra biên nhận trước khi cấp điểm, tránh tra cứu lại bản ghi chắc chắn mới và lấy hai danh sách thành tích cùng lúc.
5. Tái sử dụng điều kiện mở bài công khai theo phiên bản danh mục. Chỉ công bố dữ liệu sau khi giao dịch thành công. Không thay đổi schema, thời hạn lưu hay nguyên tắc chờ máy chủ xác nhận.

## Phạm vi và cách chạy lại

Máy Windows 20 luồng logic, 32 GB RAM. Java 21, Spring Boot, Tomcat, PostgreSQL 19 và bộ tạo tải chạy cùng máy. Hikari tối đa 10 kết nối. Mỗi phiên có JWT riêng cho phần đã đăng nhập. Mỗi bản dùng bản sao riêng từ cùng dữ liệu có 2.000 tài khoản thử cũ, mỗi lượt tạo thêm 2.000 tài khoản. Bộ kiểm thử backend đã dừng trước cặp đo chính. Đây là HTTP nội bộ, chưa đo 2.000 tiến trình Unity, Internet, TLS, proxy, đăng nhập bằng mật khẩu, tải kéo dài hay mọi loại đề. Chưa triển khai lên máy chủ thật.

Theo [hướng dẫn thiết lập PostgreSQL thử riêng](./README.md#chạy-lại-bài-tải), giữ các biến kết nối, bật thử tải và tắt dịch vụ ngoài. Sau đó chạy các lệnh sau.

```powershell
$env:AV_TEST_PLAYERS = '2000'
$env:AV_TEST_NEW_PROFILE = 'false'
$env:AV_TEST_IMMEDIATE_CHECKPOINT = 'false'
$env:AV_TEST_BURST_ENTRY = 'true'
$env:AV_TEST_GUEST_START_MS = '1500'
$env:AV_TEST_FINISH_BURST = 'false'
.\mvnw.cmd -B -ntp '-Dtest=GamePlayerLoadTest' test
Get-Content .\target\game-load.json
```

Để đo nộp đồng loạt, đặt `AV_TEST_FINISH_BURST=true` và bỏ biến `AV_TEST_GUEST_START_MS` rồi chạy lại trên cơ sở dữ liệu thử riêng. Giá trị `AV_TEST_GUEST_START_MS=0` cho 2.000 khách gửi ngay. Bỏ biến này để chạy bài cũ không có pha khách. Để tái hiện so sánh, dùng cùng mã kiểm thử trên hai phiên bản máy chủ. Chạy `check-entry.sql` sau mỗi lượt với đúng 2.000 người và hai đề mỗi người, trước khi tạo nhóm mới.
