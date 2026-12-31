package edu.algoventure.service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import edu.algoventure.dto.response.QuizOptionResponse;
import edu.algoventure.dto.response.QuizQuestionResponse;
import edu.algoventure.exception.ApplicationException;
import edu.algoventure.service.ClassroomResults.Gradebook;
import edu.algoventure.service.ClassroomResults.Result;
import edu.algoventure.service.ClassroomResults.Work;
import java.text.Normalizer;
import java.util.*;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

/** Decisions taken under the classroom writer lock, after reconciling the recorded submissions. */
@Service
@RequiredArgsConstructor
class ClassroomRecovery {
    private final JdbcTemplate jdbc;
    private final ObjectMapper json;
    private final AuditService audit;

    private Map<String,Result> rows(Gradebook book, Work work, Set<String> users) {
        Map<String,Result> selected = new HashMap<>();
        for (var student : book.students()) {
            if (!users.contains(student.userId())) continue;
            student.results().stream().filter(r -> r.id().equals(work.id())).findFirst()
                    .ifPresent(r -> selected.put(student.userId(),r));
        }
        if (!selected.keySet().equals(users) || work.canceled())
            throw ApplicationException.resourceConflict("Đợt hoặc danh sách sinh viên đã thay đổi.");
        for (var row:selected.values()) if (row.verifyingMakeupId()!=null)
            throw ApplicationException.resourceConflict(
                    "Hãy xử lý biên nhận của đợt bù #"+row.verifyingMakeupId()+" trước khi xử lý bài gốc.");
        return selected;
    }

    void decide(String owner, Gradebook book, Work work, Set<String> users, String status, String reason, String scope) {
        if (status==null) throw ApplicationException.validationFailed("Hãy chọn bước xử lý sự cố.");
        var rows=rows(book,work,users);
        for (Result r : rows.values()) {
            boolean valid=switch (status) {
                case "VERIFYING" -> Set.of("NONE","RESOLVED").contains(r.incidentStatus());
                case "CONFIRMED" -> "VERIFYING".equals(r.incidentStatus());
                case "RESOLVED" -> !r.missingScore() && Set.of("VERIFYING","CONFIRMED").contains(r.incidentStatus());
                case "FINAL_LOSS" -> "Closed".equals(work.status()) && "CONFIRMED".equals(r.incidentStatus())
                        && (r.missingScore() || !r.completed());
                default -> false;
            };
            if (!valid) throw ApplicationException.resourceConflict(
                    "Không thể chuyển trạng thái sự cố. Hãy kiểm tra kết quả và trạng thái mới nhất.");
        }
        String affected="CONFIRMED".equals(status) && !work.quiz()
                ? scope==null ? encode(work.stages()) : scope : null;
        for (String uid : users) {
            Result prior=rows.get(uid);
            // A legacy attempt stopped for replacement can have lost its grant.
            // Preserve an explicit "no retake" decision across future reads.
            if ("RESOLVED".equals(status) && work.quiz() && !prior.completed()
                    && !prior.replacement() && prior.quizAttemptId()==null && !prior.canPlay()) {
                jdbc.update("""
                    insert into classroom_rights as r (work_id,user_id,end_reason)
                    select ?,?,'NOT_STARTED' where exists (select from quiz_sessions
                        where quiz_id=? and user_id=? and end_reason='REPLACED')
                    on conflict(work_id,user_id) do update set end_reason=excluded.end_reason
                        where (r.end_reason is null or r.end_reason='CLOSED') and not r.replacement
                    """,work.id(),uid,work.id(),uid);
            }
            if ("CONFIRMED".equals(prior.incidentStatus())) {
                finishConfirmed(work.id(),uid,status,reason);
            } else if (jdbc.update("""
                    insert into classroom_incidents as i(work_id,user_id,status,reason,stage_scope)
                    values(?,?,?,?,?::jsonb)
                    on conflict(work_id,user_id) do update set status=excluded.status,reason=excluded.reason,
                        stage_scope=excluded.stage_scope,changed_at=clock_timestamp(),
                        pending_scene_scope=case when i.status='VERIFYING' and excluded.status='CONFIRMED'
                            then classroom_pending_stages(i.stage_scope,null,excluded.stage_scope) end
                    where i.status<>'VERIFYING' or excluded.status='CONFIRMED'
                       or (excluded.status='RESOLVED' and coalesce(i.stage_scope,'{}'::jsonb)=?::jsonb)
                    """,work.id(),uid,status,reason,affected,encode(prior.incidentStages()))!=1)
                throw ApplicationException.resourceConflict("Phạm vi sự cố đã thay đổi. Hãy kiểm tra lại các chặng.");
            audit.logConfiguration(owner,"work.incident",work.id(),List.of("user="+uid,"status="+status,
                    "reason="+reason.substring(0,Math.min(175,reason.length()))));
        }
    }

