package edu.algoventure.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import edu.algoventure.domain.ClassroomDeadline;
import edu.algoventure.dto.request.DeliverQuizTemplateRequest;
import edu.algoventure.enums.AssignmentStatus;
import edu.algoventure.enums.QuizStatus;
import edu.algoventure.exception.ApplicationException;
import edu.algoventure.exception.ResourceNotFoundException;
import edu.algoventure.model.*;
import edu.algoventure.repository.*;
import edu.algoventure.service.ClassroomResults.*;
import jakarta.persistence.EntityManager;
import java.sql.Timestamp;
import java.time.*;
import java.util.*;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.annotation.Isolation;

@Service
@RequiredArgsConstructor
@Transactional
public class ClassroomOperations {
    private final ClassroomRepository rooms;
    private final EnrollmentRepository enrollments;
    private final AssignmentRepository assignments;
    private final QuizRepository quizzes;
    private final AccountRepository accounts;
    private final QuizService quizService;
    private final ClassroomLifecycle lifecycle;
    private final ClassroomGames games;
    private final ClassroomSubmissionLocks submissions;
    private final QuizSessions sessions;
    private final ClassroomResults results;
    private final ClassroomRecovery recovery;
    private final ClassroomNotices notices;
    private final AuditService audit;
    private final JdbcTemplate jdbc;
    private final GameDatabaseClock clock;
    private final EntityManager em;
    private final ObjectMapper json;

    public record Change(List<String> recipientUserIds,LocalDate due,LocalTime dueTime,String reason,
                         String quizTemplateId,Map<String,List<Integer>> stages,String status) {}
    public record Departure(String userId,String name,String email,String reason,Instant leftAt,boolean removed,boolean allowed) {}

    private String encode(Object data) {
        try {return json.writeValueAsString(data);}
        catch(java.io.IOException e) {throw new IllegalStateException(e);}
    }
    private static String reason(String value) {
        if (value==null || value.isBlank() || value.strip().length()>1000)
            throw ApplicationException.validationFailed("Hãy nhập lý do từ 1 đến 1.000 ký tự.");
        return value.strip();
    }
    private Classroom owned(String owner,String cid,boolean write) {
        return (write ? rooms.lockForUpdate(cid) : rooms.findById(cid)).filter(r->owner.equals(r.getInstructorId()))
                .orElseThrow(ResourceNotFoundException::new);
    }
    private Classroom roomForWork(String owner,String id) {
        var cid=jdbc.query("select class_id from classroom_work where id=?",(r,i)->r.getString(1),id)
                .stream().findFirst().orElseThrow(ResourceNotFoundException::new);
        var room=owned(owner,cid,true);
        if(room.getLockedAt()!=null) throw ApplicationException.classroomLocked();
        if(room.getArchivedAt()!=null) throw ApplicationException.resourceConflict("Lớp học đã lưu trữ.");
        return room;
    }
    public record Member(String id, String classId, String userId, String name, String email, boolean unavailable) {}
    public record Roster(String classId, OffsetDateTime lockedAt, OffsetDateTime archivedAt, OffsetDateTime exportedAt,
                         List<Member> students, List<Departure> departures) {}

    // A single PostgreSQL snapshot prevents the same student appearing on both sides of a leave.
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Roster roster(String owner, String cid) {
        var room = owned(owner, cid, false);
        var members = enrollments.findRoster(List.of(cid)).stream()
            .map(r -> new Member(r.id(), cid, r.userId(), r.name(), r.email(), !r.status().allowsAuthentication()))
            .sorted(Comparator.comparing(Member::name).thenComparing(Member::id)).toList();
        return new Roster(cid, room.getLockedAt(), room.getArchivedAt(), room.getExportedAt(), members, departures(cid));
    }

    public List<Departure> departures(String owner,String cid) {
        owned(owner,cid,false);
        return departures(cid);
    }

