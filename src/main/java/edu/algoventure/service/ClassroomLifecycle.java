package edu.algoventure.service;

import edu.algoventure.dto.response.LearnerAssignmentResponse;
import edu.algoventure.enums.GameDifficulty;
import edu.algoventure.exception.ApplicationException;
import edu.algoventure.exception.ResourceNotFoundException;
import java.time.*;
import java.sql.Timestamp;
import java.util.*;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

@Service
@RequiredArgsConstructor
public class ClassroomLifecycle {
    private final JdbcTemplate jdbc;
    private final com.fasterxml.jackson.databind.ObjectMapper json;
    private final ObjectProvider<QuizSessions> sessions;
    private final ClassroomNotices notices;
    private final ClassroomResults results;
    private final ClassroomSubmissionLocks submissions;

    public void requireWritable(String cid) {
        var room=jdbc.queryForMap("select archived_at,locked_at,exported_at from classrooms where id=? for share",cid);
        if(room.get("locked_at")!=null) throw ApplicationException.classroomLocked();
        if(room.get("archived_at")!=null) throw ApplicationException.resourceConflict("Lớp học đã lưu trữ.");
        if(room.get("exported_at")!=null) throw ApplicationException.resourceConflict("Lớp đã xuất bảng điểm cuối.");
    }
    public void requireOpen(String cid,String work,String uid) {
        requireWritable(cid);
        if(!Boolean.TRUE.equals(jdbc.queryForObject("""
            select exists(select from classroom_work w join enrollments e on e.class_id=w.class_id
            where w.id=? and w.class_id=? and e.user_id=? and w.canceled_at is null)
            """,Boolean.class,work,cid,uid))) throw new ResourceNotFoundException();
    }
    public boolean canceled(String work) {
        return jdbc.queryForObject("select exists(select from classroom_work where id=? and canceled_at is not null)",Boolean.class,work);
    }
    public Instant cutoff(String work,String uid,Instant fallback) {
        var dates=jdbc.query("select deadline from classroom_rights where work_id=? and user_id=? and deadline is not null",
                (r,i)->r.getTimestamp(1).toInstant(),work,uid);
        if(dates.isEmpty()) return fallback;
        return fallback==null || dates.getFirst().isAfter(fallback)?dates.getFirst():fallback;
    }
    // Use the shared database clock down to its stored precision. A later outage must
    // not change the timestamp/reason of a quiz whose timer had already expired.
    public Duration pausedTime(String cid,String lesson,Instant start,Instant now,Instant nominalStop) {
        if(!now.isAfter(start)) return Duration.ZERO;
        return jdbc.query("""
            select lower(interval_part),upper(interval_part)
            from (select unnest(range_agg(tstzrange(greatest(started_at,?),least(coalesce(ended_at,?),?),'[)'))) as interval_part
              from classroom_pauses where scope in ('platform',?,?) and started_at<? and (ended_at is null or ended_at>?)) interval_parts
            order by lower(interval_part)
            """,rs -> {
                Duration paused=Duration.ZERO;
                while (rs.next()) {
                    var begin=rs.getTimestamp(1).toInstant();
                    if(nominalStop!=null && !begin.isBefore(nominalStop.plus(paused))) break;
                    paused=paused.plus(Duration.between(begin,rs.getTimestamp(2).toInstant()));
                }
                return paused;
            },Timestamp.from(start),Timestamp.from(now),Timestamp.from(now),
                "class:"+cid,lesson==null?"platform":"lesson:"+lesson,Timestamp.from(now),Timestamp.from(start));
    }
    public boolean hasReplacement(String work,String uid) {
        return jdbc.queryForObject("select exists(select from classroom_rights where work_id=? and user_id=? and replacement)",
                Boolean.class,work,uid);
    }
    public void consumeReplacement(String work,String uid) {
        jdbc.update("update classroom_rights set replacement=false where work_id=? and user_id=?",work,uid);
    }
    public void quizCompleted(String cid,String work,String uid,String title,double score,String reason) {
        String root=jdbc.queryForObject("select coalesce(parent_id,id) from classroom_work where id=?",String.class,work);
        notices.send(uid,cid,work,null,"quiz:"+root,"QUIZ_COMPLETED",title,
                (work.equals(root)?"Đã hoàn thành • ":"Đã hoàn thành • Điểm quiz bù ")+display(score)+"/100");
    }
    public static String display(double score) {
        return java.math.BigDecimal.valueOf(score).setScale(2,java.math.RoundingMode.HALF_UP).stripTrailingZeros().toPlainString();
    }
    public void checkReentry(String cid,String uid) {
        var rows=jdbc.queryForList("select removed,allowed from classroom_departures where class_id=? and user_id=? for update",cid,uid);
        if(rows.isEmpty()) return;
        if(Boolean.TRUE.equals(rows.getFirst().get("removed")))
            throw ApplicationException.resourceConflict("Bạn đã bị loại và không thể tham gia lại lớp này.");
        if(!Boolean.TRUE.equals(rows.getFirst().get("allowed")))
            throw ApplicationException.resourceConflict("Vui lòng trao đổi với giảng viên để được tham gia lại.");
        jdbc.update("delete from classroom_departures where class_id=? and user_id=? and allowed and not removed",cid,uid);
    }
    static final String GAME_CUTOFF = edu.algoventure.domain.ClassroomDeadline.GAME_CUTOFF_SQL;

