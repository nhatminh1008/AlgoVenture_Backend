# Vòng đời lớp học, bài giao và kết quả

Tài liệu dành cho người kiểm thử và vận hành ba ứng dụng AlgoVenture. INS dùng trang quản lý giảng dạy, LEARN làm bài bằng Unity và ADM quản lý vận hành. Mọi thời điểm đến hạn được xét theo đồng hồ máy chủ. Ngày và giờ nhập trên giao diện dùng UTC+7.

## Những thay đổi cần triển khai cùng nhau

| Thành phần | Thay đổi | Cần kiểm tra khi nâng cấp |
|---|---|---|
| Backend | Lưu phiên quiz, thiết bị, quyền làm bài, điểm từng chặng, thông báo và tệp điểm cuối | Flyway đã áp dụng thành công V82–V89. Kiểm tra tác vụ chốt hạn và thời điểm dịch vụ báo hoạt động gần nhất. |
| AdminUI | Tạo lớp, quản lý thành viên, cấu hình bài, quản lý đợt giao, kết quả, bảo trì | INS và ADM đăng nhập đúng vai trò. Đợt trùng tên có mã phân biệt. |
| Unity | Mở và khôi phục lượt, gửi nháp, chấm và nhận kết quả, lịch sử lớp đã rời | Cài đặt giữ nguyên mã thiết bị khi đóng và mở lại. Chơi thử trên hai máy thực trước khi phát hành. |

Các bản Unity cũ thiếu mã thiết bị hoặc giao thức bắt đầu quiz có thể bị từ chối khi làm bài. Nên nâng cấp đồng bộ trong cửa sổ bảo trì, tránh thời điểm đang có bài kiểm tra. Cài lại ứng dụng hoặc xóa dữ liệu cục bộ có thể làm thay đổi mã bản cài đặt.

## Nâng cấp dữ liệu

1. Sao lưu cơ sở dữ liệu và thử khôi phục vào môi trường riêng. Ghi nhận số lớp, người nhận, lượt nộp quiz, biên nhận game, bài cũ thiếu hạn và các lớp đang lưu trữ trước khi đổi phiên bản.
2. Khởi động Backend mới trên bản sao. Flyway áp dụng các migration theo thứ tự. Giữ nguyên các migration cũ và lịch sử Flyway.
3. Đối chiếu dữ liệu bằng các truy vấn chỉ đọc bên dưới. Xác minh bài cũ thiếu hạn với INS. Các lớp đã lưu trữ giữ trạng thái lưu trữ. Dữ liệu cũ không cho biết chính xác ai đã yêu cầu lưu trữ, nên cần kiểm tra lại các lớp trước đây ADM khóa bằng cơ chế lưu trữ.
4. Kiểm tra các bước nghiệp vụ trên cả ba ứng dụng. Khi cần quay lui sau nâng cấp có ghi dữ liệu, bảo toàn bản hiện tại và các biên nhận mới, đối chiếu với bản sao đã kiểm chứng trước khi khôi phục. Tránh tự sửa điểm gốc hay xóa lịch sử migration.

