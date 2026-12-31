package edu.algoventure.service;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import edu.algoventure.dto.response.AssignmentResponse;
import edu.algoventure.enums.GameDifficulty;
import edu.algoventure.exception.ApplicationException;
import edu.algoventure.model.GameChallenge;
import java.time.*;
import java.util.*;
import java.util.function.Supplier;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.context.request.*;

@Service
@RequiredArgsConstructor
public class ClassroomGames {
    private final ClassroomLifecycle lifecycle;
    private final JdbcTemplate jdbc;
    private final ObjectMapper json;
    private final GameDatabaseClock clock;
    private final ClassroomScenes scenes;
    private final TransactionTemplate transaction;
    private final ClassroomSubmissionLocks submissions;

    private static final String ARRIVAL = ClassroomGames.class.getName() + ".arrival";
    private static final String DEFERRED_USER = ClassroomGames.class.getName() + ".deferredUser";
    private static final String BOARD_STAGE = """
        jsonb_build_array(coalesce(g.classroom_stage,case when g.lesson_id like 'linked-%' then
          case g.difficulty when 'medium' then 2 when 'hard' then 3 else 1 end else 1 end))
        """;
    // After a scoped reopening, old boards outside the new right are inert, even if they
    // were never replaced themselves. A delayed write must not settle the new device's game.
    static final String CURRENT_BOARD = """
        not exists(select from classroom_rights r
          where r.work_id=g.assignment_id and r.user_id=g.user_id and r.stage_scope is not null
          and ((r.stage_scope -> g.lesson_id) @> %1$s) is not true)
        and not exists(select from classroom_game_replacements x
          where x.work_id=g.assignment_id and x.user_id=g.user_id
          and (g.issued_at is null or x.granted_at>g.issued_at)
          and (x.stage_scope is null or (x.stage_scope -> g.lesson_id) @> %1$s))
        """.formatted(BOARD_STAGE);

    /** Preserve arrival time across device checks, player locks and validation. */
    public Instant writeTime() {
        if(RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes attr
                && attr.getRequest().getAttribute(ARRIVAL) instanceof Instant received) return received;
        return clock.now();
    }

    private static String header(String name) {
        if(RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes attr)
            return attr.getRequest().getHeader(name);
        return null;
    }
    private static String device() {
        String id=header("X-Classroom-Device");
        if(id==null || id.isBlank() || id.length()>128)
            throw ApplicationException.validationFailed("Hãy cập nhật ứng dụng để xác nhận thiết bị làm bài.");
        return id;
    }
    static int selected(int fallback) {
        String raw=header("X-Classroom-Stage");
        if(raw==null) return fallback;
        if(!raw.matches("[123]")) throw ApplicationException.validationFailed("Chặng không hợp lệ.");
        return Integer.parseInt(raw);
    }
    /** Runs before issuance, in its own transaction. A rejected new device must not roll back submission. */
    @Transactional
    public boolean switchDevice(String uid,String work,String board) {
        String id=device();
        Instant requestedAt=clock.now();
        lockClassForSwitch(work);
        // A delayed issuance retry for a superseded board is not play on the new grant.
        // Check under the same classroom lock as the switch so a replacement cannot slip in.
        if(board!=null && Boolean.TRUE.equals(jdbc.queryForObject("""
                select exists(select from game_challenges g where g.id=? and g.user_id=?
                  and (g.assignment_id is distinct from ? or not (%s)))
                """.formatted(CURRENT_BOARD), Boolean.class,board,uid,work)))
            throw ApplicationException.challengeUnavailable("Lượt cũ đã được thay thế hoặc thuộc bài khác.");
        return switchDevice(uid,work,id,requestedAt);
    }

    // A grant, cancellation or departure must not race the change between its
    // eligibility check and its update of the recipient's rights.
    private void lockClassForSwitch(String work) {
        jdbc.query("""
            select c.id from classrooms c join assignments a on a.class_id=c.id where a.id=? for share of c
            """, rs -> { }, work);
    }