    // The caller holds the account and classroom locks. Lock the open rows as well so
    // expiry or a device switch cannot change the confirmation while it is applied.
    public void confirmLeave(String cid, String uid, String confirmedWork) {
        sessions.getObject().expireDue(cid,null,uid);
        var dueGames=jdbc.queryForList("""
            select r.work_id,r.settle_device from classroom_rights r join assignments a on a.id=r.work_id
            where a.class_id=? and r.user_id=? and r.started_at is not null
              and (r.settle_device or (r.finished_at is null and %s<=clock_timestamp()))
            order by r.work_id for update of r
            """.formatted(GAME_CUTOFF),cid,uid);
        for (var row : dueGames) {
            String id=(String)row.get("work_id");
            if (Boolean.TRUE.equals(row.get("settle_device"))) {
                // A delayed notification still needs the current enrollment to resolve the score.
                if (!settleDevice(cid,id,uid)) throw ApplicationException.resourceConflict(ClassroomSubmissionLocks.PROCESSING);
            } else finishGame(cid,id,uid,"DEADLINE",true);
        }
        var pending = new TreeSet<>(jdbc.queryForList("""
            select s.quiz_id from quiz_sessions s join quizzes q on q.id=s.quiz_id
            where q.class_id=? and s.user_id=? and s.ended_at is null
            order by s.quiz_id for update of s
            """, String.class, cid, uid));
        pending.addAll(openGames(cid, uid));
        String expected = pending.isEmpty() ? "none" : String.join(",", pending);
        // Clients predating the confirmation header are safe only if there is nothing to submit.
        if (confirmedWork == null && pending.isEmpty()) return;
        if (!expected.equals(confirmedWork)) throw ApplicationException.resourceConflict(
                "Danh sách bài đang làm đã thay đổi. Hãy xem lại các bài sẽ nộp trước khi rời lớp.");
    }

    private List<String> openGames(String cid, String uid) {
        return jdbc.queryForList("""
            select w.id from classroom_work w join classroom_rights r on r.work_id=w.id
            where w.class_id=? and r.user_id=? and w.assignment_id is not null and r.started_at is not null and r.finished_at is null
            order by w.id for update of r
            """, String.class, cid, uid);
    }

    public void leave(String cid,String uid,boolean remove,String reason) {
        String end=remove?"REMOVED":"LEFT_CLASS";
        sessions.getObject().end(cid,null,uid,end,!remove);
        for(String id:openGames(cid,uid)) finishGame(cid,id,uid,end,!remove);
        // Submitting an active attempt above consumes its grant. An unused grant belongs to
        // the original delivery and keeps its deadline if INS allows a voluntary return.
        if (remove) jdbc.update("""
            update classroom_rights r set replacement=false from classroom_work w
            where w.id=r.work_id and w.class_id=? and r.user_id=? and replacement
            """,cid,uid);
        jdbc.update("insert into classroom_departures(class_id,user_id,removed,reason) values (?,?,?,?)",cid,uid,remove,reason);
    }

    // Called with the right locked. The score becomes visible and its notification
    // is persisted atomically once no earlier writer remains.
    boolean settleDevice(String cid,String work,String uid) {
        if (!submissions.canSettle(work,uid)) return false;
        if (jdbc.update("update classroom_rights set settle_device=false where work_id=? and user_id=? and settle_device",
                work,uid)==1) notifyGame(cid,work,uid,null,0,null);
        return true;
    }