    private String encode(Map<String,List<Integer>> scope) {
        try { return json.writeValueAsString(scope); }
        catch (java.io.IOException invalid) { throw new IllegalStateException(invalid); }
    }

    void requireConfirmed(Gradebook book, Work work, Set<String> users, String scope) {
        Map<String,List<Integer>> requested;
        try { requested=scope==null ? work.stages() : json.readValue(scope,new TypeReference<>() {}); }
        catch (java.io.IOException invalid) { throw new IllegalStateException(invalid); }
        for (Result row : rows(book,work,users).values()) {
            if (!"CONFIRMED".equals(row.incidentStatus()) || !row.incidentStages().equals(requested))
                throw ApplicationException.resourceConflict(
                        "Chỉ cấp lượt hoặc giao bù cho đúng sinh viên và phần đã xác nhận không thể khôi phục.");
        }
    }

    void granted(Work work, Set<String> users) {
        for (String uid : users) finishConfirmed(work.id(),uid,"RESOLVED",null);
    }

    // The confirmed scope is one decision. An independent interruption, including
    // one that arrived while this decision was open, still needs verification.
    private void finishConfirmed(String work,String uid,String status,String reason) {
        if (jdbc.update("""
                update classroom_incidents set
                    status=case when pending_scene_scope is null then ? else 'VERIFYING' end,
                    reason=case when pending_scene_scope is null then coalesce(?,reason)
                                else 'Còn chặng cần xác minh sau khi thay màn.' end,
                    stage_scope=coalesce(pending_scene_scope,stage_scope),pending_scene_scope=null,
                    changed_at=clock_timestamp()
                where work_id=? and user_id=? and status='CONFIRMED'
                """,status,reason,work,uid)!=1)
            throw ApplicationException.resourceConflict("Sự cố đã được xử lý.");
    }

    // A shuffled copy of the same visible questions is not a different paper.
    // Compare multisets so that duplicate questions/choices retain their multiplicity.
    private record Prompt(String text,List<String> choices) {}
    private static String normalized(String text) {
        return Normalizer.normalize(Objects.toString(text,""),Normalizer.Form.NFC)
                .replaceAll("(?U)\\s+"," ").strip().toLowerCase(Locale.ROOT);
    }
    private static Map<Prompt,Long> prompts(List<QuizQuestionResponse> questions) {
        return questions.stream().map(q -> new Prompt(normalized(q.getPrompt()),q.getOptions().stream()
                        .map(QuizOptionResponse::getText).map(ClassroomRecovery::normalized).sorted().toList()))
                .collect(Collectors.groupingBy(Function.identity(),Collectors.counting()));
    }
    boolean samePaper(String original, List<QuizQuestionResponse> other) {
        try { return prompts(json.readValue(original,new TypeReference<>() {})).equals(prompts(other)); }
        catch (java.io.IOException invalid) { throw new IllegalStateException(invalid); }
    }
}