| Migration | Phạm vi |
|---|---|
| [V82](../src/main/resources/db/migration/V82__quiz_sessions_and_review.sql) | Một phiên quiz đang mở cho từng cặp bài và người nhận. Lưu thứ tự đề, bản nháp, phiên bản nháp, hạn kiểm tra tiếp theo và quyền công bố đáp án. |
| [V83](../src/main/resources/db/migration/V83__classroom_lifecycle.sql) | Liên kết bài cũ với đợt giao. Tách khóa kỹ thuật và lưu trữ. Lưu người rời lớp, quyền riêng, đợt bù, khoảng gián đoạn, hộp thư và tệp CSV. Cho phép chơi lại game. |
| [V84](../src/main/resources/db/migration/V84__delivery_receipts_and_classroom_indexes.sql) | Giữ hạn gốc khi gửi lại yêu cầu giao bài, bổ sung chỉ mục cho lượt đang làm, lịch sử lớp và khoảng bảo trì. |
| [V85](../src/main/resources/db/migration/V85__pin_legacy_quiz_recipients_and_game_starts.sql) | Cố định người nhận quiz cũ dựa trên danh sách đã lưu, phiên, quyền làm, biên nhận và thông báo liên quan. Ghi nhận lượt game cũ có bằng chứng hoạt động để xử lý đúng khi rời lớp. |
| [V86](../src/main/resources/db/migration/V86__enrollment_time_and_full_removal_audit.sql) | Ghi thời điểm ghi danh mới. Giữ trọn lý do loại, phục hồi lý do dài nếu có bản gốc khớp và giữ lý do quá hạn khi INS đóng muộn. |
| [V87](../src/main/resources/db/migration/V87__classroom_receipt_clocks.sql) | Giữ nháp đã xác thực, giờ lưu và giờ nhận yêu cầu nộp. Thêm chỉ mục phiên mở, thông tin hạn riêng có giờ và mốc hoạt động chung của dịch vụ. |
| [V88](../src/main/resources/db/migration/V88__scope_game_replacements_by_grant.sql) | Tách lịch sử cấp lượt thay thế theo bài, người nhận và chặng. Giữ phạm vi quyền đã ghi cho lượt cũ. |
| [V89](../src/main/resources/db/migration/V89__timestamp_game_challenges_at_issuance.sql) | Đặt giờ cấp đề khi ghi đề vào PostgreSQL. Tránh dùng giờ bắt đầu giao dịch khi phải chờ cấp quyền. Giữ nguyên giờ cấp đề đã có. |

### Đối chiếu khi nâng cấp từ V86

So sánh số dòng phiên, lượt nộp, biên nhận và quyền trước và sau khi nâng cấp trong khoảng tạm ngừng ghi. Sau nâng cấp, hai truy vấn đầu dưới đây phải trả 0. Kiểm tra truy vấn cuối sau khi dịch vụ bắt đầu nhận yêu cầu. Cột `last_seen` phải tiến lên qua các lần kiểm tra nếu tính năng theo dõi đang bật.

```sql
SELECT count(*) AS missing_grants
FROM classroom_rights r JOIN classroom_work w ON w.id = r.work_id
WHERE w.assignment_id IS NOT NULL AND r.replacement_at IS NOT NULL
  AND NOT EXISTS (
    SELECT FROM classroom_game_replacements g
    WHERE g.work_id = r.work_id AND g.user_id = r.user_id
      AND g.granted_at = r.replacement_at
  );

SELECT count(*) AS inconsistent_handins
FROM quiz_sessions
WHERE (received_at IS NULL) <> (received_reason IS NULL)
   OR received_at < started_at;

SELECT last_seen, clock_timestamp() - last_seen AS time_since_last_update
FROM classroom_availability WHERE singleton;
```

Với dữ liệu cũ, giữ trống giờ lưu khi không có bằng chứng. Nếu hạn riêng đúng nửa đêm và không có thông tin INS đã chọn giờ hay chỉ chọn ngày, ứng dụng giữ cách hiển thị trước đây. Mốc chặn vẫn giữ nguyên. V88 chỉ có thể chuyển phạm vi lượt thay thế còn được ghi trong dữ liệu cũ. Không suy đoán quyền đã bị ghi đè hoặc tự mở lại các ô khác.

### Đồng hồ và thời điểm nhận bài

| Mốc của bài giao | Cách xử lý |
|---|---|
| Người chơi thực hiện thao tác cuối | Unity chốt thời gian từ lúc cấp đề đến thao tác này. Backend xác minh đề, chuỗi thao tác, lỗi và đồng hồ rồi trừ phần bảo trì thực sự giao với khoảng chơi. Kết quả dùng chung cho điểm và thống kê thời lượng của INS. |
| Máy chủ nhận đủ bằng chứng hợp lệ | Backend lấy giờ PostgreSQL trước khi chờ khóa bảng điểm, thiết bị hay tài khoản. Chỉ yêu cầu vượt qua xác minh mới dùng được mốc này để xét hạn cá nhân, hạn lớp và thời lượng của đề. |
| Giao dịch ghi kết quả thành công | Máy chủ xác nhận biên nhận, thành tích và thông báo. Gửi lại cùng lượt nhận kết quả đã ghi. Thời gian chờ xử lý và tải biên nhận không làm thay đổi điểm hay hạn nộp. |

