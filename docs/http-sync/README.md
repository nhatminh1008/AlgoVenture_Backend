# Đồng bộ HTTP và thử tải 2.000 người chơi

> [Mở game và nộp kết quả với 2.000 người](./mo-game-va-nop-bai.md) là lần đo mới nhất. Báo cáo tách lần kiểm tra khách đầu tiên, lần kiểm tra đã đăng nhập và thời gian từ lúc gửi nhật ký cuối đến khi nhận biên nhận.

> [Kết quả tối ưu tiếp theo cho hồ sơ và nhận đề](./ho-so-va-nhan-de.md) bổ sung phép đo trước và sau trên cùng kịch bản, kiểm tra lại lịch sử sau khi chơi và hai đợt dồn 2.000 yêu cầu vào từng API. Các số liệu bên dưới là mốc của lần tối ưu đồng bộ ban đầu.

Ngày kiểm tra 26/12/2026. Nhánh làm việc cục bộ `codex/http-sync-performance` trong cả bốn kho. Nền Unity `6aa6029`, backend `5383773`, AdminUI `4a1074e`, AI `adb9d14`. Các thay đổi chưa triển khai lên máy chủ thật.

## Những thay đổi ảnh hưởng đến người chơi

| Trường hợp | Hành vi mới |
| --- | --- |
| Đứng yên ở bản đồ | Sau khi đã tải dữ liệu lần đầu, Unity kiểm tra phiên bản bằng một GET sau 50–70 giây. Mỗi máy chọn thời điểm riêng. |
| Có thay đổi | Chỉ tải lại nhóm dữ liệu liên quan. Trạng thái cá nhân có sẵn quy tắc bài học thì dùng luôn. Danh sách lớp và thông báo chỉ đọc khi cần hiển thị, dữ liệu đổi hoặc phải thử lại. Thông báo bài giao có thể hết hạn theo đồng hồ nên kiểm tra lại sau 5 phút nếu còn loại này. |
| Đang làm bài giao | Kiểm tra quyền riêng sau 15–30 giây và sớm hơn khi đến hạn theo giờ máy chủ. Máy chủ vẫn quyết định quyền bắt đầu và nộp. |
| Đang chơi | Ghi bản chụp vào hàng đợi cục bộ sau thao tác. Cứ 15–30 giây mới yêu cầu gửi nếu có sự kiện mới. Tạm dừng, hoàn thành chặng và kết thúc lượt ưu tiên gửi ngay. Khi kết nối lại có thể gửi thêm dữ liệu còn chờ. |
| Ứng dụng ra nền | Dừng kiểm tra theo lịch, cố gửi phần đang chờ. Khi trở lại, kiểm tra quyền bài giao ngay và rải kiểm tra trạng thái trong 0–4 giây. |
| Mất kết nối | Thử lại lần đầu sau 2–5 giây với lỗi kết nối, 408, 502 hoặc 504. Các lần sau giãn khoảng kiểm tra. Không tự lặp nhanh khi bị từ chối quyền hoặc giới hạn lượt gọi. |
| Lỗi ghi hoặc phản hồi đến muộn | Giữ bản mới nhất theo tệp và tài khoản. Chờ xác nhận đủ nhật ký trước khi gửi hoàn thành. Phản hồi của bản cũ không được xóa hay loại bản mới. Lỗi 400, 404, 409 của bản hiện hành được cách ly để kiểm tra. |

Client đã bỏ WebSocket, cầu nối WebGL và yêu cầu cấp vé kết nối. Backend hiện hành trước thay đổi đã hoàn tác phần WebSocket. HTTP có hai đường dẫn `GET /api/game/sync-status` cho khách và `GET /api/game/me/sync-status` cho tài khoản. V78 và V79 tăng phiên bản ngay trong giao dịch thay đổi. Đổi bài giao cho cả lớp chỉ cần cập nhật một phiên bản lớp. Dữ liệu cá nhân được bảo vệ bằng xác thực hiện có. Không dùng phiên bản thay cho kiểm tra quyền. Redis là tùy chọn.