    public void finishGame(String cid,String work,String uid,String reason,boolean notify) {
        // Store the effective cutoff before an extension can move it. The expiry
        // sweep may run well after the learner's actual submission deadline.
        int changed=jdbc.update("""
            update classroom_rights r set end_reason=?,replacement=false,
                finished_at=case when ?='DEADLINE' then %s else clock_timestamp() end
            from assignments a
            where r.work_id=? and r.user_id=? and r.finished_at is null and r.started_at is not null and a.id=r.work_id
            """.formatted(GAME_CUTOFF),reason,reason,work,uid);
        if(changed==1 && notify) notifyGame(cid,work,uid,null,0,null);
    }
    public void completedMap(String user,String lesson,int stage,edu.algoventure.dto.response.LessonAttemptScore score) {
        if (score==null) return;
        Integer points=score.timeScore()!=null?score.timeScore():score.score();
        if (points==null || points<0 || points>1000) return;
        notices.send(user,null,null,lesson,"map:"+lesson+":"+stage,"MAP_COMPLETED","Hoàn thành màn chơi",
                lesson+" • Chặng "+stage+" • "+display(points/10.0)+"/100");
    }
    public void notifyGame(String cid,String work,String uid,String lesson,int stage,Double stageScore) {
        var book=results.load(cid,uid);
        var w=ClassroomResults.work(book,work);
        if (w.canceled() || book.students().isEmpty()) return;
        var rows=book.students().getFirst().results();
        var result=rows.stream().filter(r -> work.equals(r.id())).findFirst().orElse(null);
        if (result==null) return;
        String root=w.parentId()==null?work:w.parentId();
        // A receipt may confirm a stage before its numeric score is available.
        // Leave its event key unused until the server actually confirms a mark.
        if (lesson!=null && stageScore!=null) {
            var points=result.best().getOrDefault(lesson,Map.of()).get(stage);
            if (points!=null)
                notices.send(uid,cid,work,lesson,"stage:"+root+":"+lesson+":"+stage,"STAGE_COMPLETED",w.title(),
                        "Hoàn thành "+lesson+" • Chặng "+stage+" • "+display(points)+"/100");
        }
        if (!result.completed() || result.score()==null || result.missingScore()) return;
        // Passing the deadline makes a partial set appear completed in the live report.
        // Only expiry can publish that partial score, after all timely uploads have settled.
        if (lesson!=null && w.stages().entrySet().stream().anyMatch(entry ->
                !result.passed().getOrDefault(entry.getKey(),List.of()).containsAll(entry.getValue()))) return;
        String message="Đã hoàn thành • "+display(result.score())+"/100";
        if (w.parentId()!=null) {
            message="Đã hoàn thành • Điểm phần bù "+display(result.score())+"/100";
            var original=rows.stream().filter(r -> root.equals(r.id())).findFirst().orElse(null);
            if (original!=null && original.score()!=null && !original.missingScore())
                message+=" • Điểm bộ gốc "+display(original.score())+"/100";
        }
        notices.send(uid,cid,work,null,"set:"+root,"SET_COMPLETED",w.title(),message);
    }

    // The learner list can contain dozens of assignments. Share a projection only for this HTTP request.
    private ClassroomResults.Gradebook snapshot(String cid,String uid) {
        if(RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes attr) {
            String key=ClassroomLifecycle.class.getName()+":"+cid+":"+uid;
            if(attr.getRequest().getAttribute(key) instanceof ClassroomResults.Gradebook book) return book;
            var book=results.load(cid,uid);
            attr.getRequest().setAttribute(key,book);
            return book;
        }
        return results.load(cid,uid);
    }
    private Map<String,List<Integer>> personalStages(ClassroomResults.Work work,String user) {
        var custom=jdbc.query("select stage_scope::text from classroom_rights where work_id=? and user_id=? and stage_scope is not null",
                (rs,i)->rs.getString(1),work.id(),user);
        if(custom.isEmpty()) return work.stages();
        try {
            return json.readValue(custom.getFirst(),new com.fasterxml.jackson.core.type.TypeReference<>() {});
        } catch(java.io.IOException invalid) { throw new IllegalStateException(invalid); }
    }

