package edu.algoventure.service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import edu.algoventure.domain.ClassroomDeadline;
import edu.algoventure.enums.UserRole;
import edu.algoventure.exception.ApplicationException;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;
import edu.algoventure.exception.ResourceNotFoundException;
import java.sql.*;
import java.time.*;
import java.util.*;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

/** One projection for a live gradebook, the learner's own rows and the frozen export. */
@Service
@RequiredArgsConstructor
public class ClassroomResults {
    private final JdbcTemplate jdbc;
    private final ObjectMapper json;
    private final GameDatabaseClock clock;
    private final org.springframework.beans.factory.ObjectProvider<QuizSessions> sessions;

    public record Work(String id, String title, String kind, String status, String parentId, String reason,
                       Instant archivedAt, Instant dueAt, boolean preciseDeadline, Map<String,List<Integer>> stages,
                       Set<String> recipientUserIds, boolean canClose, String blocker,
                       String makeupReason, int runningAttemptCount, boolean answersPublished, boolean answersEverPublished) {
        public boolean quiz() { return kind.equals("quiz"); }
        public boolean canceled() { return status.equals("Canceled"); }
        public boolean open() { return status.equals("Active") && archivedAt==null; }
    }
    public record Result(String id, String title, String kind, Double score, boolean completed,
                         String reason, Instant dueAt, boolean canPlay, Map<String,List<Integer>> passed,
                          Map<String,Map<Integer,Double>> best, Instant submittedAt, boolean preciseDeadline, boolean missingScore,
                          String incidentStatus, Map<String,List<Integer>> incidentStages,
                          @com.fasterxml.jackson.annotation.JsonIgnore String quizAttemptId,
                          boolean replacement, String quizOutcome, String creditedMakeupId, Instant creditedMakeupDueAt,
                          String verifyingMakeupId, Map<String,List<Integer>> replacementStages,
                          @com.fasterxml.jackson.annotation.JsonIgnore boolean submitOnLeave) {}
    public record Student(String userId,String name,String email,Double quizAverage,Double practiceAverage,
                          List<Result> results) {}
    public record Gradebook(String classId,Instant exportedAt,List<Student> students,List<Work> works,
                            boolean canExport,String blocker,Double quizAverage,Double practiceAverage,List<String> archiveBlockers) {}

    static Instant time(ResultSet r,String key) throws SQLException {
        Timestamp value=r.getTimestamp(key);
        return value==null ? null : value.toInstant();
    }
    private record Key(String work,String uid) {}
    private record Stage(String lesson,int number) {}
    private static class Evidence {
        String incident, quizAttemptId, quizOutcome;
        String creditedMakeupId, verifyingMakeupId;
        Map<String,List<Integer>> replacementStages=Map.of();
        Instant creditedMakeupDueAt;
        Map<String,List<Integer>> affected = Map.of();
        Instant deadline,submission,finishedAt,previousGameSubmittedAt;
        String previousGameReason;
        void recorded(Instant at) {
            if (at!=null && (submission==null || at.isAfter(submission))) submission=at;
        }
        String ended;
        boolean replacement, started, submitted, playing, openGame, precise, exported, pendingMakeup, pendingDevice;
        boolean usedQuizSession, conflictingQuiz, unprovenGrant, unreachable;
        Double quizScore;
        // The mark, method, outcome and time are an indivisible receipt. For equal
        // marks keep the original (or the first submission within this delivery).
        void quizReceipt(double score, Instant at, String method, String outcome) {
            submitted=true;
            if (quizScore!=null && quizScore>=score) return;
            quizScore=score;
            submission=at;
            quizOutcome=outcome;
            ended="SUBMITTED".equals(method) && outcome!=null ? outcome : method;
        }
        Map<String,Map<Integer,Double>> best = new LinkedHashMap<>();
        Set<Stage> missingScores=new HashSet<>();
        // Only populated when the proof of a lost stage came from a makeup.
        Map<Stage,Result> makeupLosses=new HashMap<>();
        void add(String lesson,int stage,double value) {
            missingScores.remove(new Stage(lesson,stage));
            best.computeIfAbsent(lesson,ignored->new TreeMap<>()).merge(stage,value,Math::max);
        }
        void merge(Evidence other, Work makeup, Result child, Instant now) {
            pendingDevice |= other.pendingDevice;
            // A temporary classroom lock suspends access, not the planned recovery.
            pendingMakeup |= makeup.open() && !child.completed()
                    && (child.dueAt()==null || now.isBefore(child.dueAt()));
            if (makeup.quiz()) {
                // A pending investigation belongs to the child. Do not copy its
                // unconfirmed candidate or ask INS to adjudicate the parent too.
                if ("VERIFYING".equals(child.reason()) || other.conflictingQuiz &&
                        !"FINAL_LOSS".equals(child.incidentStatus())) verifyingMakeupId=makeup.id;
                if (child.score()!=null && other.quizScore!=null && (quizScore==null || other.quizScore>quizScore)) {
                    quizReceipt(other.quizScore,other.submission,other.ended,other.quizOutcome);
                    creditedMakeupId=makeup.id;
                    creditedMakeupDueAt=child.dueAt;
                }
                if (other.submitted && !submitted) {
                    submitted=true;
                    submission=other.submission;
                    // A receipt without a mark can still establish completion. Carry
                    // its decision with it, never settle a separate original receipt.
                    if ("FINAL_LOSS".equals(child.incidentStatus()) && !conflictingQuiz
                            && (incident==null || "RESOLVED".equals(incident))) {
                        incident="FINAL_LOSS";
                        creditedMakeupId=makeup.id;
                        creditedMakeupDueAt=child.dueAt;
                    }
                }
                return;
            }
            for (Stage key : other.missingScores) {
                if (!best.getOrDefault(key.lesson(),Map.of()).containsKey(key.number()) && missingScores.add(key))
                    makeupLosses.put(key,child);
            }
            other.best.forEach((lesson,scores)->scores.forEach((stage,score)->add(lesson,stage,score)));
            submitted |= child.completed();
        }

