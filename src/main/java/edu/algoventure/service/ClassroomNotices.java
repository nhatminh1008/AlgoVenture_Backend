package edu.algoventure.service;

import edu.algoventure.dto.response.GameNotification;
import edu.algoventure.enums.UserRole;
import edu.algoventure.exception.ApplicationException;
import edu.algoventure.exception.ResourceNotFoundException;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class ClassroomNotices {
    private final JdbcTemplate jdbc;
    private final AuditService audit;
    private static final java.time.format.DateTimeFormatter LOCAL_TIME =
            java.time.format.DateTimeFormatter.ofPattern("HH:mm dd/MM/yyyy").withZone(java.time.ZoneId.of("Asia/Ho_Chi_Minh"));
    // Match only the two historical, point-free templates. Never reinterpret
    // a past numeric grade, including zero, as the latest or highest score.
    private static final String UNSCORED_STAGE = """
        n.kind in ('MAP_COMPLETED','STAGE_COMPLETED') and n.lesson_id is not null
        and n.message=concat(case when n.kind='STAGE_COMPLETED' then 'Hoàn thành ' end,
                             n.lesson_id,' • Chặng ',split_part(n.event_key,':',-1))
        """;
    // A recipient can become an instructor after leaving every class. Keep the old
    // events, but check the current role both when listing and marking an event.
    private static final String VISIBLE = """
        n.user_id=? and (u.role=%d or (u.role=%d and n.kind='MAINTENANCE'))
        and not (%s)
        """.formatted(UserRole.LEARNER.code(),UserRole.INSTRUCTOR.code(),UNSCORED_STAGE);

    public void send(String uid,String cid,String work,String lesson,String key,String kind,String title,String message) {
        jdbc.update("""
            insert into classroom_notices as n(user_id,class_id,work_id,lesson_id,event_key,kind,title,message)
            select id,?,?,?,?,?,?,? from app_users where id=? and role=?
            on conflict(user_id,event_key) do update set message=excluded.message
            where n.kind=excluded.kind and n.work_id is not distinct from excluded.work_id
              and n.lesson_id=excluded.lesson_id and (%s)
            """.formatted(UNSCORED_STAGE),cid,work,lesson,key,kind,title,message,uid,UserRole.LEARNER.code());
    }
    public void broadcast(String title,String message) {
        broadcast(UUID.randomUUID().toString(),title,message);
    }
    private void broadcast(String key,String title,String message) {
        jdbc.update("""
            insert into classroom_notices(user_id,event_key,kind,title,message)
            select id,?,'MAINTENANCE',?,? from app_users where role in (?,?) order by id
            """,key,title,message,UserRole.LEARNER.code(),UserRole.INSTRUCTOR.code());
    }
    public List<GameNotification> list(String uid) {
        return jdbc.query("""
            select n.*,case when w.id is not null then n.title end work_title,
                   concat(case when w.parent_id is not null then 'Đợt bù • ' end, n.title,
                          case when c.id is not null then ' • Lớp '||c.name end) caption
              from classroom_notices n join app_users u on u.id=n.user_id
              left join classroom_work w on w.id=n.work_id left join classrooms c on c.id=n.class_id
             where %s order by n.id desc
            """.formatted(VISIBLE),(r,i)->new GameNotification(r.getString("class_id"),r.getString("work_id"),r.getString("work_title"),
                    r.getString("lesson_id"),r.getString("kind"),null,null,r.getString("caption"),r.getString("id"),
                    r.getTimestamp("read_at")!=null,r.getString("message"),r.getTimestamp("created_at").toInstant().toString()),uid);
    }
    public void read(String uid,long id) {
        // Reading an already read item succeeds without firing a version trigger.
        boolean visible=Boolean.TRUE.equals(jdbc.queryForObject("""
            with target as (
                select n.id from classroom_notices n join app_users u on n.user_id=u.id where n.id=? and %s
            ), marked as (
                update classroom_notices set read_at=clock_timestamp()
                 where id in (select id from target) and read_at is null
            )
            select exists(select from target)
            """.formatted(VISIBLE),Boolean.class,id,uid));
        if(!visible)
            throw new ResourceNotFoundException();
    }

    @Transactional
    public void announce(String actor,Instant starts,Instant ends,String message,UUID eventId) {
        if (starts==null || ends==null)
            throw ApplicationException.validationFailed("Khoảng bảo trì phải ở tương lai.");
        starts=starts.truncatedTo(ChronoUnit.MICROS);
        ends=ends.truncatedTo(ChronoUnit.MICROS);
        String detail=message==null?"":message.strip();
        // Older clients send no id. An explicit id distinguishes a deliberate new
        // announcement from a retry after losing the HTTP response.
        String key=eventId==null ? "schedule:legacy:"+UUID.nameUUIDFromBytes(
                (starts+"\n"+ends+"\n"+detail).getBytes(StandardCharsets.UTF_8)) : "schedule:"+eventId;
        int created=jdbc.update("""
                insert into maintenance_announcements(event_key,starts_at,ends_at,message)
                values (?,?,?,?) on conflict do nothing
                """,key,Timestamp.from(starts),Timestamp.from(ends),detail);
        if (created==0) {
            if (!Boolean.TRUE.equals(jdbc.queryForObject("""
                    select exists(select from maintenance_announcements
                        where event_key=? and starts_at=? and ends_at=? and message=?)
                    """,Boolean.class,key,Timestamp.from(starts),Timestamp.from(ends),detail)))
                throw ApplicationException.resourceConflict("Mã thông báo đã được dùng cho lịch khác.");
            return;
        }
        if (!starts.isAfter(Instant.now()) || !ends.isAfter(starts))
            throw ApplicationException.validationFailed("Khoảng bảo trì phải ở tương lai.");
        broadcast(key,"Lịch bảo trì hệ thống",LOCAL_TIME.format(starts)+" – "+LOCAL_TIME.format(ends)+" (UTC+7). "+detail);
        audit.logConfiguration(actor,"maintenance.schedule","platform",
                List.of("scope=platform","startsAt="+starts,"endsAt="+ends));
    }

    public void maintenance(String name, Instant end) {
        String when = end == null ? " Chưa có giờ mở lại." : " Dự kiến mở lại lúc " + LOCAL_TIME.format(end) + " (UTC+7).";
        broadcast("Bảo trì thuật toán",name+" đang được bảo trì."+when);
    }
}