**Mức giảm khi đứng yên** được tính từ các phép đo riêng. Năm API cũ sau khởi động dùng 2 + 1 + 27 + 2 + 6 câu SQL mỗi chu kỳ 10 giây. Tương đương 30 GET và 228 câu SQL mỗi người mỗi phút. Bài kiểm tra mới đo 4.000 câu SQL cho 2.000 GET cá nhân trong một phút, tính cả xác thực. Trung bình khoảng một GET và hai câu SQL mỗi người mỗi phút, giảm 96,7% lượt gọi và 99,1% số câu SQL. Đây là ước tính cho bản đồ không đổi, không bao gồm đăng nhập, vào bài, đọc lớp, cập nhật nội dung hay nộp kết quả.

## Kết quả thử tải

**Cả hai kịch bản đều ghi đủ 2.000 người, 2.000 lượt hoàn thành, 2.000 biên nhận, 2.000 lượt luyện tập và 2.000 bản ghi điểm.** Hai trăm người gửi lặp cả nhật ký cuối lẫn kết quả. Không thấy mất hay nhân đôi bản ghi trong mẫu thử. Mỗi kịch bản có 12.400 yêu cầu ở pha chơi, gồm 400 lần gửi lặp.

| Thao tác | p95 lịch 15–30 giây | p99 lịch 15–30 giây | p95 khi gửi ngay |
| --- | ---: | ---: | ---: |
| Kiểm tra cùng lúc, lần đầu | 978 ms | 1.000 ms | 2.267 ms |
| Quay lại game trong 4 giây | 17 ms | 72 ms | 10 ms |
| Đứng yên | 4 ms | 6 ms | 10 ms |
| Tải trạng thái | 598 ms | 864 ms | 1.211 ms |
| Thông báo | 165 ms | 678 ms | 1.233 ms |
| Nhận đề | 2.163 ms | 2.513 ms | 1.818 ms |
| Gửi bản ghi đầu | 10 ms | 16 ms | 2.292 ms |
| Gửi bản ghi cuối | 11 ms | 31 ms | 11 ms |
| Nộp kết quả | 18 ms | 63 ms | 17 ms |
| Gửi lại bản ghi cuối | 9 ms | 26 ms | 8 ms |
| Nộp lại kết quả | 11 ms | 23 ms | 13 ms |

**Nút thắt còn lại là lúc vào bài.** Với lịch gửi 15–30 giây, p95 đọc trạng thái là 598 ms, vượt mục tiêu đọc 300 ms. Nhận đề có trung vị 4 ms nhưng p95 đạt 2.163 ms. P95 nộp bài 18 ms đạt mục tiêu 1 giây. Chỉ số PostgreSQL tổng hợp không xác định được nguyên nhân của phần đuôi chậm. Nên đo riêng thời gian chờ hàng đợi, chờ kết nối DB, xử lý ứng dụng và truyền mạng khi thử trên staging. Kịch bản gửi ngay tạo ra độ trễ cao khi vào bài, nhất là lúc đọc trạng thái và ghi nhật ký lần đầu. Các phép đo là từng lượt chạy trên cùng máy, không tách được toàn bộ ảnh hưởng của dữ liệu, bộ nhớ đệm và tình trạng máy.

**Kết nối dồn cùng lúc vẫn có rủi ro.** Lượt theo lịch Unity có 22/2.000 lỗi kết nối lần đầu, lượt gửi ngay có 21/2.000. Sau một lần thử lại, cả hai đều còn 0 lỗi. Tỷ lệ lỗi lần đầu 1,10% và 1,05% vượt mục tiêu 0,1% trong tình huống này. Thời gian hoàn tất cả nhóm, tính cả chờ thử lại, lần lượt là 5.068 ms và 6.400 ms. Kịch bản quay lại game trong 4 giây và các pha chơi không phải thử lại kết nối. Việc gửi lặp kết quả là chủ động.

Đối chiếu bổ sung sau bốn lần chạy với bốn bộ tài khoản giả riêng cho thấy 8.000 lượt hoàn thành và 48.063 sự kiện. Không có lượt thiếu điểm hay trùng điểm. Số sự kiện thực lưu và số thứ tự cuối cùng đều khớp với bộ đếm của từng lượt. Đây là bốn đợt nối tiếp, mỗi đợt 2.000 người.