        void resolveStageLosses() {
            // A later makeup may supply a valid mark for a previously lost stage.
            // Any missing original stage still needs its own decision.
            if (missingScores.isEmpty() || !makeupLosses.keySet().containsAll(missingScores)
                    || incident!=null && !"RESOLVED".equals(incident)) return;
            for (Stage stage : missingScores) {
                Result source=makeupLosses.get(stage);
                if (!"FINAL_LOSS".equals(source.incidentStatus())) {
                    verifyingMakeupId=source.id();
                    return;
                }
            }
            incident="FINAL_LOSS";
        }
    }

    public static List<Integer> stageNumbers(String lesson,Map<String,Object> config) {
        if (config.get("stages") instanceof List<?> list && !list.isEmpty()) {
            return list.stream().map(item->((Number)((Map<?,?>)item).get("stage")).intValue()).sorted().distinct().toList();
        }
        return lesson.startsWith("linked-") ? List.of(1,2,3) : List.of(1);
    }

    private Map<String,List<Integer>> readStages(String config) {
        if (config==null) return Map.of();
        try {
            Map<String,Map<String,Object>> source=json.readValue(config,new TypeReference<>() {});
            Map<String,List<Integer>> stages=new LinkedHashMap<>();
            source.forEach((k,v)->stages.put(k,stageNumbers(k,v==null?Map.of():v)));
            return stages;
        } catch (java.io.IOException invalid) { throw new IllegalStateException("Invalid delivered configuration",invalid); }
    }

    private static final String WORKS = """
        select w.id,w.parent_id,w.quiz_id,w.makeup_reason,w.stage_scope::text,coalesce(t.title,q.title) title,
            q.answers_published and w.canceled_at is null answers_published,q.ever_published,
            coalesce(a.due,q.due) due, coalesce(a.due_time,q.due_time) due_time,
            coalesce(a.archived_at,q.archived_at) archived_at,
            case when w.canceled_at is not null then 'Canceled'
                 when coalesce(a.status,q.status)='Closed' then 'Closed' else 'Active' end status,
            coalesce(w.cancel_reason,w.close_reason) reason,
            (select jsonb_object_agg(x.algorithm_id,coalesce(a.delivered_lesson_configs::jsonb->x.algorithm_id,x.config_json::jsonb)
                        order by x.sort_order)::text from assignment_template_algorithms x
                    where x.assignment_template_id=a.assignment_template_id) configs
          from classroom_work w left join quizzes q on q.id=w.quiz_id
          left join assignments a on a.id=w.assignment_id
          left join assignment_templates t on t.id=a.assignment_template_id
         where w.class_id=? and coalesce(a.status,q.status)<>'Draft'
         order by title,w.id
        """;