    private boolean switchDevice(String uid,String work,String id,Instant requestedAt) {
        expireDue(work);
        var cutoff=java.sql.Timestamp.from(requestedAt);
        var rows=jdbc.query("""
            select w.class_id,r.device_id from classroom_rights r join classroom_work w on w.id=r.work_id
            join enrollments e on e.class_id=w.class_id and e.user_id=r.user_id
            join assignments a on a.id=w.assignment_id join classrooms c on c.id=w.class_id
            where r.work_id=? and r.user_id=? and r.finished_at is null and r.device_id is not null
              and a.status='Active' and w.canceled_at is null and c.archived_at is null and c.locked_at is null
              and (%s>?) is not false
              and r.started_at<=? and (r.replacement_at is null or r.replacement_at<=?)
            for update of r
            """.formatted(ClassroomLifecycle.GAME_CUTOFF),(r,i)->Map.entry(r.getString(1),r.getString(2)),work,uid,cutoff,cutoff,cutoff);
        if(rows.isEmpty() || id.equals(rows.getFirst().getValue())) return false;
        // Stop both devices immediately. An earlier upload may be waiting for the
        // account writer. Never wait for it while holding this recipient's row.
        boolean ready = submissions.canSettle(work,uid);
        jdbc.update("""
                update classroom_rights set end_reason='DEVICE_CHANGED',finished_at=?,replacement=false,settle_device=?
                where work_id=? and user_id=?
                """,cutoff,!ready,work,uid);
        if (ready) lifecycle.notifyGame(rows.getFirst().getKey(),work,uid,null,0,null);
        return true;
    }

    /**
     * Register the in-flight write before taking the player lock. The shared locks live
     * until the same transaction commits its receipt (or rolls back). Readers and other
     * players can continue. Expiry probes just this recipient, export probes the class.
     * Never wait for the player while holding a competing classroom or expiry lock.
     */
    public <T> T write(String email, String work, String lesson, UUID challengeId, UUID attemptId,
                       Integer incomingEvents, Supplier<T> action) {
        if (work == null) return action.get();
        T result = transaction.execute(status -> {
            // The full request is here. Even registration may wait for an export or a close.
            Instant receivedAt = clock.now();
            if (RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes attr)
                attr.getRequest().setAttribute(ARRIVAL, receivedAt);
            submissions.register(work,email.toLowerCase(Locale.ROOT));
            if (switchForWrite(email,work,lesson,challengeId,attemptId,incomingEvents,receivedAt)) return null;
            T accepted = Objects.requireNonNull(action.get());
            // Usually the last timely writer can publish the set score immediately.
            // Rollbacks and concurrent writers are picked up by the scheduled sweep.
            if (RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes attr
                    && attr.getRequest().getAttribute(DEFERRED_USER) instanceof String uid)
                settleDevices(work,uid,false);
            return accepted;
        });
        // A switch must commit the automatic submission before the caller sees HTTP 409.
        if (result == null) throw ApplicationException.resourceConflict("Đã tự nộp do đổi thiết bị.");
        return result;
    }

    /** A receipt retry or a repeated log prefix is not renewed play on another device. */
    private boolean switchForWrite(String email, String work, String lesson, UUID challengeId, UUID attemptId,
                                   Integer incomingEvents, Instant receivedAt) {
        String incoming = header("X-Classroom-Device");
        if (incoming == null || incoming.isBlank() || incoming.length() > 128) return false;
        var different=jdbc.queryForList("""
            select r.user_id from classroom_rights r join app_users u on u.id=r.user_id
            where u.email=? and r.work_id=? and r.finished_at is null and r.device_id<>?
            for no key update of u
            """,String.class,email.toLowerCase(Locale.ROOT),work,incoming);
        if (different.isEmpty()) return false;
        String uid=different.getFirst();
        // Keep the same player -> classroom -> right lock order as a normal write. A
        // repeated prefix can fall through to the write handler without switching.
        lockClassForSwitch(work);
        boolean playing = Boolean.TRUE.equals(jdbc.queryForObject("""
            select exists(
              select from game_challenges g
              where g.assignment_id=? and g.user_id=? and g.lesson_id=? and g.id=?
                and exists(select from algorithms l where l.id=g.lesson_id
                    and g.scene_version>=l.minimum_scene_version and l.status='Published')
                and not exists(select from accepted_attempts a
                    where a.user_id=g.user_id and a.client_attempt_id=g.id and a.receipt_recorded)
                and not exists(select from learning_attempts l
                    where l.user_id=g.user_id and l.client_attempt_id=? and l.event_count>=?)
                and
            """ + CURRENT_BOARD + ")",Boolean.class,work,uid,lesson,challengeId.toString(),attemptId.toString(),incomingEvents));
        return playing && switchDevice(uid,work,incoming,receivedAt);
    }