Xem số liệu gốc của [lượt theo lịch Unity](./paced.json) và [lượt gửi ngay](./immediate.json). Ở hai lần dò tải ban đầu, trước khi có cơ chế thử lại, số kết nối lỗi lần đầu lần lượt là 177 và 24. Hàng đợi Tomcat được tăng giữa hai lần này. Tài nguyên dùng chung với các kiểm thử khác nên không thể quy toàn bộ chênh lệch cho một thay đổi.

## Phương pháp và phạm vi

- Máy Windows có 20 bộ xử lý logic và 32 GB RAM. Java 21, Spring Boot với Tomcat thật, PostgreSQL 19 cục bộ, Hikari tối đa 10 kết nối. Client và máy chủ cùng máy. Hai bài có bảng phân vị đều chạy sau khi bộ kiểm thử backend hoàn tất. Không dùng dữ liệu hay dịch vụ thật.
- Mỗi người có một tài khoản giả và JWT riêng do ứng dụng ký. Gửi HTTP/1.1 tới cổng ngẫu nhiên trên 127.0.0.1 bằng 2.000 luồng ảo Java, dùng chung HTTP client. Bỏ qua bước nhập mật khẩu. Có 50 GET làm nóng, không tính vào các phân vị của từng pha.
- Pha dồn tải mở chốt đồng thời cho 2.000 luồng. Đo riêng các lần đầu và kết nối phải thử lại. Pha quay lại game rải yêu cầu trong 4 giây. Pha chờ rải một GET cho mỗi người trong 60 giây. Đây là các kịch bản riêng với cùng nhóm người dùng.
- Pha chơi rải lượt vào trong 20 giây. Mỗi người đọc trạng thái và thông báo, nhận thử thách tìm kiếm tuyến tính mức dễ, gửi bản chụp đầu theo lịch 15–30 giây hoặc gửi ngay để đo áp lực lúc vào bài. Chỉ khi đủ 2.000 nhật ký được xác nhận mới bắt đầu rải các lượt kết thúc trong 20 giây. Đối chiếu số thứ tự sự kiện và điểm máy chủ phản hồi. Gửi lại nhật ký cuối và yêu cầu xác nhận hoàn thành cho 200 người với đúng mã lượt cũ. Dữ liệu thao tác và điểm đầu vào là mẫu tổng hợp đúng định dạng, không đo thời gian người thật giải bài. Đếm lại người chơi, lượt hoàn thành, biên nhận, lịch sử luyện tập và điểm trong PostgreSQL.
- `peakClientRequests` là số lời gọi HTTP đang chờ trên máy tạo tải. `simultaneousOpenAttempts` là số lượt chơi cùng tồn tại trước khi cho phép hoàn thành. `sqlCalls` đếm các câu SELECT, WITH, INSERT, UPDATE, DELETE cấp trên qua pg_stat_statements trong cơ sở dữ liệu thử. Phân vị đo từ phía client theo mili giây, từng lần gọi riêng, gồm cả lần lỗi.
- Không chạy 2.000 Unity Player. Không đo đường truyền Internet, TLS, proxy, đăng nhập bằng mật khẩu hàng loạt, hết hạn bài giao đồng loạt, suy luận AI thật hay tải kéo dài nhiều giờ. Chưa chứng nhận tải production hoặc trên 2.000 người.

## Kiểm thử khác

| Thành phần | Kết quả |
| --- | --- |
| Backend | 703 qua, 0 lỗi, 25 bỏ qua trong bộ mặc định gồm 22 Redis, 2 AI trực tiếp và 1 bài tải chạy riêng. Đã thử migration và các thay đổi phiên bản. |
| Unity | 7 assembly runtime biên dịch với thư viện Unity 6000.6.0f1, còn cảnh báo CS0169 và CS0649 về trường chưa dùng hoặc chưa được gán trong mã. 450 kiểm thử C# qua trong bộ chạy .NET 8, gồm kiểm tra hàng đợi, sự kiện muộn, lỗi ghi và lịch gửi. Chưa chạy Unity Editor hoặc Player, loại các ca cần runtime gốc khỏi bộ này. |
| AdminUI | Build và lint đạt, 76 kiểm thử qua, 1 kiểm thử Redis bỏ qua. Phân trang 10 lớp kèm tên giảng viên, gộp yêu cầu đồng thời, hủy tìm kiếm cũ và dừng làm mới khi tab ẩn. Trang quản lý người dùng vẫn tải danh sách đầy đủ. |
| AI | 37 kiểm thử dịch vụ và 6 kiểm thử huấn luyện qua. 4 ca cần mô hình thật bị bỏ qua. So sánh trước và sau cho cùng gợi ý trên 27 lịch sử giả từ 1 đến 5.000 lượt. |

