package edu.algoventure.service;

import edu.algoventure.exception.ApplicationException;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * PostgreSQL transaction locks cover all application instances and disappear on rollback.
 * Multiple uploads can arrive concurrently. A finalizer already holds the classroom or
 * recipient row, so it must try the exclusive lock without waiting for a writer.
 */
@Component
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
public class ClassroomSubmissionLocks {
    private final JdbcTemplate jdbc;
    static final String PROCESSING = "Hệ thống đang xử lý bài nộp của lớp. Vui lòng thử lại sau khi cập nhật điểm.";

    void register(String work, String email) {
        jdbc.query("""
            select pg_advisory_xact_lock_shared(hashtextextended('av:gradebook:' || a.class_id,0)),
                   pg_advisory_xact_lock_shared(hashtextextended('av:assignment:' || a.id,0)),
                   pg_advisory_xact_lock_shared(hashtextextended('av:game:' || a.id || ':' || u.id,0))
              from assignments a join assignment_recipients r on r.assignment_id=a.id
              join app_users u on u.id=r.user_id
             where a.id=? and u.email=?
            """, rs -> { }, work, email);
    }

    private boolean tryFinish(String key) {
        return Boolean.TRUE.equals(jdbc.queryForObject(
                "select pg_try_advisory_xact_lock(hashtextextended(?,0))", Boolean.class, key));
    }

    boolean canSettle(String work, String uid) {
        return tryFinish("av:game:" + work + ":" + uid);
    }

    // Display hint only, queried for otherwise exportable classes. A read must not take
    // an exclusive lock and prevent the instructor's concurrent export. PostgreSQL
    // exposes a bigint advisory key as its high and low 32 bits, with objsubid = 1.
    boolean hasPendingWrites(String cid) {
        return Boolean.TRUE.equals(jdbc.queryForObject("""
            select exists(select from pg_locks
             where locktype='advisory' and granted and mode='ShareLock' and objsubid=1
               and database=(select oid from pg_database where datname=current_database())
               and pid<>pg_backend_pid()
               and ((classid::bigint << 32) | objid::bigint)=hashtextextended(?,0))
            """,Boolean.class,"av:gradebook:" + cid));
    }

    void requireSettledClass(String cid) {
        if (!tryFinish("av:gradebook:" + cid)) throw ApplicationException.resourceConflict(PROCESSING);
    }

    public void requireSettledAssignment(String id) {
        if (!tryFinish("av:assignment:" + id))
            throw ApplicationException.resourceConflict("Bài giao còn lượt đang xử lý. Vui lòng thử lại sau khi cập nhật điểm.");
    }
}