    public Instant effectiveTime(GameChallenge challenge,Instant now) {
        if(challenge.getAssignmentId()==null || challenge.getIssuedAt()==null) return now;
        String classroom=jdbc.queryForObject("select class_id from classroom_work where id=?",String.class,challenge.getAssignmentId());
        return now.minus(lifecycle.pausedTime(classroom,challenge.getLessonId(),challenge.getIssuedAt(),now,null));
    }

    /**
     * Receipt bounds the clock and determines eligibility, but transport time is never play time.
     * The raw board clock includes personal absences and outages, even after a restart.
     * Clip the union of server pauses at the final input, before animation or upload.
     */
    public long scoredElapsed(GameChallenge board, Long rawMs, long activeMs, int elapsedMs,
                              Instant receivedAt, Instant effectiveReceipt, Duration legacySpan) {
        Instant start = board.getIssuedAt();
        if (rawMs == null) {
            // Older Bubble events only have a net clock. Older gameplay-v1 logs have an
            // elapsed clock including time in the background, independent of receipt.
            if ("bubble".equals(board.getLessonId()) || activeMs < 0 || activeMs > elapsedMs + 1000L
                    || !GameStageScores.withinIssuedTime(start, receivedAt, elapsedMs)) return activeMs;
            rawMs = Math.max(activeMs, elapsedMs);
            // Old restored journals can already include a net offset. Treat the device's
            // date span only as a hint, never as the duration to score. The separate
            // server pause history must account for the whole gap before the last move.
            if (!receivedAt.equals(effectiveReceipt) && legacySpan != null
                    && legacySpan.compareTo(Duration.ofMillis(rawMs + 1000)) > 0
                    && legacySpan.compareTo(Duration.between(start, receivedAt).plusSeconds(1)) <= 0) {
                var net = Duration.between(start, effectiveTime(board, start.plus(legacySpan))).toMillis();
                if (Math.abs(net - rawMs) <= 1000) return rawMs;
            }
        } else if (!GameStageScores.withinIssuedTime(start, receivedAt, rawMs)
                || activeMs < 0 || activeMs > rawMs + 1000L || activeMs > elapsedMs + 1000L) {
            throw ApplicationException.validationFailed("Đồng hồ kết thúc không khớp lượt chơi đã cấp.");
        }
        if (receivedAt.equals(effectiveReceipt)) return rawMs;
        Instant end = start.plusMillis(rawMs);
        return Math.max(0, Duration.between(start, effectiveTime(board, end)).toMillis());
    }

    /** A completed upload may have arrived before INS closed the set while the account writer was busy. */
    public boolean receivedBeforeClose(String work, Instant receivedAt) {
        return receivedAt != null && Boolean.TRUE.equals(jdbc.queryForObject("""
                select exists(select from classroom_work where id=? and canceled_at is null and closed_at>?)
                """,Boolean.class,work,java.sql.Timestamp.from(receivedAt)));
    }