    private List<Departure> departures(String cid) {
        return jdbc.query("""
            select u.id,u.name,u.email,d.reason,d.left_at,d.removed,d.allowed
              from classroom_departures d join app_users u on u.id=d.user_id
             where d.class_id=? order by d.left_at desc
            """,(r,i)->new Departure(r.getString(1),r.getString(2),r.getString(3),r.getString(4),
                    r.getTimestamp(5).toInstant(),r.getBoolean(6),r.getBoolean(7)),cid);
    }
    public void member(String owner,String cid,String uid,boolean remove,String note) {
        accounts.lockById(uid).orElseThrow(ResourceNotFoundException::new);
        var room=owned(owner,cid,true);
        if(room.getLockedAt()!=null) throw ApplicationException.classroomLocked();
        if(room.getArchivedAt()!=null) throw ApplicationException.resourceConflict("Lớp học đã lưu trữ.");
        if(!remove) {
            if(jdbc.update("update classroom_departures set allowed=true where class_id=? and user_id=? and not removed",cid,uid)!=1)
                throw ApplicationException.resourceConflict("Chỉ có thể cho phép người tự rời tham gia lại.");
            audit.logAccountChange(owner,"classroom.allow_return",uid,List.of("class="+cid));
            return;
        }
        String why=reason(note);
        if(!jdbc.queryForObject("""
                select exists(select from enrollments e join app_users u on u.id=e.user_id
                             where e.class_id=? and e.user_id=? and u.role=?)
                """,Boolean.class,cid,uid,edu.algoventure.enums.UserRole.LEARNER.code()))
            throw ApplicationException.resourceConflict("Sinh viên không còn trong lớp.");
        lifecycle.leave(cid,uid,true,why);
        jdbc.update("delete from enrollments where class_id=? and user_id=?",cid,uid);
        audit.logAccountChange(owner,"classroom.remove",uid,List.of("class="+cid,"reason="+why));
    }

    public void restore(String owner,String cid) {
        var room=owned(owner,cid,true);
        if(room.getLockedAt()!=null) throw ApplicationException.classroomLocked();
        if(room.getArchivedAt()==null) return;
        if(jdbc.queryForObject("select exists(select from classrooms where instructor_id=? and name_key=? and archived_at is null)",
                Boolean.class,owner,room.getNameKey())) throw ApplicationException.resourceConflict("Đã có lớp trùng tên.");
        room.reopen();
        rooms.flush();
        audit.log(owner,"classroom.restore");
    }

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public Gradebook gradebook(String owner,String cid) {
        owned(owner,cid,false);
        var book=results.load(cid,null);
        if (!book.canExport() || !submissions.hasPendingWrites(cid)) return book;
        String reason=ClassroomSubmissionLocks.PROCESSING;
        return new Gradebook(cid,book.exportedAt(),book.students(),book.works(),false,reason,
                book.quizAverage(),book.practiceAverage(),List.of(reason));
    }
    public void requireSettled(String cid) {
        sessions.expireDue(cid,null);
        Gradebook book=results.load(cid,null);
        if(jdbc.queryForObject("select locked_at is not null from classrooms where id=?",Boolean.class,cid))
            throw ApplicationException.classroomLocked();
        if(!book.archiveBlockers().isEmpty())
            throw ApplicationException.resourceConflict("Cần hoàn tất các đợt sau trước khi lưu trữ hoặc xuất điểm.\n"
                    + String.join("\n", book.archiveBlockers()));
        submissions.requireSettledClass(cid);
    }
    public void restoreWork(String owner,String id) {
        var room=roomForWork(owner,id);
        Work w=ClassroomResults.work(results.load(room.getId(),null),id);
        if(!w.status().equals("Closed")) throw ApplicationException.resourceConflict("Chỉ khôi phục bài đã đóng.");
        jdbc.update("update "+(w.quiz()?"quizzes":"assignments")+" set archived_at=null where id=?",id);
        audit.log(owner,"work.restore");
    }

