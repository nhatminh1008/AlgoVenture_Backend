package edu.algoventure.service;

import edu.algoventure.dto.request.UpdateAlgorithmRequest;
import edu.algoventure.enums.AlgorithmStatus;
import edu.algoventure.exception.ApplicationException;
import edu.algoventure.exception.ResourceNotFoundException;
import edu.algoventure.model.Algorithm;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

/** The delivered rules stay fixed. The running lesson may have a newer, compatible implementation. */
@Service
@RequiredArgsConstructor
public class ClassroomScenes {
    private final JdbcTemplate jdbc;
    private final ClassroomNotices notices;

    public void configure(Algorithm lesson, UpdateAlgorithmRequest change, List<String> changes) {
        int current = lesson.getSceneVersion();
        int next = Objects.requireNonNullElse(change.getSceneVersion(), current);
        boolean compatible = !Boolean.FALSE.equals(change.getCompatibleWithPrevious());
        boolean wasPaused = lesson.getStatus() == AlgorithmStatus.DRAFT;
        boolean paused = change.getStatus() == AlgorithmStatus.DRAFT;
        Instant end = paused ? change.getMaintenanceEstimatedEndAt() : null;
        if (end != null) end = end.truncatedTo(ChronoUnit.MICROS);
        boolean endChanged = !Objects.equals(end, lesson.getMaintenanceEstimatedEndAt());
        if (endChanged && end != null && !end.isAfter(Instant.now()))
            throw ApplicationException.validationFailed("Giờ dự kiến mở lại phải ở tương lai.");
        if (next < current || (next != current && !wasPaused) || (!compatible && next == current))
            throw ApplicationException.resourceConflict("Chỉ tăng phiên bản sau khi bắt đầu bảo trì. Hãy kiểm tra lại phiên bản hiện tại.");
        if (next != current) {
            changes.add("sceneVersion=" + current + ">" + next);
            changes.add("compatibleWithPrevious=" + compatible);
            if (!compatible) flagInterrupted(lesson.getId(), lesson.getMinimumSceneVersion(), current, next);
        }
        if (endChanged) changes.add("maintenanceEstimatedEndAt=" + (end == null ? "none" : end));
        if (paused && (!wasPaused || endChanged)) notices.maintenance(lesson.getName(), end);
        lesson.updateScene(next, compatible, end);
    }

    // Use the installation's supported version, not the version advertised by the server.
    // Unversioned apps and pre-migration boards are version 1.
    public int require(String lesson, Integer issuedVersion, boolean writing) {
        String sql = "select status, scene_version, minimum_scene_version from algorithms where id=?"
                + (writing ? " for share" : "");
        return jdbc.query(sql, rows -> {
            if (!rows.next() || "Retired".equals(rows.getString(1))) throw new ResourceNotFoundException();
            if (!"Published".equals(rows.getString(1))) throw ApplicationException.algorithmMaintenance();
            int floor = rows.getInt(3);
            if (issuedVersion != null && issuedVersion < floor) throw ApplicationException.sceneChanged();
            if (issuedVersion == null && floor > 1 && clientVersion() < floor)
                throw ApplicationException.sceneUpdateRequired();
            return rows.getInt(2);
        }, lesson);
    }

    private int clientVersion() {
        if (RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes attributes) {
            String value = attributes.getRequest().getHeader("X-Classroom-Scene-Version");
            if (value != null) {
                try { return Integer.parseInt(value); }
                catch (NumberFormatException invalid) { throw ApplicationException.validationFailed("Phiên bản màn chơi không hợp lệ."); }
            }
        }
        return 1;
    }

    // Only the last board of each assigned stage is eligible. Exclude completed, abandoned,
    // expired and superseded boards. Preserve the teacher's open decisions and all evidence.
    private void flagInterrupted(String lesson, int minimum, int previous, int next) {
        jdbc.update("""
            with latest as (
                select distinct on (g.assignment_id,g.user_id,g.classroom_stage)
                    g.id,g.assignment_id,g.user_id,g.classroom_stage,g.issued_at,g.time_limit_seconds,
                    w.class_id,p.started_at stopped_at,g.scene_version,
                    greatest(r.deadline,(a.due + coalesce(a.due_time,time '00:00')
                        + case when a.due_time is null then interval '1 day' else interval '0' end)
                        at time zone 'Asia/Ho_Chi_Minh') cutoff
                from game_challenges g
                join assignments a on a.id=g.assignment_id
                join classroom_work w on w.id=a.id
                join classrooms c on c.id=w.class_id
                join classroom_pauses p on p.scope='lesson:'||g.lesson_id and p.ended_at is null
                join classroom_rights r on r.work_id=a.id and r.user_id=g.user_id
                join assignment_recipients ar on ar.assignment_id=a.id and ar.user_id=g.user_id
                join enrollments e on e.class_id=w.class_id and e.user_id=g.user_id
                where g.lesson_id=? and g.assignment_id is not null and w.canceled_at is null
                  and a.status='Active' and c.exported_at is null and c.archived_at is null
                  and r.finished_at is null and g.classroom_stage is not null
                  and %s
                order by g.assignment_id,g.user_id,g.classroom_stage,g.issued_at desc,g.id desc
            ), interrupted as (
                select b.* from latest b
                where b.scene_version between ? and ? and b.stopped_at < b.cutoff
                  and not exists(select from accepted_attempts x where x.user_id=b.user_id and x.client_attempt_id=b.id and x.receipt_recorded)
                  and not exists(select from learning_attempts l where l.user_id=b.user_id and l.client_attempt_id=b.id
                      and lower(l.status) in ('abandoned','timed_out'))
                  and b.stopped_at < b.issued_at + b.time_limit_seconds * interval '1 second'
                    + coalesce((select sum(upper(t)-lower(t)) from (
                        select unnest(range_agg(tstzrange(greatest(started_at,b.issued_at),
                            least(ended_at,b.stopped_at),'[)'))) t
                        from classroom_pauses where scope in ('platform','class:'||b.class_id,'lesson:'||?)
                        and started_at < b.stopped_at and (ended_at is null or ended_at > b.issued_at)
                    ) pauses), interval '0')
            )
            insert into classroom_incidents as i(work_id,user_id,status,reason,stage_scope)
            select assignment_id,user_id,'VERIFYING',?,jsonb_build_object(?::text,jsonb_agg(classroom_stage order by classroom_stage))
              from interrupted group by assignment_id,user_id
            on conflict(work_id,user_id) do update set
                status=case when i.status='CONFIRMED' then i.status else 'VERIFYING' end,
                reason=case when i.status='RESOLVED' then excluded.reason else i.reason end,
                stage_scope=case i.status
                    when 'CONFIRMED' then i.stage_scope
                    when 'VERIFYING' then classroom_pending_stages(i.stage_scope,excluded.stage_scope,null)
                    else excluded.stage_scope end,
                pending_scene_scope=case when i.status='CONFIRMED'
                    then classroom_pending_stages(i.pending_scene_scope,excluded.stage_scope,i.stage_scope) end,
                changed_at=clock_timestamp()
            where i.status<>'FINAL_LOSS'
            """.formatted(ClassroomGames.CURRENT_BOARD), lesson, minimum, previous, lesson,
                "Màn " + lesson + " chuyển sang phiên bản " + next + ". Cần xác minh lượt đang dở.",lesson);
    }
}