    public void requirePlaying(String work,String uid,Instant receivedAt) {
        var rows=jdbc.queryForList("select device_id,finished_at,end_reason,replacement_at,settle_device from classroom_rights where work_id=? and user_id=? for update",work,uid);
        if(rows.isEmpty()) return;
        var row=rows.getFirst();
        // INS can grant a new window while a previous submission waits for the writer.
        // Only a request already received then can use the previous device and deadline.
        if(receivedAt!=null && row.get("replacement_at") instanceof java.sql.Timestamp granted
                && receivedAt.isBefore(granted.toInstant())) {
            row=jdbc.queryForMap("""
                select prior_device_id device_id,prior_end_reason end_reason,prior_finished_at finished_at,
                       prior_deadline deadline from classroom_game_replacements
                 where work_id=? and user_id=? and granted_at>? order by granted_at limit 1
                """,work,uid,java.sql.Timestamp.from(receivedAt));
            if(row.get("deadline") instanceof java.sql.Timestamp cutoff && !receivedAt.isBefore(cutoff.toInstant()))
                throw ApplicationException.resourceConflict("Lượt cũ đã quá hạn.");
        }
        // A close also checks the (possibly earlier) work.closed_at in learnerAssignment.
        if(row.get("finished_at") instanceof java.sql.Timestamp finished) {
            boolean pendingSwitch=Boolean.TRUE.equals(row.get("settle_device")) && "DEVICE_CHANGED".equals(row.get("end_reason"));
            if(receivedAt==null || !receivedAt.isBefore(finished.toInstant()) ||
                    !(pendingSwitch || "DEADLINE".equals(row.get("end_reason")) || "CLOSED".equals(row.get("end_reason"))))
                throw ApplicationException.resourceConflict("Bài đã nộp.");
            if (pendingSwitch && RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes attr)
                attr.getRequest().setAttribute(DEFERRED_USER,uid);
        }
        if(row.get("device_id")!=null && !row.get("device_id").equals(device()))
            throw ApplicationException.resourceConflict("Bạn chỉ được làm bài trên thiết bị ban đầu.");
    }

    private List<Integer> scope(AssignmentResponse work,String uid,String lesson) {
        return scope(work,uid,lesson,null);
    }

    private List<Integer> scope(AssignmentResponse work,String uid,String lesson,Instant receivedAt) {
        var rows=jdbc.query("""
            select coalesce(case when x.granted_at is null then r.stage_scope else x.prior_stage_scope end,
                            w.stage_scope)::text from classroom_work w
              left join classroom_rights r on r.work_id=w.id and r.user_id=?
              left join lateral (select prior_stage_scope,granted_at from classroom_game_replacements
                  where work_id=r.work_id and user_id=r.user_id and granted_at>?
                  order by granted_at limit 1) x on true
            where w.id=?
            """,(r,i)->r.getString(1),uid,receivedAt==null?null:java.sql.Timestamp.from(receivedAt),work.getId());
        if(rows.isEmpty() || rows.getFirst()==null) return ClassroomResults.stageNumbers(lesson,work.getLessonConfigs().getOrDefault(lesson,Map.of()));
        return stageMap(rows.getFirst()).getOrDefault(lesson,List.of());
    }

    private Map<String,List<Integer>> stageMap(String data) {
        try { return json.readValue(data,new TypeReference<>() {}); }
        catch(java.io.IOException invalid) { throw new IllegalStateException(invalid); }
    }

    private String unionScope(String current,String added) {
        if (current==null || added==null) return null; // Unrestricted within the delivered set.
        var combined=stageMap(current);
        stageMap(added).forEach((lesson,stages)->combined.merge(lesson,stages,
                (a,b)->java.util.stream.Stream.concat(a.stream(),b.stream()).distinct().sorted().toList()));
        try { return json.writeValueAsString(combined); }
        catch(java.io.IOException invalid) { throw new IllegalStateException(invalid); }
    }