    private void restrictStages(LearnerAssignmentResponse item,ClassroomResults.Work work,String user,
                                ClassroomResults.Gradebook book,ClassroomResults.Result result) {
        var stages=personalStages(work,user);
        if(work.parentId()==null && stages==work.stages()) return;
        var root=work.parentId()==null?work:ClassroomResults.work(book,work.parentId());
        var previous=book.students().stream().flatMap(s->s.results().stream())
            .filter(r->r.id().equals(root.id())).findFirst().map(ClassroomResults.Result::passed).orElse(Map.of());
        var locked=new LinkedHashMap<String,List<Integer>>();
        stages.forEach((lesson,visible)->{
            var blocked=ClassroomGames.lockedStages(root.stages().getOrDefault(lesson,List.of()),visible,
                    result.passed().getOrDefault(lesson,List.of()),previous.getOrDefault(lesson,List.of()));
            if(!blocked.isEmpty()) locked.put(lesson,blocked);
        });
        item.setLockedStages(locked);
        if (!stages.isEmpty() && stages.equals(locked)) item.setCanPlay(false);
        var selected=item.getLessonIds().stream().filter(stages::containsKey).toList();
        item.setLessonIds(selected);
        item.setLessonConfigs(scopedConfigs(selected,item.getLessonConfigs(),stages));
    }

    /** Project a partial delivery without mutating the original rules used for prerequisite checks. */
    public static Map<String,Map<String,Object>> scopedConfigs(List<String> selected,
            Map<String,Map<String,Object>> source,Map<String,List<Integer>> stages) {
        Map<String,Map<String,Object>> configs=new LinkedHashMap<>();
        for(String lesson:selected) {
            var config=new LinkedHashMap<String,Object>();
            if(source!=null && source.get(lesson)!=null) config.putAll(source.get(lesson));
            if(config.get("stages") instanceof List<?> choices) {
                config.put("stages",choices.stream().filter(o->stages.get(lesson)
                        .contains(((Number)((Map<?,?>)o).get("stage")).intValue())).toList());
            } else if(lesson.startsWith("linked-")) {
                config.put("stages",stages.get(lesson).stream()
                        .map(n->Map.of("stage",n,"timeLimitSeconds",config.getOrDefault("timeLimitSeconds",300))).toList());
            }
            // Older clients read the first level and clock directly from the lesson.
            if(config.get("stages") instanceof List<?> choices && !choices.isEmpty() && config.get("input")==null) {
                var first=(Map<?,?>)choices.getFirst();
                int stage=((Number)first.get("stage")).intValue();
                config.put("difficulty",GameDifficulty.values()[stage-1].value());
                config.put("timeLimitSeconds",Objects.requireNonNullElse(first.get("timeLimitSeconds"),300));
            }
            configs.put(lesson,config);
        }
        return configs;
    }

    public LearnerAssignmentResponse decorate(LearnerAssignmentResponse item,String uid) {
        var book=snapshot(item.getClassroomId(),uid);
        var work=ClassroomResults.work(book,item.getId());
        var row=book.students().stream().flatMap(s->s.results().stream()).filter(r->r.id().equals(work.id()))
                .findFirst().orElseThrow(ResourceNotFoundException::new);
        item.setStatus(work.status());
        if(work.parentId()!=null) {
            item.setParentId(work.parentId());
            item.setParentTitle(ClassroomResults.work(book,work.parentId()).title());
        }
        if(work.quiz()) item.setQuizAttemptId(row.quizAttemptId());
        item.setCompleted(row.completed());
        item.setScore(row.score());
        item.setCanPlay(row.canPlay());
        item.setSubmitOnLeave(row.submitOnLeave());
        item.setReason(row.reason());
        item.setQuizOutcome(row.quizOutcome());
        item.setIncidentStatus(row.incidentStatus());
        item.setMissingScore(row.missingScore());
        item.setPreciseDeadline(row.preciseDeadline());
        if (work.quiz() && !row.canPlay() && row.completed() && !row.submitOnLeave()) {
            item.setQuizStarted(false);
            item.setQuizExpiresAt(null);
        }
        if(row.dueAt()!=null) item.setDueAt(row.dueAt().toString());
        if(!work.quiz()) {
            item.setMaxAttempts(null);
            item.setAllowRetake(true);
            item.setAssignedStages(work.stages());
            restrictStages(item,work,uid,book,row);
            item.setLinkedLevels(row.passed());
            item.setStageScores(work.canceled()?Map.of():row.best());
            item.setCompletedLessonIds(work.stages().entrySet().stream()
                    .filter(s->row.passed().getOrDefault(s.getKey(),List.of()).containsAll(s.getValue()))
                    .map(Map.Entry::getKey).toList());
        }
        return item;
    }
}