    private Map<String,List<Integer>> scoped(String config,String scope) {
        if(scope==null) return readStages(config);
        try {return json.readValue(scope,new TypeReference<>() {});}
        catch(java.io.IOException e){throw new IllegalStateException(e);}
    }
    private List<Work> works(String cid) {
        return jdbc.query(WORKS,(r,i)->new Work(r.getString("id"),r.getString("title"),
                r.getString("quiz_id")==null?"practice":"quiz",r.getString("status"),r.getString("parent_id"),
                r.getString("reason"),time(r,"archived_at"),
                ClassroomDeadline.cutoff(r.getObject("due",LocalDate.class),r.getObject("due_time",LocalTime.class)),
                r.getTime("due_time") != null,
                scoped(r.getString("configs"),r.getString("stage_scope")),new LinkedHashSet<>(),false,null,
                r.getString("makeup_reason"),0,r.getBoolean("answers_published"),r.getBoolean("ever_published")),cid);
    }

    // Include departed recipients in historical delivery membership, never in the active student roster.
    private static final String RIGHTS = """
        with recipients as (
            select a.id,r.user_id from assignments a join assignment_recipients r on r.assignment_id=a.id where a.class_id=?
            union all
            select q.id,r.user_id from quizzes q join quiz_recipients r on r.quiz_id=q.id where q.class_id=?
        )
        select p.id,p.user_id,r.deadline,r.precise_deadline,r.end_reason,r.started_at,r.finished_at,r.replacement,r.settle_device,
               prior.prior_submission_at,prior.prior_end_reason,
               case when r.replacement then coalesce(prior.protected_stages,prior.stage_scope)::text end protected_stages,
               r.replacement_at is null and exists(select from quiz_sessions s where s.quiz_id=p.id
                    and s.user_id=p.user_id and s.end_reason='REPLACED') unproven_grant,
               i.status incident, i.stage_scope::text affected,
               (select s.id from quiz_sessions s where s.quiz_id=p.id and s.user_id=p.user_id and s.ended_at is null) attempt_id,
               exists(select from quiz_sessions s where s.quiz_id=p.id and s.user_id=p.user_id and s.ended_at is not null) used_session,
               exists(select from classroom_quiz_candidates a where a.quiz_id=p.id and a.user_id=p.user_id
                         and a.source_number=0) conflicting_quiz,
               (select min(s.ended_at) from quiz_sessions s where s.quiz_id=p.id and s.user_id=p.user_id and
                   s.end_reason in ('SUBMITTED','ABANDONED','DEADLINE','TIMEOUT','DEVICE_CHANGED','LEFT_CLASS')) receipt_at
        from recipients p left join classroom_rights r on (r.work_id,r.user_id)=(p.id,p.user_id)
        left join classroom_game_replacements prior
          on (prior.work_id,prior.user_id,prior.granted_at)=(r.work_id,r.user_id,r.replacement_at)
        left join classroom_incidents i on (i.work_id,i.user_id)=(p.id,p.user_id)
        where (?::varchar is null or p.user_id=?)
        """;