    /** Caller holds the classroom lock and has already settled deadlines. */
    public void replace(String work,String uid,String reason,String selected,boolean withinDeadline,
                        ClassroomResults.Gradebook book) {
        var original=book.students().stream().filter(s->s.userId().equals(uid))
                .flatMap(s->s.results().stream()).filter(r->r.id().equals(work)).findFirst().orElseThrow();
        var existing=jdbc.queryForList("""
            select r.device_id,r.finished_at,r.end_reason,r.stage_scope::text as scope,
                   coalesce(g.protected_stages,g.stage_scope)::text as protected,
                   coalesce(g.protected_from,g.granted_at) as protected_from
              from classroom_rights r left join classroom_game_replacements g
                on (g.work_id,g.user_id,g.granted_at)=(r.work_id,r.user_id,r.replacement_at)
             where r.work_id=? and r.user_id=? for update of r
            """,work,uid);
        boolean preserve=withinDeadline && (existing.isEmpty() || existing.getFirst().get("finished_at")==null);
        var prior=existing.isEmpty()?Map.<String,Object>of():existing.getFirst();
        String previous=(String)prior.get("scope");
        String playable=preserve ? unionScope(previous,selected) : selected;
        String protectedStages=null;
        if (original.replacement()) {
            var active=original.replacementStages();
            if (selected==null || active.isEmpty() || !preserve || stageMap(selected).entrySet().stream()
                    .anyMatch(entry -> !Collections.disjoint(entry.getValue(),active.getOrDefault(entry.getKey(),List.of()))))
                throw ApplicationException.resourceConflict("Chặng đã có lượt thay thế còn hiệu lực.");
            protectedStages=unionScope((String)prior.get("protected"),selected);
        }
        // An unused, expired grant can itself be replaced. Carry the original
        // receipt's reason along with its time through every such grant.
        var priorReason=prior.get("end_reason");
        if (original.submittedAt()!=null && original.reason()!=null &&
                Set.of("DEADLINE","COMPLETED","DEVICE_CHANGED","LEFT_CLASS").contains(original.reason()))
            priorReason=original.reason();
        jdbc.update("""
            with granted as (
              insert into classroom_rights(work_id,user_id,replacement,replacement_at,replacement_reason,stage_scope)
                values(?,?,true,clock_timestamp(),?,?::jsonb)
              on conflict(work_id,user_id) do update set
                replacement=true,replacement_at=excluded.replacement_at,replacement_reason=excluded.replacement_reason,
                stage_scope=excluded.stage_scope,finished_at=null,end_reason=null,
                device_id=case when ? then classroom_rights.device_id end,
                started_at=case when ? then classroom_rights.started_at end
              returning work_id,user_id,replacement_at
            )
            insert into classroom_game_replacements(work_id,user_id,granted_at,stage_scope,prior_device_id,
                        prior_stage_scope,prior_deadline,prior_finished_at,prior_end_reason,prior_submission_at,
                        protected_stages,protected_from)
              select work_id,user_id,replacement_at,?::jsonb,?,?::jsonb,?,?,?,?,?::jsonb,? from granted
            """,work,uid,reason,playable,preserve,preserve,selected,prior.get("device_id"),previous,
            original.dueAt()==null?null:java.sql.Timestamp.from(original.dueAt()),prior.get("finished_at"),priorReason,
            original.submittedAt()==null?null:java.sql.Timestamp.from(original.submittedAt()),
            protectedStages,protectedStages==null?null:prior.get("protected_from"));
    }
    private List<Integer> passed(String work,String uid,String lesson) {
        return jdbc.queryForList("""
            select distinct coalesce(g.classroom_stage,a.stage) from accepted_attempts a
             left join game_challenges g on g.id=a.client_attempt_id and g.user_id=a.user_id
             where a.assignment_id=? and a.user_id=? and a.lesson_id=? and a.receipt_recorded
            """,Integer.class,work,uid,lesson);
    }