    public void finish(String owner,String id,String message,boolean cancel) {
        String why=reason(message);
        var room=roomForWork(owner,id);
        String cid=room.getId();
        if(!cancel) sessions.expireDue(cid,id);
        Gradebook book=results.load(cid,null);
        Work work=ClassroomResults.work(book,id);
        if(work.canceled() || !cancel && "Closed".equals(work.status())) return;
        if(!cancel && !work.canClose()) throw ApplicationException.resourceConflict(
                work.blocker()==null?"Không thể đóng đợt này.":work.blocker());
        if (cancel && !work.quiz() && work.parentId()!=null)
            results.requireIndependentCancellation(book,work);
        if(cancel && work.parentId()==null) {
            for(Work child:book.works()) if(id.equals(child.parentId()) && !child.canceled())
                finishOne(cid,child,why,true,false);
        }
        finishOne(cid,work,why,cancel,true);
        audit.logConfiguration(owner,cancel?"work.cancel":"work.close",id,List.of("reason="+why.substring(0,Math.min(175,why.length()))));
    }

    private void finishOne(String cid,Work work,String why,boolean cancel,boolean notify) {
        String id=work.id();
        // Time may have crossed the cutoff between expireDue and the eligibility snapshot.
        if(work.quiz()) sessions.end(cid,id,null,cancel?"CANCELED":"CLOSED",!cancel);
        // Stop new starts, but let a pre-deadline upload settle before publishing the
        // recipient's set score. The expiry worker also picks up a rejected/rolled back upload.
        Set<String> deferred = cancel || work.quiz() ? Set.of() : games.expireBeforeChange(id);
        jdbc.update(cancel
            ?"update classroom_work set canceled_at=clock_timestamp(),cancel_reason=? where id=?"
            :"update classroom_work set closed_at=clock_timestamp(),close_reason=? where id=?",why,id);
        if(work.quiz()) {
            var quiz=quizzes.findById(id).orElseThrow(ResourceNotFoundException::new);
            if(cancel) quiz.setAnswersPublished(false);
            quiz.close();
        } else assignments.findById(id).orElseThrow(ResourceNotFoundException::new).close();
        em.flush();
        jdbc.update("""
            update classroom_rights set replacement=false,finished_at=coalesce(finished_at,clock_timestamp()),
            end_reason=coalesce(end_reason,?) where work_id=? and not (user_id=any(?))
            """,cancel?"CANCELED":"CLOSED",id,deferred.toArray(String[]::new));
        String event=cancel?"WORK_CANCELED":"WORK_CLOSED";
        for(String uid:work.recipientUserIds()) {
            if(!cancel) jdbc.update("""
                insert into classroom_rights(work_id,user_id,end_reason,finished_at)
                select w.id,d.user_id,
                       case when greatest(r.deadline,cast(? as timestamptz))<=w.closed_at
                            then 'NOT_STARTED' else 'CLOSED_WHILE_AWAY' end, w.closed_at
                from classroom_work w join classroom_departures d on d.class_id=w.class_id
                left join classroom_rights r on r.work_id=w.id and r.user_id=d.user_id
                where w.id=? and d.user_id=? and not d.removed and r.started_at is null
                  and not exists(select 1 from quiz_recorded_attempts where quiz_id=w.id and user_id=d.user_id)
                  and not exists(select 1 from classroom_game_replacements g
                      where g.work_id=w.id and g.user_id=d.user_id and g.granted_at=r.replacement_at
                        and g.prior_submission_at is not null)
                on conflict(work_id,user_id) do update set end_reason=excluded.end_reason
                    where classroom_rights.started_at is null
                """,work.dueAt()==null ? null : Timestamp.from(work.dueAt()),id,uid);
            if(notify) notices.send(uid,cid,id,null,event+":"+id,event,work.title(),(cancel?"Đã hủy • ":"Đã đóng • ")+why);
        }
    }