    private Map<Key,Evidence> evidence(String cid,String uid,Map<String,Work> works) {
        Map<Key,Evidence> data=new LinkedHashMap<>();
        jdbc.query(RIGHTS,r->{
            var work=works.get(r.getString("id"));
            if (work==null) return;
            String user=r.getString("user_id");
            work.recipientUserIds.add(user);
            Evidence e=new Evidence();
            e.deadline=time(r,"deadline");
            e.precise=work.preciseDeadline;
            if(e.deadline==null || work.dueAt!=null && work.dueAt.isAfter(e.deadline)) e.deadline=work.dueAt;
            else if (r.getObject("precise_deadline")!=null) e.precise=r.getBoolean("precise_deadline");
            e.ended=r.getString("end_reason");
            e.finishedAt=time(r,"finished_at");
            e.started=r.getTimestamp("started_at")!=null;
            e.openGame=!work.quiz() && e.started && e.finishedAt==null;
            e.replacement=r.getBoolean("replacement");
            e.replacementStages=scoped(null,r.getString("protected_stages"));
            e.unprovenGrant=r.getBoolean("unproven_grant");
            e.pendingDevice=r.getBoolean("settle_device");
            e.incident=r.getString("incident");
            e.affected=scoped(null,r.getString("affected"));
            e.quizAttemptId=r.getString("attempt_id");
            e.playing=e.quizAttemptId!=null;
            e.usedQuizSession=work.quiz() && !e.playing && r.getBoolean("used_session");
            e.conflictingQuiz=work.quiz() && r.getBoolean("conflicting_quiz");
            e.submission=time(r,"receipt_at");
            e.submitted=e.submission!=null;
            if(!work.quiz()) {
                e.previousGameSubmittedAt=time(r,"prior_submission_at");
                e.previousGameReason=r.getString("prior_end_reason");
                e.submitted=e.previousGameSubmittedAt!=null;
            }
            data.put(new Key(work.id,user),e);
        },cid,cid,uid,uid);
        jdbc.query("""
            select t.quiz_id,t.user_id,t.result,t.score,t.submitted_at,t.id from quiz_recorded_attempts t join quizzes q on q.id=t.quiz_id
             where q.class_id=? and (?::varchar is null or t.user_id=?) order by t.submitted_at,t.id
            """,r->{
                Evidence e=data.get(new Key(r.getString(1),r.getString(2)));
                if(e==null) return;
                double score=r.getInt(4);
                String method="SUBMITTED", outcome=null;
                try {
                    var result=json.readTree(r.getString(3));
                    if(result==null || !result.isObject()
                            || result.hasNonNull("id") && !r.getString(6).equals(result.path("id").asText())
                            || result.hasNonNull("assignmentId") && !r.getString(1).equals(result.path("assignmentId").asText()))
                        result=json.createObjectNode();
                    var earned=result.path("earnedPoints");
                    var max=result.path("maxPoints");
                    if(earned.isIntegralNumber() && max.isIntegralNumber() && earned.canConvertToInt() && max.canConvertToInt()
                            && QuizReceipt.consistent(earned.asInt(),max.asInt(),r.getInt(4)))
                        score=100.0*earned.asInt()/max.asInt();
                    method=result.path("reason").asText("SUBMITTED");
                    if(score==0 && result.path("answers").isArray() && !result.path("answers").isEmpty()) {
                        boolean marked=false;
                        for(var answer:result.path("answers")) {
                            marked|=answer.path("selectedIndex").asInt(-1)>=0 || answer.path("selectedOptionIds").size()>0;
                        }
                        outcome=marked?"NO_CORRECT_ANSWER":"BLANK_PAPER";
                    }
                } catch (java.io.IOException ignored) { /* Legacy submissions retained only an integer score. */ }
                e.quizReceipt(score,time(r,"submitted_at"),method,outcome);
            },cid,uid,uid);
        jdbc.query("""
            select b.assignment_id,b.user_id,b.lesson_id,b.stage,max(b.points),min(b.completed_at) as recorded_at
            from classroom_game_receipts b join assignments a on a.id=b.assignment_id
            where a.class_id=? and (?::varchar is null or b.user_id=?)
            group by 1,2,3,4
            """,r->{
                Evidence e=data.get(new Key(r.getString(1),r.getString(2)));
                if(e!=null) {
                    e.started=true;
                    e.recorded(time(r,"recorded_at"));
                    if(r.getObject(5)==null) e.missingScores.add(new Stage(r.getString(3),r.getInt(4)));
                    else e.add(r.getString(3),r.getInt(4),r.getDouble(5)/10.0);
                }
            },cid,uid,uid);
        jdbc.query("""
            select c.assignment_id,c.user_id,c.lesson_id,c.completed_at from completion_records c join assignments a on a.id=c.assignment_id
             where a.class_id=? and c.award_recorded and (?::varchar is null or c.user_id=?)
            """,r->{
                var work=works.get(r.getString(1));
                Evidence e=data.get(new Key(r.getString(1),r.getString(2)));
                if (work==null || e==null) return;
                var lesson=r.getString(3);
                // An award certifies completion of every required stage. Surviving
                // receipts for one stage must not conceal the loss of another.
                for(int stage:work.stages.getOrDefault(lesson,List.of())) {
                    if (e.best.getOrDefault(lesson,Map.of()).containsKey(stage)) continue;
                    e.missingScores.add(new Stage(lesson,stage));
                    e.recorded(time(r,"completed_at"));
                    e.started=true;
                }
            },cid,uid,uid);
        return data;
    }

