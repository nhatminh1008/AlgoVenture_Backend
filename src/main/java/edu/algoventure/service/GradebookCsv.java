package edu.algoventure.service;

import java.nio.charset.StandardCharsets;
import java.util.StringJoiner;

final class GradebookCsv {
    private GradebookCsv() {}
    private static String field(Object value) {
        String s=value==null?"":value.toString();
        if(s.matches("(?s)^(?:[\\t\\r\\n]|\\s*[=+@\\-＝＋－＠]).*")) s="'"+s;
        return "\""+s.replace("\"","\"\"")+"\"";
    }
    private static void line(StringBuilder output,Object... items) {
        var row=new StringJoiner(",");
        for(Object item:items) row.add(field(item));
        output.append(row).append("\r\n");
    }
    static byte[] bytes(ClassroomResults.Gradebook book) {
        var out=new StringBuilder("\uFEFF");
        line(out,"Mã lớp","Mã sinh viên","Họ tên","Email","Mã bài","Bài","Loại","Trạng thái","Điểm / 100",
                "Lý do","Hạn nộp","Trung bình quiz","Trung bình thực hành","Thời điểm nộp","Tiến độ chặng","Số bài hoàn thành / đã nhận","Trạng thái đợt",
                "Tiến độ thuật toán");
        var works=book.works().stream().collect(java.util.stream.Collectors.toMap(ClassroomResults.Work::id,w->w));
        var children=book.works().stream().filter(w->w.parentId()!=null).map(ClassroomResults.Work::id)
                .collect(java.util.stream.Collectors.toSet());
        for(var student:book.students()) {
            String quiz=number(student.quizAverage()), game=number(student.practiceAverage());
            var counted=student.results().stream().filter(r->!children.contains(r.id())&&!works.get(r.id()).canceled()).toList();
            String progress=ratio(counted.stream().filter(ClassroomResults.Result::completed).count(),counted.size());
            if(student.results().isEmpty())
                line(out,book.classId(),student.userId(),student.name(),student.email(),"","","","","","","",quiz,game,"","",progress,"","");
            for(var r:student.results()) {
                if(children.contains(r.id())) continue;
                var work=works.get(r.id());
                String stages=work.quiz()?"":ratio(r.passed().values().stream().mapToInt(java.util.List::size).sum(),
                        work.stages().values().stream().mapToInt(java.util.List::size).sum());
                String lessons=work.quiz()?"":ratio(work.stages().entrySet().stream().filter(entry->
                        r.passed().getOrDefault(entry.getKey(),java.util.List.of()).containsAll(entry.getValue())).count(),
                        work.stages().size());
                line(out,book.classId(),student.userId(),student.name(),student.email(),r.id(),r.title(),r.kind(),
                        r.completed()?"Đã hoàn thành":"Chưa hoàn thành",number(r.score()),work.canceled()?work.reason():resultReason(r),
                        r.dueAt()==null?null:r.dueAt().atOffset(java.time.ZoneOffset.ofHours(7)),quiz,game,
                        r.submittedAt()==null?null:r.submittedAt().atOffset(java.time.ZoneOffset.ofHours(7)),stages,progress,
                        work.canceled()?"Đã hủy":"Đã đóng",lessons);
            }
        }
        return out.toString().getBytes(StandardCharsets.UTF_8);
    }
    private static String resultReason(ClassroomResults.Result result) {
        String label = reason(result.reason());
        if (result.quizOutcome()!=null) {
            String method=result.quizOutcome().equals(result.reason()) ? reason("SUBMITTED") : label;
            label=method+" · "+reason(result.quizOutcome());
        }
        if (result.missingScore()) {
            if (!"MISSING_SCORE".equals(result.reason())) label+=" · "+reason("MISSING_SCORE");
            if (!result.best().isEmpty()) label+=" · Còn điểm hợp lệ của "+
                    result.best().values().stream().mapToInt(java.util.Map::size).sum()+" chặng";
        }
        if (result.creditedMakeupId()!=null) {
            label+=("quiz".equals(result.kind()) ? " · Điểm và giờ nộp từ đợt bù #" : " · Giờ nộp từ đợt bù #")
                    +result.creditedMakeupId();
            if (result.creditedMakeupDueAt()!=null)
                label+=" · Hạn đợt bù "+result.creditedMakeupDueAt().atOffset(java.time.ZoneOffset.ofHours(7));
        }
        return label;
    }
    private static String ratio(long count,int total) {return total==0?"—":count+"/"+total;}
    private static String reason(String code) {
        if(code==null) return "";
        return switch(code) {
            case "SUBMITTED" -> "Nộp chủ động";
            case "COMPLETED" -> "Hoàn thành";
            case "CLOSED" -> "Giảng viên đã đóng bài";
            case "MAKEUP_PENDING" -> "Đang chờ kết quả làm bù";
            case "BLANK_PAPER" -> "Nộp trắng";
            case "NO_CORRECT_ANSWER" -> "Không có câu nào đúng đủ";
            case "NOT_STARTED" -> "Quá hạn chưa làm";
            case "DEADLINE" -> "Tự nộp khi đến hạn";
            case "TIMEOUT" -> "Tự nộp khi hết giờ";
            case "ABANDONED" -> "Xác nhận bỏ lượt";
            case "DEVICE_CHANGED" -> "Tự nộp do đổi thiết bị";
            case "LEFT_CLASS" -> "Tự nộp khi rời lớp";
            case "CLOSED_WHILE_AWAY" -> "Đóng khi đã rời lớp";
            case "MISSING_SCORE" -> "Đã nộp, mất dữ liệu điểm";
            case "LOST_RESULT" -> "Mất kết quả, không khôi phục được";
            default -> code;
        };
    }
    private static String number(Double n) { return n==null?"":ClassroomLifecycle.display(n); }
}