- Với bài có đồng hồ, `elapsedSinceIssueMs` đã trừ bảo trì, còn `rawElapsedSinceIssueMs` chưa trừ. Hai số này dùng chung một lần lấy giờ khi kiểm tra quyền chơi. Unity lưu mốc thô ở sự kiện kết thúc và giữ nguyên khi gửi lại. Backend ghi thời lượng đã đối chiếu vào `classroomElapsedMs`. Thời gian người học tự ẩn ứng dụng vẫn tính vào lượt.
- Unity gửi `completion` kèm nhật ký cuối của bài giao dùng `gameplay-v1`. Bubble dùng chính chuỗi thao tác làm bằng chứng. Khi phải gửi riêng, nhật ký chưa đủ bằng chứng không giữ chỗ trước hạn cho lần nộp sau. Xem [các ca kiểm thử đồng hồ](http-sync/dong-ho-bai-giao.md).
- Ngày không kèm giờ cho phép làm hết ngày tại UTC+7. Nhập rõ 00:00 thì chặn từ đầu ngày đó. Lượt dừng ở mốc sớm hơn giữa hạn thực tế và thời điểm hết thời lượng sau bảo lưu. Chỉ INS được gia hạn nộp.
- Trên mỗi máy chủ, [ClassroomAvailability](../src/main/java/edu/algoventure/service/ClassroomAvailability.java) mặc định cập nhật một dòng chung khoảng mỗi giây. Nếu không máy chủ nào ghi được trong ít nhất 3 giây, lần cập nhật kế tiếp ghi một khoảng dừng cấp nền tảng. Cơ chế này ước lượng gián đoạn theo kết nối với PostgreSQL. Nó không đo sự cố mạng của từng LEARN, sự cố chỉ ở một máy chủ còn máy khác hoạt động hoặc lỗi đường truy cập trong khi dịch vụ vẫn ghi được. Cấu hình `app.classroom.monitor-enabled=false` tắt phép đo này trong bộ kiểm thử.
- Các khoảng dừng do lớp, thuật toán liên quan và toàn nền tảng được hợp nhất theo phần giao với lượt. Khoảng trùng chỉ cộng một lần, kể cả phần lẻ giây. Khởi động lại không đặt lại thời lượng. Lịch đã thông báo trước chưa tạo khoảng dừng.
- Khi thử nộp sát hạn, đối chiếu bản nộp hợp lệ mà máy chủ đã nhận với biên nhận sau khi xử lý. Yêu cầu gửi lại cùng lượt không được tạo thêm điểm hoặc thông báo. Khi quiz hết giờ, trạng thái và điểm phải hiện ngay. Nếu tác vụ nền chưa ghi biên nhận, lịch sử từng lượt chỉ bổ sung dòng sau khi ghi thành công.

### Đối chiếu riêng khi nâng cấp từ V84

Trước khi nâng cấp, lưu số lượng quiz đã giao có `recipient_scoped=false` và mã đợt liên quan. Sau V85, đối chiếu người nhận bằng dữ liệu giao bài thực tế. Trường hợp thiếu bằng chứng, INS có thể giao bổ sung khi đợt còn mở. Người mới tham gia lớp không tự động nhận bài cũ. Ghi danh cũ có thể thiếu `joined_at` vì hệ thống trước đây chỉ lưu ngày tạo lớp. Khi có lần ghi danh mới, thời điểm được ghi theo đồng hồ máy chủ.

Các truy vấn dưới đây chạy sau V86. Đối chiếu số liệu trên cùng bản sao trước khi phát sinh thêm lượt làm mới.