    private static Result row(Work w,Evidence e,Instant now,boolean locked) {
        boolean expired=e.deadline!=null && !now.isBefore(e.deadline);
        boolean closed=!w.open();
        // An unstarted grant can still exist in storage after the personal deadline.
        // Only an effective grant protects a retry or blocks a second verified recovery.
        boolean replacement=e.replacement && !expired && !closed;
        boolean finished=closed || expired || e.ended!=null && !replacement;
        var passed=new LinkedHashMap<String,List<Integer>>();
        double sum=0;
        boolean all=!w.stages.isEmpty(),missing=false;
        for (var item:w.stages.entrySet()) {
            var scores=e.best.getOrDefault(item.getKey(),Map.of());
            var done=item.getValue().stream().filter(stage->scores.containsKey(stage)
                    || e.missingScores.contains(new Stage(item.getKey(),stage))).toList();
            missing|=done.stream().anyMatch(stage->!scores.containsKey(stage));
            passed.put(item.getKey(),done);
            all &= done.size()==item.getValue().size();
            sum+=item.getValue().stream().mapToDouble(i->scores.getOrDefault(i,0.0)).average().orElse(0);
        }
        // A stopped game cannot turn into a submission when the calendar passes its due date.
        boolean stopped=e.ended!=null && Set.of("REMOVED","CANCELED","REPLACED").contains(e.ended);
        boolean completed=w.quiz() ? e.submitted : all || e.submitted ||
                (e.started && !stopped && (expired || e.ended!=null));
        String reason=e.ended;
        Double score=e.quizScore;
        if(!w.quiz() && completed && !w.stages.isEmpty() && (!missing || closed || expired))
            score=sum/w.stages.size();
        // A valid retry is still evidence, but cannot silently settle two conflicting
        // copies of a different receipt. Keep it available if the loss is confirmed.
        boolean missingScore=(completed && score==null && e.verifyingMakeupId==null || missing || e.conflictingQuiz)
                && !w.canceled();
        if(w.canceled()) {score=0.0;reason=w.reason;}
        else if(finished && !completed && !e.playing) {
            score=0.0;
            if(reason==null || "CLOSED".equals(reason) && !e.started) reason="NOT_STARTED";
        }
        else if(completed && missingScore) {
            if (!"DEVICE_CHANGED".equals(reason)) reason="MISSING_SCORE";
            if(score==null && (closed||expired)) score=0.0;
        }
        else if (all && "DEADLINE".equals(reason) && !"DEADLINE".equals(e.previousGameReason))
            reason="COMPLETED";
        else if(completed && reason==null) reason=all?"COMPLETED":"DEADLINE";
        boolean canPlay=!locked && !closed && !expired && !e.unreachable &&
                (replacement || (w.quiz() ? !completed && !e.usedQuizSession : e.ended==null));
        Instant submitted=completed ? e.submission : null;
        if(!w.quiz() && !all && completed && e.finishedAt!=null) submitted=e.finishedAt;
        if(!w.quiz() && !all && completed && expired && (e.finishedAt==null || e.finishedAt.isAfter(e.deadline))) submitted=e.deadline;
        String incident=w.canceled() ? "NONE" : Objects.requireNonNullElse(e.incident,"NONE");
        // An old ended session still consumes the attempt. Without evidence of a
        // live grant, let INS investigate instead of advertising a start that returns 409.
        boolean unresolvedSession=e.ended==null && !expired && !closed
                || e.unprovenGrant && (e.ended==null || "CLOSED".equals(e.ended));
        if (e.usedQuizSession && !completed && !e.replacement && unresolvedSession && !w.canceled()
                && ("NONE".equals(incident) || "RESOLVED".equals(incident))) incident="VERIFYING";
        // A canceled makeup can expose a lost original again. A frozen class
        // cannot issue new work or reopen the investigation from the gradebook.
        // A departed learner may have been outside the export roster. On return, project
        // their old investigation as settled without rewriting its history or the CSV.
        if (e.exported && (missingScore || "VERIFYING".equals(incident) || "CONFIRMED".equals(incident)))
            incident=completed && !missingScore ? "RESOLVED" : "FINAL_LOSS";
        else if (missingScore && e.verifyingMakeupId==null && !e.pendingMakeup && !replacement &&
                ("NONE".equals(incident) || "RESOLVED".equals(incident))) incident="VERIFYING";
        else if ("FINAL_LOSS".equals(incident) && !missingScore && completed) incident="RESOLVED";
        if (!w.canceled() && e.pendingMakeup && (missingScore || !completed)) {
            reason="MAKEUP_PENDING";
            score=null;
        } else if ("VERIFYING".equals(incident) || "CONFIRMED".equals(incident)) {
            if (!completed || missingScore) {
                reason="VERIFYING";
                score=null;
            }
        } else if ("FINAL_LOSS".equals(incident) && !completed) {
            reason="LOST_RESULT";
            score=0.0;
        }
        if(e.previousGameSubmittedAt!=null) {
            submitted=e.previousGameSubmittedAt;
            // Closing an unused personal grant ends access, not the earlier submission.
            // An actual later device switch or voluntary departure still has its own reason.
            if (!w.canceled() && !missingScore && e.previousGameReason!=null &&
                    (e.ended==null || Set.of("CLOSED","CLOSED_WHILE_AWAY","NOT_STARTED").contains(e.ended)))
                reason=e.previousGameReason;
        }
        // The right is closed, but its last accepted score is not known yet.
        // Don't show, notify or aggregate a provisional zero.
        if (e.pendingDevice && !w.canceled()) score=null;
        if (!w.canceled() && e.verifyingMakeupId!=null && !e.exported) {
            reason="VERIFYING";
            score=null;
        }
        return new Result(w.id,w.title,w.kind,score,completed,reason,e.deadline,canPlay,passed,e.best,submitted,
                e.precise,missingScore,incident,e.affected,e.playing?e.quizAttemptId:null,
                replacement,w.canceled()?null:e.quizOutcome,w.canceled()?null:e.creditedMakeupId,
                w.canceled()?null:e.creditedMakeupDueAt,w.canceled()||e.exported?null:e.verifyingMakeupId,
                replacement?e.replacementStages:Map.of(),w.quiz() ? e.playing : e.openGame && !expired);
    }
    private static Double mean(Collection<Double> values) {
        var mean=values.stream().filter(Objects::nonNull).mapToDouble(Double::doubleValue).average();
        return mean.isPresent()?mean.getAsDouble():null;
    }
    private static Double mean(List<Result> rows, String kind,Map<String,Work> works) {
        return mean(rows.stream().filter(r->kind.equals(r.kind)&&works.get(r.id).parentId==null&&!works.get(r.id).canceled()).map(Result::score).toList());
    }