    public void change(String owner,String id,String action,Change request) {
        String cid=roomForWork(owner,id).getId();
        lifecycle.requireWritable(cid);
        sessions.expireDue(cid,id);
        var deferred=games.expireBeforeChange(id);
        Gradebook book=results.load(cid,null);
        Work w=ClassroomResults.work(book,id);
        Set<String> selected=new LinkedHashSet<>(request.recipientUserIds()==null?List.of():request.recipientUserIds());
        var members=enrollments.findRoster(List.of(cid)).stream().map(EnrollmentRepository.RosterEntry::userId)
                .collect(java.util.stream.Collectors.toSet());
        if(!action.equals("incident") && !selected.isEmpty() && jdbc.queryForObject("""
                select exists (select from enrollments e join app_users u on e.user_id=u.id
                where e.class_id=? and u.status<>0 and e.user_id in (select jsonb_array_elements_text(?::jsonb)))
                """,Boolean.class,cid,encode(selected)))
            throw ApplicationException.validationFailed("Có tài khoản không còn hoạt động.");
        if (!members.containsAll(selected)) throw ApplicationException.validationFailed("Hãy chọn người hiện còn trong lớp.");
        Instant due=ClassroomDeadline.cutoff(request.due(),request.dueTime());
        Instant now=clock.now();
        if((due==null && request.dueTime()!=null) || due!=null && !now.isBefore(due))
            throw ApplicationException.validationFailed("Hạn mới phải ở tương lai.");
        boolean all=selected.isEmpty() && action.equals("extend");
        if(all) {selected.addAll(w.recipientUserIds());selected.retainAll(members);}
        if (!deferred.isEmpty() && (all || !Collections.disjoint(deferred,selected)))
            throw ApplicationException.resourceConflict("Đang chốt lượt làm. Vui lòng thử lại sau khi có kết quả.");
        if(selected.isEmpty()) throw ApplicationException.validationFailed("Chọn sinh viên.");
        if(!action.equals("recipients") && !w.recipientUserIds().containsAll(selected))
            throw ApplicationException.validationFailed("Sinh viên chưa được giao bài gốc.");
        if(action.equals("incident")) {
            String scope=scope(w,request);
            if ("CONFIRMED".equals(request.status())) games.validateRecoveryScope(w,selected,scope,book);
            recovery.decide(owner,book,w,selected,request.status(),reason(request.reason()),scope);
            return;
        }
        if(action.equals("replacement") || action.equals("makeup")) {
            String scope=scope(w,request);
            recovery.requireConfirmed(book,w,selected,scope);
            games.validateRecoveryScope(w,selected,scope,book);
        }
        if(action.equals("makeup")) {
            if(!"Closed".equals(w.status()) || w.parentId()!=null || due==null)
                throw ApplicationException.resourceConflict("Chỉ bù bài gốc đã đóng và phải chọn hạn mới.");
            reason(request.reason());
            if(book.works().stream().anyMatch(c->id.equals(c.parentId()) && c.open() && !Collections.disjoint(c.recipientUserIds(),selected)))
                throw ApplicationException.resourceConflict("Đã có đợt bù đang mở cho sinh viên này.");
            makeup(owner,cid,w,request,selected);
            recovery.granted(w,selected);
            return;
        }
        if(!w.open()) throw ApplicationException.resourceConflict("Đợt đã kết thúc.");
        boolean replacement=action.equals("replacement");
        if(replacement) reason(request.reason());
        if(action.equals("extend") && due==null) throw ApplicationException.validationFailed("Chọn hạn mới.");
        if(action.equals("recipients")) {
            if(w.parentId()!=null)
                throw ApplicationException.resourceConflict("Đợt bù chỉ dành cho sinh viên đã được xác nhận ở bài gốc.");
            if(!Collections.disjoint(w.recipientUserIds(),selected)) throw ApplicationException.resourceConflict("Trùng người nhận.");
            if(w.quiz()) {
                var quiz=quizzes.findById(id).orElseThrow(ResourceNotFoundException::new);
                if(!quiz.isRecipientScoped()) throw ApplicationException.resourceConflict("Đợt cũ dùng danh sách lớp.");
                quiz.addRecipients(selected);
            } else assignments.findById(id).orElseThrow(ResourceNotFoundException::new).getRecipientUserIds().addAll(selected);
            em.flush();
        }
        if (all && w.dueAt()!=null && !due.isAfter(w.dueAt()))
            throw ApplicationException.validationFailed("Chỉ được kéo dài hạn chung.");
        if (action.equals("extend")) {
            if (w.parentId()!=null && !w.quiz()) games.validateRecoveryScope(w,selected,null,book);
            retireExpiredReplacements(w, all, selected, now);
        }
        for(String uid:selected) {
            Instant previous=lifecycle.cutoff(id,uid,w.dueAt());
            if(due==null && (previous==null || !now.isBefore(previous)))
                throw ApplicationException.validationFailed("Cần đặt hạn mới cho người đã hết hạn.");
            if(due!=null && previous!=null && !due.isAfter(previous)) {
                if(all) continue;
                if(!due.equals(previous) || action.equals("extend"))
                    throw ApplicationException.validationFailed("Không được rút ngắn hạn cá nhân.");
            }
            if(replacement) {
                if(w.quiz() && lifecycle.hasReplacement(id,uid) && previous!=null && now.isBefore(previous))
                    throw ApplicationException.resourceConflict("Đã có lượt thay thế.");
                if (w.quiz()) {
                    sessions.end(cid,id,uid,"REPLACED",false);
                    jdbc.update("""
                        insert into classroom_rights(work_id,user_id,replacement,replacement_at,replacement_reason)
                        values(?,?,true,clock_timestamp(),?) on conflict(work_id,user_id) do update set
                        replacement=true,replacement_at=excluded.replacement_at,replacement_reason=excluded.replacement_reason,
                        stage_scope=null,device_id=null,started_at=null,finished_at=null,end_reason=null
                        """,id,uid,request.reason());
                } else {
                    games.replace(id,uid,request.reason(),scope(w,request),previous!=null && now.isBefore(previous),book);
                }
            }
            if(due!=null) jdbc.update("""
                insert into classroom_rights(work_id,user_id,deadline,precise_deadline) values (?,?,?,?)
                on conflict(work_id,user_id) do update
                set deadline=excluded.deadline,precise_deadline=excluded.precise_deadline
                where classroom_rights.deadline is null or excluded.deadline>classroom_rights.deadline
                """,id,uid,Timestamp.from(due),request.dueTime()!=null);
        }
        if(replacement) recovery.granted(w,selected);
        if(all) jdbc.update("update "+(w.quiz()?"quizzes":"assignments")+" set due=?,due_time=? where id=?",request.due(),request.dueTime(),id);
        audit.logConfiguration(owner,"work."+action,id,List.of("count="+selected.size()));
    }