    /** A smaller grant can omit a prerequisite only when the learner has already
     * passed it in the original work or a non-cancelled linked makeup. */
    public void validateRecoveryScope(ClassroomResults.Work work,Set<String> users,String selected,
                                      ClassroomResults.Gradebook book) {
        if(work.quiz()) return;
        var root=work.parentId()==null?work:ClassroomResults.work(book,work.parentId());
        var target=selected==null ? work.stages() : stageMap(selected);
        for(var person:book.students()) {
            if(!users.contains(person.userId())) continue;
            var previous=person.results().stream().filter(r->r.id().equals(root.id())).findFirst()
                .orElseThrow(()->ApplicationException.resourceConflict("Sinh viên chưa nhận bài gốc."));
            target.forEach((lesson,stages)->{
                var original=root.stages().getOrDefault(lesson,List.of());
                var passed=previous.passed().getOrDefault(lesson,List.of());
                if(!original.containsAll(stages) || !lockedStages(original,stages,stages,passed).isEmpty())
                    throw ApplicationException.resourceConflict(
                        "Chưa qua chặng trước của bài gốc. Hãy cấp cả các chặng bị ảnh hưởng theo thứ tự.");
            });
        }
    }

    /** Visible stages use this delivery's progress. Omitted stages retain the
     * prerequisites from the original delivery, including valid linked results. */
    static List<Integer> lockedStages(List<Integer> original,List<Integer> visible,
                                      Collection<Integer> here,Collection<Integer> family) {
        List<Integer> locked=new ArrayList<>();
        boolean blocked=false;
        for(int step:original) {
            boolean assigned=visible.contains(step);
            if(assigned && blocked) locked.add(step);
            if(!(assigned?here:family).contains(step)) blocked=true;
        }
        return locked;
    }

    public void validate(AssignmentResponse work,String uid,String lesson,int stage) {
        validate(work,uid,lesson,stage,null);
    }

    public void validate(AssignmentResponse work,String uid,String lesson,int stage,Instant receivedAt) {
        var stages=scope(work,uid,lesson,receivedAt);
        var original=ClassroomResults.stageNumbers(lesson,work.getLessonConfigs().getOrDefault(lesson,Map.of()));
        if(!stages.contains(stage) || !original.contains(stage))
            throw ApplicationException.validationFailed("Chặng không có trong đợt giao.");
        if(original.getFirst()==stage) return;
        var here=new HashSet<Integer>();
        var family=new HashSet<Integer>();
        // Match the report's proof of passage. A recorded award covers just the stages
        // delivered in that work, even when a numeric receipt has since gone missing.
        jdbc.query("""
            with family as (
                select related.id,related.stage_scope
                from classroom_work w join classroom_work related on related.class_id=w.class_id
                  and coalesce(related.parent_id,related.id)=coalesce(w.parent_id,w.id)
                join assignment_recipients ar on ar.assignment_id=related.id and ar.user_id=?
                where w.id=? and related.canceled_at is null
            )
            select f.id,a.stage from family f join classroom_game_receipts a on a.assignment_id=f.id
                where a.user_id=? and a.lesson_id=?
            union
            select f.id,covered.stage::int from family f join completion_records c on c.assignment_id=f.id
                cross join lateral jsonb_array_elements_text(
                    case when f.stage_scope is null then to_jsonb(?::int[]) else f.stage_scope->c.lesson_id end
                ) covered(stage)
                where c.user_id=? and c.lesson_id=? and c.award_recorded
            """,r->{
                if(work.getId().equals(r.getString(1))) here.add(r.getInt(2));
                family.add(r.getInt(2));
            },uid,work.getId(),uid,lesson,original.toArray(Integer[]::new),uid,lesson);
        if(lockedStages(original,stages,here,family).contains(stage))
            throw ApplicationException.challengeUnavailable("Hãy hoàn thành chặng được giao trước đó.");
    }