    public record PastResult(String id,String title,String kind,Double score,boolean completed,String reason,Instant submittedAt,
                             Integer passedStages,Integer totalStages,String parentId,String parentTitle,
                             String status,String quizOutcome) {}
    public record PastClass(String classId,String title,Instant leftAt,boolean removed,String reason,List<PastResult> results) {}

    /** Only own historical rows. Never expose current members, lesson data or challenge/quiz answers here. */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public List<PastClass> history(String uid) {
        var classes=jdbc.query("""
            select d.class_id,c.name,d.left_at,d.removed,d.reason
              from classroom_departures d join classrooms c on c.id=d.class_id
             where d.user_id=? order by d.left_at desc
            """,(r,i)->new PastClass(r.getString(1),r.getString(2),r.getTimestamp(3).toInstant(),
                    r.getBoolean(4),r.getString(5),new ArrayList<>()),uid);
        for(var past:classes) {
            var book=load(past.classId(),uid,true);
            var byId = new HashMap<String,Work>();
            for (var work : book.works()) byId.put(work.id(),work);
            for(var student:book.students()) for(var row:student.results()) {
                if(!past.removed() && row.score()==null && !row.completed()) continue;
                var work=byId.get(row.id());
                var parent=byId.get(work.parentId());
                past.results().add(new PastResult(row.id(),row.title(),row.kind(),past.removed()?Double.valueOf(0):row.score(),
                        row.completed(),past.removed()?"REMOVED":row.reason(),row.submittedAt(),
                        work.quiz()?null:row.passed().values().stream().mapToInt(List::size).sum(),
                        work.quiz()?null:work.stages().values().stream().mapToInt(List::size).sum(),
                        work.parentId(),parent==null?null:parent.title(),work.status(),
                        past.removed()||work.canceled()?null:row.quizOutcome()));
            }
        }
        return classes.stream().filter(p->p.removed() || !p.results().isEmpty()).toList();
    }

    public Gradebook load(String cid,String onlyUser) {
        return load(cid,onlyUser,false);
    }

    // Only omitted prerequisites matter here. Within a delivery the learner can
    // still complete a visible prerequisite in order, just as during issuance.
    private static Set<Stage> blockedByFamily(Work parent,Work target,String uid,Collection<Work> children,
                                              Map<Key,Evidence> data,String excluded) {
        var blocked=new HashSet<Stage>();
        for (var part:target.stages().entrySet()) {
            var lesson=part.getKey();
            var required=part.getValue();
            var original=parent.stages().getOrDefault(lesson,List.of());
            if (original.equals(required)) continue;
            var available=new HashSet<Integer>();
            for (var other:java.util.stream.Stream.concat(java.util.stream.Stream.of(parent),children.stream()).toList()) {
                if (other.id().equals(excluded)) continue;
                var e=data.get(new Key(other.id(),uid));
                if (e==null) continue;
                for (int step:other.stages().getOrDefault(lesson,List.of()))
                    if (e.best.getOrDefault(lesson,Map.of()).containsKey(step)
                            || e.missingScores.contains(new Stage(lesson,step))) available.add(step);
            }
            for (int step:ClassroomGames.lockedStages(original,required,required,available))
                blocked.add(new Stage(lesson,step));
        }
        return blocked;
    }