```sql
SELECT version, success
FROM flyway_schema_history
WHERE version IN ('82','83','84','85','86') ORDER BY installed_rank;

-- Kỳ vọng không có quiz đã phát hành nào còn dùng sĩ số động.
SELECT count(*) AS unscoped_deliveries FROM quizzes
WHERE status <> 'Draft' AND NOT recipient_scoped;

-- Những đợt chưa có bằng chứng về người nhận cần được đối chiếu với INS.
SELECT q.class_id, q.id FROM quizzes q
WHERE q.status = 'Published' AND q.archived_at IS NULL
  AND NOT EXISTS (SELECT FROM quiz_recipients p WHERE p.quiz_id = q.id);

-- Phát hiện biên nhận game có người nhận nhưng thiếu quyền làm sau chuyển đổi.
SELECT count(*) AS missing_game_rights
FROM assignments a JOIN assignment_recipients p ON p.assignment_id = a.id
JOIN classroom_work w ON w.id = a.id
WHERE a.status = 'Active' AND a.archived_at IS NULL AND w.canceled_at IS NULL
  AND EXISTS (SELECT FROM accepted_attempts b WHERE b.assignment_id = a.id
              AND b.user_id = p.user_id AND b.receipt_recorded)
  AND NOT EXISTS (SELECT FROM classroom_rights r WHERE r.work_id = a.id AND r.user_id = p.user_id);

SELECT (SELECT count(*) FROM classrooms) AS classes,
       (SELECT count(*) FROM enrollments) AS enrollments,
       (SELECT count(*) FROM quiz_attempts) AS quiz_receipts,
       (SELECT count(*) FROM accepted_attempts
         WHERE assignment_id IS NOT NULL AND receipt_recorded) AS game_receipts;

-- Kỳ vọng cả hai cột đều bằng 0 sau nâng cấp.
SELECT (SELECT count(*) FROM assignments a
         WHERE NOT EXISTS (SELECT FROM classroom_work w
                            WHERE w.assignment_id=a.id AND w.class_id=a.class_id)) AS missing_games,
       (SELECT count(*) FROM quizzes q
         WHERE NOT EXISTS (SELECT FROM classroom_work w
                            WHERE w.quiz_id=q.id AND w.class_id=q.class_id)) AS missing_quizzes;

SELECT 'practice' AS kind, count(*) AS open_without_deadline
FROM assignments WHERE status='Active' AND archived_at IS NULL AND due IS NULL
UNION ALL
SELECT 'quiz', count(*) FROM quizzes
WHERE status='Published' AND archived_at IS NULL AND due IS NULL;

-- Kiểm tra lớp đã chốt nhưng thiếu tệp, hoặc có tệp nhưng thiếu mốc chốt.
SELECT c.id FROM classrooms c
LEFT JOIN classroom_exports x ON x.class_id=c.id
WHERE (c.exported_at IS NULL) <> (x.class_id IS NULL);
```

## Xác nhận khi rời lớp và đồng bộ thành viên

1. Unity đọc lại các lớp và danh sách bài trước khi hiển thị xác nhận. Mỗi bài có `submitOnLeave` do máy chủ xác định. Quiz có điểm cũ vẫn có thể có một lượt thay thế đang mở. Lỗi tải dữ liệu phải được xử lý trước khi xác nhận.
2. Với `DELETE /api/learner/classes/{classId}`, gửi `X-Classroom-Leave-Work` bằng danh sách mã bài đã xác nhận, sắp theo thứ tự tăng dần, nối bằng dấu phẩy, hoặc `none` nếu không có. Khi danh sách thay đổi, máy chủ trả 409 trước khi nộp bài hoặc thay đổi ghi danh. Unity tải lại và yêu cầu xác nhận mới. Ứng dụng cũ thiếu trường này chỉ có thể rời khi không có lượt phải chốt.
3. AdminUI dùng `GET /api/instructor/classes/{id}/roster` để nhận thành viên và người đã rời trong cùng lần đọc. Bảng điểm lấy sĩ số từ chính dữ liệu đang hiển thị. Danh sách cập nhật khi đổi tab, khi quay lại cửa sổ và định kỳ 30 giây khi hiển thị.
4. Nếu ADM khóa tạm, máy chủ trả `CLASSROOM_LOCKED` khi ghi. `lockedAt` tách biệt với `archivedAt`. Đối với người tự rời, lịch sử hiển thị số chặng đã qua trên tổng số chặng của bộ. Người bị loại khi chơi dở giữ điểm 0, chưa hoàn thành và không có thời điểm nộp kể cả sau hạn.