    public Map<String,Object> configuration(AssignmentResponse work,String uid,String lesson,int fallback,boolean start) {
        int stage=selected(fallback);
        if(lesson.startsWith("linked-") && stage!=fallback)
            throw ApplicationException.validationFailed("Chặng không khớp yêu cầu.");
        validate(work,uid,lesson,stage);
        if(start) {
            String device=device();
            int n=jdbc.update("""
              insert into classroom_rights(work_id,user_id,started_at,device_id) values(?,?,clock_timestamp(),?)
              on conflict(work_id,user_id) do update set
              started_at=coalesce(classroom_rights.started_at,excluded.started_at),device_id=excluded.device_id
              where classroom_rights.finished_at is null and (classroom_rights.device_id is null or classroom_rights.device_id=excluded.device_id)
              """,work.getId(),uid,device);
            if(n==0) throw ApplicationException.resourceConflict("Không thể tiếp tục trên thiết bị này.");
        }
        var config=new LinkedHashMap<>(work.getLessonConfigs().getOrDefault(lesson,Map.of()));
        if(config.get("stages") instanceof List<?> list) {
            for(Object raw:list) {
                Map<?,?> item=(Map<?,?>)raw;
                if(((Number)item.get("stage")).intValue()!=stage) continue;
                config.put("difficulty",GameDifficulty.values()[stage-1].value());
                config.put("timeLimitSeconds",Objects.requireNonNullElse(item.get("timeLimitSeconds"),300));
            }
        }
        config.putIfAbsent("timeLimitSeconds",300);
        return config;
    }
    public void markIssued(GameChallenge challenge) {
        if(challenge.getAssignmentId()==null) return;
        challenge.assignScene(scenes.require(challenge.getLessonId(), null, true));
        int stage=challenge.getLessonId().startsWith("linked-")
                ?GameDifficulty.fromValue(challenge.getDifficulty()).ordinal()+1:selected(1);
        challenge.assignStage(stage);
    }
    public void checkIssued(GameChallenge issued) {
        checkIssued(issued,null);
    }
    public void checkIssued(GameChallenge issued,Instant receivedAt) {
        if(issued.getAssignmentId()==null) return;
        scenes.require(issued.getLessonId(), issued.getSceneVersion(), true);
        boolean active=Boolean.TRUE.equals(jdbc.queryForObject(
                "select " + CURRENT_BOARD + " from game_challenges g where g.id=?",Boolean.class,issued.getId()));
        if(active) return;
        // A board that was already invalid at receipt never becomes valid again.
        // Even if multiple replacements arrived, consult only the first boundary after receipt.
        if(receivedAt==null || !Boolean.TRUE.equals(jdbc.queryForObject("""
              select exists(
                select from game_challenges g
                join lateral (
                    select prior_stage_scope from classroom_game_replacements x
                     where x.work_id=g.assignment_id and x.user_id=g.user_id and x.granted_at>?
                     order by x.granted_at limit 1
                ) p on true
                where g.id=? and g.issued_at<=?
                  and (p.prior_stage_scope is null or (p.prior_stage_scope -> g.lesson_id) @> %1$s)
                  and not exists(select from classroom_game_replacements x
                       where x.work_id=g.assignment_id and x.user_id=g.user_id
                       and x.granted_at>g.issued_at and x.granted_at<=?
                       and (x.stage_scope is null or (x.stage_scope -> g.lesson_id) @> %1$s)))
              """.formatted(BOARD_STAGE),Boolean.class,java.sql.Timestamp.from(receivedAt),issued.getId(),
              java.sql.Timestamp.from(receivedAt),java.sql.Timestamp.from(receivedAt))))
            throw ApplicationException.challengeUnavailable("Lượt cũ đã được thay thế.");
    }