    /** Caller holds the class writer lock. Use the original receipts, not the
     * already merged parent mark, including recipients who may later return. */
    void requireIndependentCancellation(Gradebook book,Work removed) {
        var siblings=book.works().stream().filter(w->removed.parentId().equals(w.parentId())
                && !removed.id().equals(w.id()) && w.open()
                && !Collections.disjoint(removed.recipientUserIds(),w.recipientUserIds())).toList();
        if (siblings.isEmpty()) return;
        Work parent=work(book,removed.parentId());
        var family=new HashMap<String,Work>();
        family.put(parent.id(),parent);
        for(var w:book.works()) if(parent.id().equals(w.parentId()) && !w.canceled()) family.put(w.id(),w);
        var raw=evidence(book.classId(),null,family);
        Instant now=clock.now();
        var children=family.values().stream().filter(w->w.parentId()!=null).toList();
        for (var active:siblings) for (String uid:active.recipientUserIds()) {
            var lost=raw.get(new Key(removed.id(),uid));
            var current=raw.get(new Key(active.id(),uid));
            if (lost==null || current==null || !row(active,current,now,false).canPlay()) continue;
            var after=blockedByFamily(parent,active,uid,children,raw,removed.id());
            if (!after.isEmpty() && !after.equals(blockedByFamily(parent,active,uid,children,raw,null)))
                throw ApplicationException.resourceConflict("Hủy đợt này sẽ khóa chặng của đợt bù đang mở “"
                        +active.title()+"” (#"+active.id()+"). Hãy hoàn tất hoặc hủy đợt phụ thuộc trước.");
        }
    }