## Chạy lại bài tải

Mã kiểm thử nằm tại [GamePlayerLoadTest.java](../../src/test/java/edu/algoventure/GamePlayerLoadTest.java). Dùng PostgreSQL riêng có `pg_stat_statements` trong `shared_preload_libraries` và quyền tạo extension. Tạo cơ sở dữ liệu dùng một lần ở loopback mang tên `av_load_test` hoặc `av_preflight_test`. Bài thử thêm tài khoản và dữ liệu bền, không xóa dữ liệu sẵn có. Dùng bản sao sạch không chứa cấu hình kết nối dịch vụ thật. Cấu hình `TEST_DB_USER` và `TEST_DB_PASSWORD` của máy thử trong môi trường trước khi chạy. Ví dụ PowerShell bên dưới dùng cổng 53902. Đặt AV_TEST_IMMEDIATE_CHECKPOINT thành true để chạy biến thể gửi ngay.

```powershell
$env:TEST_DB_URL = 'jdbc:postgresql://127.0.0.1:53902/av_load_test'
$env:ALGOVENTURE_HTTP_LOAD_TEST = 'true'
$env:AV_TEST_PLAYERS = '2000'
$env:AV_TEST_IMMEDIATE_CHECKPOINT = 'false'
$env:REDIS_ENABLED = 'false'
$env:AI_SERVICE_URL = ''
.\mvnw.cmd -B -ntp '-Dtest=GamePlayerLoadTest' test
Get-Content .\target\game-load.json
```

## Triển khai và giới hạn an toàn dữ liệu

1. Sao lưu, đối chiếu `flyway_schema_history` và thử nâng cấp ở staging. Nhánh hiện tại từng hoàn tác V75–V77. Nếu máy chủ đã chạy các bản đó, đối chiếu schema riêng trước khi nâng cấp, không xóa lịch sử Flyway để bỏ qua lỗi.
2. Triển khai backend có V78–V79 trước Unity và AdminUI. Giữ API cũ trong thời gian chuyển đổi. Theo dõi thời gian chờ kết nối, lỗi 5xx, khóa PostgreSQL, p95 và p99 của nộp bài. Biến `TOMCAT_ACCEPT_COUNT` có giá trị mặc định 2048. Cần kiểm tra giới hạn của hệ điều hành và proxy.
3. Thử trên thiết bị thật với tắt mạng giữa lượt, đóng mở lại ứng dụng, chuyển tài khoản, bảo trì, đổi lớp và hết hạn nộp. Kiểm tra riêng khả năng lưu bền WebGL. Tệp đã ghi có thể dùng lại khi mở game. Nếu thiết bị không ghi được, dữ liệu chỉ có trong RAM sẽ mất khi hệ điều hành đóng ứng dụng. Gỡ game, xóa bộ nhớ ứng dụng hoặc hỏng thiết bị trước khi đồng bộ cũng có rủi ro.
4. Mở dần theo nhóm và đối chiếu số lượt với biên nhận. Chỉ mở rộng khi p95 đọc thường ngày dưới 300 ms, p95 nộp dưới 1 giây, tỷ lệ lỗi dưới 0,1% và không có chênh lệch tiến độ ở môi trường đích. Tách số lỗi ngay lần đầu khỏi số lỗi sau thử lại. Khi cần quay lại phiên bản trước, giữ nguyên hàng đợi trên thiết bị và dữ liệu máy chủ, không xóa các bảng hay bản ghi đang chờ.