    // Evaluate the OLD effective deadline before changing any due date. A blanket
    // extension also affects an absent recipient who may return to the class later.
    private void retireExpiredReplacements(Work work,boolean all,Set<String> selected,Instant now) {
        jdbc.update("""
            with expired as (
                select r.work_id,r.user_id,g.prior_submission_at,g.prior_end_reason,
                       exists(select from quiz_sessions s where s.quiz_id=r.work_id and s.user_id=r.user_id
                              and s.end_reason='REPLACED') as stopped_quiz
                from classroom_rights r
                left join classroom_game_replacements g on (g.work_id,g.user_id,g.granted_at)
                    =(r.work_id,r.user_id,r.replacement_at)
                where r.work_id=? and r.replacement and (? or r.user_id=any(?))
                  and greatest(r.deadline,cast(? as timestamptz))<=?
                  and not exists(select from quiz_sessions s where s.quiz_id=r.work_id and s.user_id=r.user_id
                                 and s.ended_at is null)
            )
            update classroom_rights r set replacement=false,
                   finished_at=coalesce(r.finished_at,x.prior_submission_at),
                   end_reason=coalesce(r.end_reason,
                       case when x.prior_submission_at is not null then coalesce(x.prior_end_reason,'DEADLINE')
                            when x.stopped_quiz then 'NOT_STARTED' end),
                   stage_scope=case when x.prior_submission_at is not null then r.stage_scope end
            from expired x where r.work_id=x.work_id and r.user_id=x.user_id
            """,work.id(),all,selected.toArray(String[]::new),
            work.dueAt()==null?null:Timestamp.from(work.dueAt()),Timestamp.from(now));
    }