    private Gradebook load(String cid,String onlyUser,boolean past) {
        var room=jdbc.queryForMap("select archived_at,locked_at,exported_at from classrooms where id=?",cid);
        var exported=(Timestamp)room.get("exported_at");
        boolean locked=room.get("locked_at")!=null || room.get("archived_at")!=null || exported!=null;
        var byId=new LinkedHashMap<String,Work>();
        works(cid).forEach(w->byId.put(w.id,w));
        var data=evidence(cid,onlyUser,byId);
        if (exported!=null) data.values().forEach(e->e.exported=true);
        Instant now=clock.now();
        if (data.values().stream().anyMatch(e -> e.playing)) {
            for (var grade : sessions.getObject().pendingGrades(cid, onlyUser, now)) {
                var e = data.get(new Key(grade.work(),grade.user()));
                if (e == null || !e.playing) continue;
                e.playing=false;
                e.replacement=false;
                e.quizReceipt(grade.score(),grade.at(),grade.reason(),grade.outcome());
            }
        }
        var roster=jdbc.query("""
            select e.user_id,u.name,u.email from %s e join app_users u on u.id=e.user_id
             where e.class_id=? and u.role=? and (?::varchar is null or e.user_id=?) order by u.name,u.id
            """.formatted(past?"classroom_departures":"enrollments"),(r,i)->new Student(r.getString(1),r.getString(2),r.getString(3),null,null,new ArrayList<>()),
                cid,UserRole.LEARNER.code(),onlyUser,onlyUser);
        Map<String,String> blockers=new HashMap<>();
        Map<String,Integer> running=new HashMap<>();
        List<String> pending=new ArrayList<>();
        var children=byId.values().stream().filter(w->w.parentId!=null && !w.canceled())
                .collect(java.util.stream.Collectors.groupingBy(Work::parentId));
        var students=new ArrayList<Student>();
        for(var person:roster) {
            var rows=person.results;
            for(var w:byId.values()) {
                Evidence e=data.get(new Key(w.id,person.userId));
                if(e==null) continue;
                if (w.parentId!=null && !w.quiz() && w.open()) {
                    var blocked=blockedByFamily(byId.get(w.parentId),w,person.userId,children.get(w.parentId),data,null);
                    e.unreachable=!blocked.isEmpty() && blocked.size()==w.stages.values().stream().mapToInt(List::size).sum();
                }
                Result own=row(w,e,now,locked);
                if(e.pendingDevice && !w.canceled() && !pending.contains(ClassroomSubmissionLocks.PROCESSING))
                    pending.add(ClassroomSubmissionLocks.PROCESSING);
                if (own.submitOnLeave && w.open()) running.merge(w.id,1,Integer::sum);
                if(w.open() && (e.deadline==null || now.isBefore(e.deadline)) &&
                        (!own.completed && !e.usedQuizSession || own.replacement || e.playing))
                    blockers.put(w.id,e.unreachable?"Thiếu chặng trước. Hãy hủy đợt bù này và giao lại đủ chặng.":
                            own.replacement?"Còn lượt thay thế có hiệu lực.":"Còn sinh viên được làm bài.");
                if(w.parentId!=null) rows.add(own);
            }
            // Score only active linked makeups, never duplicate the original in the class average.
            for(var w:byId.values()) {
                if(w.parentId!=null) continue;
                Evidence root=data.get(new Key(w.id,person.userId));
                if(root==null) continue;
                var makeups=children.getOrDefault(w.id,List.of());
                // A later improved stage does not move the first valid completion.
                // Resolve the original before merging; the child has its own deadline.
                Result firstGame=!w.quiz() && !makeups.isEmpty() ? row(w,root,now,locked) : null;
                boolean originalComplete=firstGame!=null && firstGame.completed();
                for(var child:makeups) {
                    Evidence extra=data.get(new Key(child.id,person.userId));
                    if(extra!=null) {
                        Result attempt=row(child,extra,now,locked);
                        root.merge(extra,child,attempt,now);
                        if (!w.quiz() && !originalComplete && attempt.completed() && attempt.submittedAt()!=null
                                && (firstGame.submittedAt()==null || attempt.submittedAt().isBefore(firstGame.submittedAt())))
                            firstGame=attempt;
                    }
                }
                if (firstGame!=null) root.resolveStageLosses();
                if (firstGame!=null && firstGame.completed()) {
                    root.previousGameSubmittedAt=firstGame.submittedAt();
                    root.previousGameReason=firstGame.reason();
                    if (!originalComplete) {
                        root.ended=firstGame.reason();
                        root.creditedMakeupId=firstGame.id();
                        root.creditedMakeupDueAt=firstGame.dueAt();
                    }
                }
                rows.add(row(w,root,now,locked));
            }
            for (Result entry:rows) {
                if (!"VERIFYING".equals(entry.incidentStatus) && !"CONFIRMED".equals(entry.incidentStatus)) continue;
                String task="VERIFYING".equals(entry.incidentStatus)
                        ? "Sự cố đang xác minh." : "Cần xử lý sự cố đã xác nhận.";
                String key=entry.id.substring(Math.max(0,entry.id.length()-8));
                pending.add("“"+entry.title+"” (#"+key+") · "+person.name+" · "+task);
            }
            students.add(new Student(person.userId,person.name,person.email,
                    mean(rows,"quiz",byId),mean(rows,"practice",byId),rows));
        }
        var works=byId.values().stream().map(w->new Work(w.id,w.title,w.kind,w.status,w.parentId,w.reason,
                w.archivedAt,w.dueAt,w.preciseDeadline,w.stages,w.recipientUserIds,w.open()&&!locked&&!blockers.containsKey(w.id),
                blockers.get(w.id),w.makeupReason,running.getOrDefault(w.id,0),w.answersPublished,w.answersEverPublished)).toList();
        String blocker=exported!=null?"Lớp đã xuất bảng điểm.":locked?"Lớp đang khóa hoặc lưu trữ.":
                works.stream().anyMatch(Work::open)?"Hãy đóng hoặc hủy tất cả đợt giao, kể cả đợt bù.":
                pending.isEmpty()?null:pending.getFirst();
        var archiveBlockers = works.stream().filter(Work::open).map(work -> {
            String label = work.parentId() == null ? "Đợt giao" : "Đợt bù";
            String key = work.id().substring(Math.max(0, work.id().length()-8));
            String task = work.blocker() == null ? "Cần đóng hoặc hủy đợt." : work.blocker();
            return label+" “"+work.title()+"” (#"+key+") · "+task;
        }).collect(java.util.stream.Collectors.toCollection(ArrayList::new));
        archiveBlockers.addAll(pending);
        return new Gradebook(cid,exported==null?null:exported.toInstant(),students,works,blocker==null,blocker,
                mean(students.stream().map(Student::quizAverage).toList()),mean(students.stream().map(Student::practiceAverage).toList()),archiveBlockers);
    }

    public static Work work(Gradebook book,String id) {
        return book.works.stream().filter(w->w.id.equals(id)).findFirst().orElseThrow(ResourceNotFoundException::new);
    }
}
