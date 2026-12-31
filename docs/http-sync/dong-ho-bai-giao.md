# Kiểm thử đồng hồ bài giao

## Kết quả kiểm thử cục bộ ngày 31/12/2026

Các kịch bản trong bảng đều đạt. Trong lần chạy Unity Editor nối trực tiếp với Spring và PostgreSQL, thao tác cuối ở 295 ms. Unity đợi thêm 2,2 giây rồi gửi. Máy chủ nhận ở 2.558,332 ms kể từ lúc cấp đề và chỉ tính 295 ms. Lấy lại kết quả vẫn được 1.000/1.000 điểm và chỉ có một biên nhận trong cơ sở dữ liệu.

| Thành phần | Số ca đạt | Phạm vi |
|---|---:|---|
| Backend | 852 | Kiểm thử đơn vị và tích hợp. Đã loại các lần chạy lặp khỏi tổng số |
| Unity | 1.109 | 648 EditMode, 460 PlayMode và 1 lần nối với Backend thật trên máy. Bỏ qua 1 ca chụp ảnh do chưa cấu hình thư mục |
| AdminUI | 153 | Kiểm thử giao diện quản trị, kiểm tra mã và dựng bản phát hành. Bỏ qua 1 ca Redis |

Các độ trễ 0–30 giây và khoảng bảo trì trong bảng được mô phỏng trên dữ liệu thử. Đợt này chưa đo tải đồng thời trên máy chủ triển khai hoặc thử mạng di động trên thiết bị thật.

## Điều kiện đạt

Lượt hợp lệ phải có cùng điểm trên biên nhận và báo cáo giảng viên cho dù thời gian gửi hay xử lý khác nhau. Máy chủ xác minh thao tác trên đề đã cấp, kiểm tra tính liên tục của nhật ký và đối chiếu mốc kết thúc với đồng hồ cấp đề, giờ nhận và thao tác đã ghi. Sai số đồng hồ cho phép 1 giây chỉ áp dụng khi đối chiếu dữ liệu. Hạn nộp vẫn giữ nguyên.

## Kịch bản đối chiếu

Điểm dưới đây dùng thang 100 của báo cáo. Trường `timeScore` trên API dùng thang 1.000.

| Trường hợp | Điều kiện | Kết quả cần đạt |
|---|---|---|
| Mạng chậm | Selection Sort, 60 giây trên 300 giây, không lỗi, gửi chậm 0, 1, 5, 10 hoặc 30 giây | Cả năm lượt đều 80 điểm và 60 giây |
| Ứng dụng tạm dừng sau thao tác thắng | Thao tác giây 60, tạm dừng giây 64, tiếp tục giây 67, ghi xong giây 69 | 80 điểm, chốt thời gian tại giây 60 |
| Bảo trì bị bỏ lỡ giữa hai lần kiểm tra | Lượt 91 giây, lớp dừng từ giây 25 đến 30, truyền thêm 5,5 giây | 86 giây và 71,3 điểm. Bản trước tính 69,6 điểm |
| Khoảng dừng chồng nhau | Thuật toán dừng từ giây 25 đến 85, nền tảng dừng từ giây 30 đến 50, lượt dài 91 giây | Trừ 60 giây một lần, còn 31 giây và 89,6 điểm |
| Chơi lại từ nhật ký đã khôi phục | Mốc thô 91 giây, đồng hồ hiển thị đã trừ 60 giây | Giữ 31 giây và 89,6 điểm |
| Người chơi ẩn ứng dụng | Đề đã cấp 111 giây, người chơi thao tác trong 20 giây, không có bảo trì | 111 giây và 63 điểm |
| Bubble Sort | Lượt 15 giây trên 60 giây, dừng 5 giây trong lượt, truyền thêm 0 hoặc 10 giây | 10 giây và 83,3 điểm |
| Bảo trì khi đang truyền | Bubble Sort kết thúc giây 15, bảo trì từ giây 17 đến 22, nhận giây 25 | 15 giây và 75 điểm |
| Chờ xử lý qua hạn | Giữ khóa tài khoản hoặc bảng điểm sau khi nhận đủ bằng chứng, sau đó cho hạn cá nhân đi qua | Giữ điểm của bài đúng hạn. Bài mới đến trễ không thay thế kết quả đã ghi |
| Biên thời gian | Kiểm tra điều kiện nhận ngay trước hạn, đúng hạn và sau hạn của lượt Selection Sort và Stack Push | Chỉ mốc trước hạn được chấp nhận |
| Chưa đủ bằng chứng | Chỉ gửi log Selection Sort, để đề hết thời gian rồi mới gửi thao tác xác nhận | Không tạo biên nhận nộp bài |
| Gửi lặp | Gửi lại nhật ký cuối và lấy lại kết quả sau hạn | Một biên nhận, không nhân đôi điểm, thành tích hoặc thông báo |
| Dữ liệu mâu thuẫn | Mốc kết thúc sớm hơn thao tác, vượt giờ nhận hoặc bằng chứng sai | Từ chối và không tạo biên nhận |
| Quiz | Nhận câu trả lời trước hạn, chờ ghi điểm đến sau hạn, gửi lại đáp án khác | Giữ kết quả của lần nộp hợp lệ ban đầu |

## Cách kiểm tra lại

Chạy trên PostgreSQL dành riêng cho kiểm thử. Các ca tích hợp thay đổi giờ cấp đề và khoảng bảo trì của dữ liệu thử. Các ca nộp sát hạn giữ khóa thật trên PostgreSQL để phân biệt lúc nhận và lúc xử lý. Không cần thay đổi đồng hồ hệ điều hành.

```powershell
./mvnw.cmd '-Dtest=ClassroomOperationsIntegrationTest,BubbleInteractionIntegrationTest,AssignmentCloseIntegrationTest,QuizSessionsIntegrationTest,LearnerIntegrationTest,InstructorProgressRulesTest' test
```

Trong Unity Test Runner, chạy `LessonRoundSessionTests`, `GameplayBatchingTests` và `ProgressSyncContractTests`. Ca chạy riêng `AssignedSelectionKeepsTheWinningClockAcrossDelayedDelivery` cần Spring trên `127.0.0.1:28132`. Dùng tài khoản thử đã nhận bài Selection Sort dễ, tăng dần, đầu vào `[2,1,3,4,5]`, thời lượng 300 giây. Biến môi trường `ALGOVENTURE_CLOCK_FIXTURE` trỏ tới tệp JSON tạm có ba trường `email`, `password`, `assignmentId`. Chỉ dùng dữ liệu thử và xóa tệp khi xong.

## Triển khai

Cập nhật Backend trước Unity. Nhật ký cũ thiếu mốc thô sẽ dùng thông tin còn lại trong nhật ký. Nếu không đủ dữ liệu để dựng lại thời điểm thao tác, độ chính xác khi khôi phục có thể kém hơn bản mới. Không tự chấm lại biên nhận cũ. Mạng mất kết nối cho tới khi hết hạn vẫn có thể làm bài nộp trễ dù thao tác cuối xảy ra trước hạn.