## Kiểm tra xuyên suốt

| Thao tác | Dấu hiệu đúng |
|---|---|
| INS cấp mã, LEARN tham gia, INS giao quiz cho nhóm đã chọn | Người mới vào sau chỉ xuất hiện ở sĩ số. INS có thể giao bổ sung, giữ hạn chung hoặc đặt hạn riêng hợp lệ. |
| Bắt đầu quiz, lưu nháp rồi mở lại trên máy cũ | Giữ câu hỏi, thứ tự lựa chọn, đáp án đã xác nhận và thời gian còn lại. Bản nháp cũ không ghi đè bản mới. |
| Mở danh sách trên máy B rồi yêu cầu làm tiếp trên B | Chỉ yêu cầu làm tiếp mới tự nộp. Bài ghi điểm theo phần đã nhận. Hai máy đều bị chặn làm tiếp. |
| Giao Bubble Sort Dễ và Khó cùng Selection Sort | Không cần qua mức Vừa. Phải qua Dễ trước Khó. Selection Sort độc lập. Nếu hai điểm Bubble tốt nhất là 88 và 52, điểm Selection là 60 thì điểm bộ là 65. |
| Lỗi kỹ thuật làm gián đoạn lượt | Bật khóa hoặc bảo trì, sau đó thử dừng toàn bộ dịch vụ trên môi trường riêng. Hai khoảng dừng chồng nhau chỉ tính một lần. Kiểm tra mốc kết thúc lượt, nháp và hạn nộp sau khi kết nối lại. |
| Tự rời, vào lại và bị loại | Tự rời thì nộp phần dở, ẩn khỏi báo cáo, giữ lịch sử. INS cho phép rồi dùng mã mới còn hiệu lực thì khôi phục kết quả. Bị loại thì dừng lượt, điểm hiệu lực trong lớp về 0, không thể quay lại. |
| Đóng, hủy hoặc tổ chức bù | Đóng phải có lý do và hết người còn quyền làm chưa hoàn thành. Hủy đợt bù giữ kết quả gốc. Hủy gốc loại toàn bộ phần liên quan khỏi trung bình. |
| Hai cửa sổ cùng xuất bảng điểm | Một bản CSV cho lớp. Tải lại nhận cùng nội dung. Sau khi xuất vẫn có thể hủy bài, điểm trực tuyến thay đổi và tệp gốc được giữ nguyên. |
| Lưu trữ rồi khôi phục lớp | Mã cũ không dùng lại được. Không mở lại các đợt đã chốt hoặc quyền đánh giá của lớp đã xuất. |

## Điểm cần lưu ý khi đối chiếu kết quả

- Điểm được tính trên thang 100. Điểm quiz dùng trọng số từng câu. Bộ thử thách dùng trung bình chặng theo từng thuật toán rồi trung bình các thuật toán. Đợt bù đóng góp vào bài gốc đúng một lần.
- Một biên nhận đã nộp vẫn có giá trị khi dữ liệu điểm bị thiếu. Khi chốt, ghi nhận phần điểm còn xác minh được và lý do thiếu điểm. Không tạo điểm cho người chưa nhận bài.
- Tệp CSV có mã lớp, mã sinh viên, thông tin bài, điểm, thời điểm nộp, hạn, tiến độ, lý do và hai cột trung bình riêng. Điểm học vụ cuối môn được INS xử lý bên ngoài hệ thống.
- Tệp và lịch sử có thông tin sinh viên. Khi kiểm thử, dùng lớp và tài khoản mẫu, tránh gửi thông tin thật vào nhật ký hoặc tài liệu kiểm thử.
