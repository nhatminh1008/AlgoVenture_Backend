package edu.algoventure.service;

import edu.algoventure.domain.ClassroomDeadline;
import edu.algoventure.domain.game.CollectionTrace;
import edu.algoventure.domain.game.LessonConfiguration;
import edu.algoventure.dto.response.GameNotification;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class GameNotificationService {
    private final LearnerService learner;
    private final JdbcTemplate jdbc;
    @Transactional(readOnly = true)
    public List<GameNotification> forLearner(Authentication auth) {
        String userId = learner.user(auth);
        var cards = new ArrayList<>(classroomCards(userId));
        cards.addAll(latestMapResult(userId));
        cards.addAll(availabilityCards(userId));
        return cards;
    }

    private List<GameNotification> availabilityCards(String userId) {
        var cards = new ArrayList<>(jdbc.query("""
                select c.id,c.name from classrooms c where c.archived_at is not null
                  and (c.instructor_id=? or exists(select 1 from enrollments e where e.class_id=c.id and e.user_id=?))
                order by c.archived_at desc,c.id
                """, (r, i) -> new GameNotification(r.getString("id"), null, null, null,
                "classroom_archived", null, null, r.getString("name")), userId, userId));
        cards.addAll(jdbc.query("""
                select a.id,a.name from algorithms a where a.status='Draft'
                  and (exists(select 1 from learning_attempts p where p.user_id=? and p.lesson_id=a.id)
                    or exists(select 1 from completion_records p where p.user_id=? and p.lesson_id=a.id))
                order by a.id
                """, (r, i) -> new GameNotification(null, null, null, r.getString("id"),
                "lesson_unpublished", null, null, r.getString("name")), userId, userId));
        return cards;
    }

    private List<GameNotification> classroomCards(String userId) {
        // Derive the current cards from official awards and the latest play. Repeated uploads
        // or opening the bell on two devices cannot create a duplicate notification.
        var now = Instant.now();
        return jdbc.query("""
                with assigned as (
                    select a.id, a.class_id, t.title, a.due, a.due_time, l.algorithm_id as lesson,
                           recipient.user_id, coalesce(c.award_recorded, false) as completed, c.completed_at
                      from assignment_recipients recipient
                      join assignments a on a.id = recipient.assignment_id
                      join enrollments e on e.class_id = a.class_id and e.user_id = recipient.user_id
                      join classrooms cl on cl.id = a.class_id
                      join assignment_templates t on t.id = a.assignment_template_id
                      join assignment_template_algorithms l on l.assignment_template_id = t.id
                      left join completion_records c on c.assignment_id = a.id and c.user_id = recipient.user_id
                           and c.lesson_id = l.algorithm_id
                     where recipient.user_id = ? and a.status = 'Active'
                       and a.archived_at is null and cl.archived_at is null
                ), latest_play as (
                    select distinct on (s.id, s.lesson) s.id, s.lesson, p.user_id, p.client_attempt_id,
                           p.status, p.event_count
                      from assigned s join learning_attempts p on p.user_id = s.user_id and p.lesson_id = s.lesson
                       and p.metadata::jsonb->>'assignmentId' = s.id
                      left join game_challenges g on g.id = coalesce(p.metadata::jsonb->>'serverChallengeId', p.client_attempt_id)
                        and g.user_id = p.user_id and g.lesson_id = p.lesson_id and g.assignment_id = s.id
                      where not s.completed and p.metadata::jsonb->>'source' = 'classroom'
                       and p.metadata::jsonb->>'mode' = 'play'
                       and coalesce(p.metadata::jsonb->>'activity', 'minigame') = 'minigame'
                     order by s.id, s.lesson, coalesce(g.issued_at, p.received_at) desc, p.received_at desc, p.client_attempt_id desc
                )
                select class_id, id, title, due, due_time, null as lesson, 'assignment_completed' as kind, max(completed_at) as at,
                       null as client_attempt_id
                  from assigned group by class_id, id, title, due, due_time having bool_and(completed)
                union all
                select s.class_id, s.id, s.title, s.due, s.due_time, p.lesson, 'lesson_timed_out', event.received_at,
                       p.client_attempt_id
                  from latest_play p join assigned s on s.id = p.id and s.lesson = p.lesson
                  join learning_interactions event on event.user_id = p.user_id
                       and event.client_attempt_id = p.client_attempt_id and event.sequence_no = p.event_count
                 where p.status = 'timed_out' and event.kind = 'timed_out'
                   and event.evaluation::jsonb->'attemptOutcome' @>
                       '{"schemaVersion":1,"status":"timed_out","verified":true}'::jsonb
                order by at desc nulls last, id, lesson
                """, (r, i) -> {
            String kind = r.getString("kind");
            if ("lesson_timed_out".equals(kind)) {
                var due = r.getObject("due", LocalDate.class);
                var time = r.getObject("due_time", LocalTime.class);
                if (ClassroomDeadline.expired(due, time, now)) return null;
            }
            return new GameNotification(r.getString("class_id"), r.getString("id"), r.getString("title"),
                    r.getString("lesson"), kind, null, r.getString("client_attempt_id"));
        }, userId).stream().filter(Objects::nonNull).toList();
    }

    private List<GameNotification> latestMapResult(String userId) {
        return jdbc.query("""
                with latest as (
                    select a.user_id, a.client_attempt_id, a.lesson_id, a.event_count, a.status,
                           g.id as challenge, g.difficulty, g.input_json::jsonb->>'mapStage' as map_stage
                      from learning_attempts a
                      left join game_challenges g on g.id = coalesce(a.metadata::jsonb->>'serverChallengeId', a.client_attempt_id)
                       and g.user_id = a.user_id and g.lesson_id = a.lesson_id and g.assignment_id is null
                     where a.user_id = ? and a.metadata::jsonb->>'source' = 'map'
                       and a.metadata::jsonb->>'mode' = 'play' and a.metadata::jsonb->>'assignmentId' is null
                       and coalesce(a.metadata::jsonb->>'activity', 'minigame') = 'minigame'
                       and coalesce(a.metadata::jsonb->>'guestImported', 'false') = 'false'
                     order by coalesce(g.issued_at, a.received_at) desc, a.received_at desc, a.client_attempt_id desc limit 1
                )
                select p.client_attempt_id, p.lesson_id, p.status, p.difficulty, p.map_stage
                  from latest p join learning_interactions e on e.user_id = p.user_id
                       and e.client_attempt_id = p.client_attempt_id and e.sequence_no = p.event_count
                 where p.challenge is not null and e.kind = p.status and p.status in ('completed','timed_out')
                   and e.evaluation::jsonb->'attemptOutcome' @> '{"schemaVersion":1,"verified":true}'::jsonb
                   and e.evaluation::jsonb#>>'{attemptOutcome,status}' = p.status
                """, (r, i) -> new GameNotification(null, null, null, r.getString("lesson_id"),
                "map_" + r.getString("status"), mapLevel(r.getString("lesson_id"), r.getString("map_stage"),
                r.getString("difficulty")), r.getString("client_attempt_id")), userId);
    }

    private static Integer mapLevel(String lesson, String stage, String difficulty) {
        if (LessonConfiguration.hasCourseStageTimeLimits(lesson)) {
            // Older full-course attempts have no single stage to reopen.
            return switch (Objects.toString(stage, "")) {
                case "1" -> 0;
                case "2" -> 1;
                case "3" -> 2;
                default -> null;
            };
        }
        if (CollectionTrace.singleOperation(lesson)) return 0;
        return switch (difficulty) {
            case "easy" -> 0;
            case "medium" -> 1;
            case "hard" -> 2;
            default -> null;
        };
    }
}