    public void consumeIfComplete(AssignmentResponse work,String uid) {
        if(!lifecycle.hasReplacement(work.getId(),uid)) return;
        var grant=jdbc.queryForList("""
            select coalesce(g.protected_stages,g.stage_scope)::text from classroom_game_replacements g
              join classroom_rights r on r.work_id=g.work_id and r.user_id=g.user_id and r.replacement_at=g.granted_at
              where g.work_id=? and g.user_id=? and g.stage_scope is not null
            """,String.class,work.getId(),uid);
        var target=grant.isEmpty() ? null : stageMap(grant.getFirst());
        var fresh=new HashMap<String,Set<Integer>>();
        jdbc.query("""
            select a.lesson_id, coalesce(g.classroom_stage,a.stage)
              from accepted_attempts a join game_challenges g on g.id=a.client_attempt_id and g.user_id=a.user_id
              join classroom_rights r on r.work_id=a.assignment_id and r.user_id=a.user_id
              left join classroom_game_replacements current_grant
                on (current_grant.work_id,current_grant.user_id,current_grant.granted_at)
                    =(r.work_id,r.user_id,r.replacement_at)
             where a.assignment_id=? and a.user_id=? and a.receipt_recorded
               and g.issued_at>=coalesce(current_grant.protected_from,r.replacement_at)
               and not exists (select from classroom_game_replacements x
                  where x.work_id=r.work_id and x.user_id=r.user_id and x.granted_at>g.issued_at
                  and (x.stage_scope is null or (x.stage_scope->a.lesson_id) @> jsonb_build_array(coalesce(g.classroom_stage,a.stage))))
            """,r->{fresh.computeIfAbsent(r.getString(1),key->new HashSet<>()).add(r.getInt(2));},work.getId(),uid);
        for(String lesson:work.getLessonIds()) {
            var required=target==null ? scope(work,uid,lesson) : target.getOrDefault(lesson,List.of());
            if (!fresh.getOrDefault(lesson,Set.of()).containsAll(required)) return;
        }
        lifecycle.consumeReplacement(work.getId(),uid);
    }

    public boolean completed(AssignmentResponse work,String uid,String lesson,int stage) {
        List<Integer> done=passed(work.getId(),uid,lesson);
        done.add(stage);
        // A temporary personal scope cannot turn a partial result into a full lesson award.
        return done.containsAll(scope(work,null,lesson));
    }

    @Scheduled(fixedDelayString="${app.classroom.expiry-delay-ms:15000}")
    @Transactional
    public void expireDue() {
        expireDue(null);
    }

    @Transactional
    public void expireDue(String id) {
        settleDue(id,false);
    }

    Set<String> expireBeforeChange(String work) {
        return settleDue(work,true);
    }

    // The partial index contains only device switches which overlapped an upload.
    // Clear the marker and publish in the same transaction, under the same locks
    // used by expiry. A crashed writer leaves no transaction lock behind.
    private Set<String> settleDevices(String id,String recipient,boolean changingWork) {
        var pending=jdbc.queryForList("""
            select r.work_id,r.user_id,w.class_id from classroom_rights r join classroom_work w on r.work_id=w.id
            where r.settle_device and (?::varchar is null or r.work_id=?) and (?::varchar is null or r.user_id=?)
            order by r.work_id,r.user_id limit ? for update of r
            """ + (changingWork ? "" : " skip locked"),id,id,recipient,recipient,id==null?200:Integer.MAX_VALUE);
        var deferred=new HashSet<String>();
        for (var row:pending) {
            String work=(String)row.get("work_id"), uid=(String)row.get("user_id");
            if (!lifecycle.settleDevice((String)row.get("class_id"),work,uid)) deferred.add(uid);
        }
        return deferred;
    }

    private Set<String> settleDue(String id,boolean changingWork) {
        Set<String> deferred=settleDevices(id,null,changingWork);
        var due=jdbc.queryForList("""
            select r.work_id,r.user_id,w.class_id from classroom_rights r join classroom_work w on r.work_id=w.id
            join assignments a on a.id=w.assignment_id
            where (?::varchar is null or r.work_id=?) and r.started_at is not null and r.finished_at is null
            and (a.status='Active' or w.closed_at is not null) and w.canceled_at is null
            and %s<=clock_timestamp()
            order by r.work_id,r.user_id limit ? for update of r
            """.formatted(ClassroomLifecycle.GAME_CUTOFF) + (changingWork ? "" : " skip locked"),id,id,id==null?200:Integer.MAX_VALUE);
        for (var row : due) {
            String work=(String)row.get("work_id"), uid=(String)row.get("user_id");
            if (!submissions.canSettle(work,uid)) {
                deferred.add(uid);
                continue;
            }
            lifecycle.finishGame((String)row.get("class_id"),work,uid,"DEADLINE",true);
        }
        return deferred;
    }
}