    private String scope(Work w,Change req) {
        if(req.stages()==null || req.stages().isEmpty()) return null;
        if(w.quiz()) throw ApplicationException.validationFailed("Quiz không có chặng.");
        req.stages().forEach((lesson,levels)->{
            if(levels==null || levels.isEmpty() || levels.stream().anyMatch(Objects::isNull)
                    || !w.stages().getOrDefault(lesson,List.of()).containsAll(levels)
                    || new HashSet<>(levels).size()!=levels.size())
                throw ApplicationException.validationFailed("Chặng phải thuộc bài gốc và không trùng.");
        });
        var chosen=new TreeMap<String,List<Integer>>();
        req.stages().forEach((lesson,levels)->chosen.put(lesson,levels.stream().sorted().toList()));
        return encode(chosen);
    }

    private void makeup(String owner,String cid,Work w,Change req,Set<String> ids) {
        String child=UUID.randomUUID().toString();
        if(w.quiz()) {
            Quiz source=quizzes.findById(w.id()).orElseThrow(ResourceNotFoundException::new);
            if(req.quizTemplateId()!=null && !req.quizTemplateId().isBlank()) {
                var response=quizService.deliverTemplate(owner,cid,new DeliverQuizTemplateRequest(UUID.randomUUID(),
                        req.quizTemplateId(),req.due(),req.dueTime(),List.copyOf(ids),source.getDurationMinutes()));
                child=response.getId();
                if(source.isEverPublished() && (req.quizTemplateId().equals(source.getQuizTemplateId())
                        || recovery.samePaper(source.getQuestions(),response.getQuestions())))
                    throw ApplicationException.validationFailed("Đề đã công bố đáp án, hãy chọn đề bù khác.");
            } else {
                if(source.isEverPublished()) throw ApplicationException.validationFailed("Hãy chọn đề khác tương đương.");
                String title=source.getTitle();
                String suffix=" (bù)";
                if(title.length()+suffix.length()<=100) title+=suffix;
                Quiz copy=new Quiz(child,cid,title,source.getDescription(),QuizStatus.PUBLISHED,req.due(),source.getQuestions());
                copy.configureDeadline(req.dueTime());
                copy.configureDuration(source.getDurationMinutes());
                copy.setPublicationRecipients(ids,UUID.randomUUID(),encode(ids));
                quizzes.saveAndFlush(copy);
            }
        } else {
            Assignment source=assignments.findById(w.id()).orElseThrow(ResourceNotFoundException::new);
            Assignment copy=new Assignment(child,cid,source.getAssignmentTemplate(),AssignmentStatus.ACTIVE,req.due(),ids,UUID.randomUUID());
            copy.snapshotLessonConfigs(source.getLessonConfigs());
            copy.configureDeadline(req.dueTime());
            assignments.saveAndFlush(copy);
        }
        jdbc.update("update classroom_work set parent_id=?,stage_scope=?::jsonb,makeup_reason=? where id=?",
                w.id(),scope(w,req),reason(req.reason()),child);
        audit.logConfiguration(owner,"work.makeup",child,List.of("parent="+w.id()));
    }

    public void export(String owner,String cid) {
        Classroom room=owned(owner,cid,true);
        if(room.getExportedAt()!=null || Boolean.TRUE.equals(jdbc.queryForObject(
                "select exists(select from classroom_exports where class_id=?)",Boolean.class,cid))) return;
        requireSettled(cid);
        var book=results.load(cid,null);
        if(!book.canExport()) throw ApplicationException.resourceConflict(book.blocker());
        var bytes=GradebookCsv.bytes(book);
        var at=Timestamp.from(clock.now());
        jdbc.update("insert into classroom_exports(class_id,created_at,contents) values(?,?,?)",cid,at,bytes);
        jdbc.update("update classrooms set exported_at=? where id=?",at,cid);
        audit.logConfiguration(owner,"classroom.export",cid,List.of("count="+book.students().size()));
    }

    public byte[] download(String owner,String cid) {
        owned(owner,cid,false);
        return jdbc.query("select contents from classroom_exports where class_id=?",(r,i)->r.getBytes(1),cid)
                .stream().findFirst().orElseThrow(ResourceNotFoundException::new);
    }
}
