package edu.algoventure.service.impl;

import edu.algoventure.dto.response.InstructorProgressResponse.PracticeStatistics;
import edu.algoventure.dto.response.InstructorProgressResponse.StageStatistics;
import edu.algoventure.enums.UserRole;
import edu.algoventure.service.ClassroomResults;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;

/** Activity belongs to the actual delivery, even when its score is merged into a parent. */
@Component
@RequiredArgsConstructor
class InstructorAttemptStatistics {
    private final JdbcTemplate jdbc;

    private static final String RECIPIENTS = """
            with recipients as (
                select ar.user_id, ar.assignment_id from assignment_recipients ar
                join enrollments e on e.class_id=? and e.user_id=ar.user_id
                join app_users u on u.id=ar.user_id and u.role=?
                where ar.assignment_id=?
            )
            """;

    // A finished attempt can have a deck, a log and a receipt. Count the log once,
    // adding only receipts and issued boards that have no corresponding log.
    private static final String STAGES = RECIPIENTS + """
            , logs as (
                select l.user_id,l.client_attempt_id,l.lesson_id,l.status,
                       coalesce(m."serverChallengeId",l.client_attempt_id) as board_id,
                       coalesce(g.classroom_stage,m.stage,1) as stage,
                       events.elapsed, coalesce(verified.errors,events.errors) as errors
                from recipients r join learning_attempts l on l.user_id=r.user_id
                cross join lateral jsonb_to_record(l.metadata::jsonb)
                    m(source text, "assignmentId" text, mode text, activity text, "serverChallengeId" text, stage int)
                left join game_challenges g on g.id=coalesce(m."serverChallengeId",l.client_attempt_id)
                    and g.user_id=l.user_id and g.lesson_id=l.lesson_id and g.assignment_id=r.assignment_id
                left join lateral (
                    select sum(s.verified_errors) as errors from game_stage_scores s
                    where s.user_id=l.user_id and s.client_attempt_id=l.client_attempt_id
                      and s.lesson_id=l.lesson_id and not s.ranked
                ) verified on true
                cross join lateral (
                    select coalesce(
                             max(case when i.evaluation::jsonb->>'classroomElapsedMs' ~ '^[0-9]{1,10}$'
                                       and (i.evaluation::jsonb#>>'{attemptOutcome,verified}'='true' or verified.errors is not null)
                                      then (i.evaluation::jsonb->>'classroomElapsedMs')::bigint end),
                             max(case when (i.evaluation::jsonb#>>'{attemptOutcome,verified}'='true'
                                           or (verified.errors is not null and i.kind='completed'))
                                       and i.raw_event::jsonb#>>'{details,activePlayMs}' ~ '^[0-9]{1,10}$'
                                      then (i.raw_event::jsonb#>>'{details,activePlayMs}')::bigint end),
                             max(case when i.raw_event::jsonb->>'elapsedMs' ~ '^[0-9]{1,10}$'
                                      then (i.raw_event::jsonb->>'elapsedMs')::bigint end)) as elapsed,
                           count(*) filter (where i.kind in ('action','move')
                             and (i.evaluation::jsonb->>'serverVerified'='true' or (l.lesson_id='bubble' and i.kind='move'))
                             and i.evaluation::jsonb->>'correct'='false') as errors
                    from learning_interactions i where i.user_id=l.user_id and i.client_attempt_id=l.client_attempt_id
                ) events
                where m.source='classroom' and m."assignmentId"=r.assignment_id
                  and m.mode is distinct from 'demo' and m.activity is distinct from 'supplementary'
            ), receipts as (
                select a.user_id,a.client_attempt_id,a.lesson_id,coalesce(g.classroom_stage,a.stage) as stage,
                       a.verified_errors as errors
                from recipients r join accepted_attempts a using(user_id,assignment_id)
                left join game_challenges g on g.id=a.client_attempt_id and g.user_id=a.user_id
                    and g.assignment_id=a.assignment_id and g.lesson_id=a.lesson_id
                where a.receipt_recorded
            ), activity as (
                select l.lesson_id,l.stage,l.elapsed,coalesce(a.errors,l.errors) as errors,l.status
                  from logs l left join receipts a using(user_id,client_attempt_id,lesson_id)
                union all
                select a.lesson_id,a.stage,null,a.errors,'completed' from receipts a
                  where not exists(select from logs l where l.user_id=a.user_id and l.lesson_id=a.lesson_id
                      and a.client_attempt_id=l.client_attempt_id)
                    and not exists(select from logs l where l.user_id=a.user_id and l.lesson_id=a.lesson_id
                      and a.client_attempt_id=l.board_id)
                union all
                select g.lesson_id,coalesce(g.classroom_stage,1),null,null,'in_progress'
                  from recipients r join game_challenges g using(user_id,assignment_id)
                  where not exists(select from logs l where l.user_id=g.user_id and l.board_id=g.id)
                    and not exists(select from receipts a where a.user_id=g.user_id and a.client_attempt_id=g.id)
            )
            select lesson_id,stage,count(*) as attempts,count(elapsed) as timed,
                   coalesce(sum(elapsed),0) as elapsed,coalesce(sum(errors),0) as errors,
                   count(*) filter(where status='timed_out') as timeouts
              from activity group by lesson_id,stage
            """;

    private record Key(String lesson, int stage) {}

    PracticeStatistics forAssignment(String classId, ClassroomResults.Work work) {
        Object[] params = {classId, UserRole.LEARNER.code(), work.id()};
        Map<Key, StageStatistics> rows = new HashMap<>();
        jdbc.query(STAGES, row -> {
            int attempts = row.getInt("attempts"), timed = row.getInt("timed"), stage = row.getInt("stage");
            double seconds = row.getLong("elapsed") / 1000.0;
            String lesson = row.getString("lesson_id");
            rows.put(new Key(lesson, stage), new StageStatistics(lesson, stage, attempts, timed,
                    seconds, timed == 0 ? null : seconds / timed, row.getLong("errors"), row.getInt("timeouts")));
        }, params);

        int changes = jdbc.queryForObject(RECIPIENTS + """
                select count(*) from (
                    select r.user_id from classroom_rights r join recipients p
                      on p.user_id=r.user_id and p.assignment_id=r.work_id where r.end_reason='DEVICE_CHANGED'
                    union all
                    select g.user_id from classroom_game_replacements g join recipients p
                      on p.user_id=g.user_id and p.assignment_id=g.work_id where g.prior_end_reason='DEVICE_CHANGED'
                ) changes
                """, Integer.class, params);
        var stages = new ArrayList<StageStatistics>();
        work.stages().forEach((lesson, required) -> required.forEach(n -> stages.add(rows.getOrDefault(new Key(lesson,n),
                new StageStatistics(lesson,n,0,0,0,null,0,0)))));
        int attempts = stages.stream().mapToInt(StageStatistics::attempts).sum();
        int timed = stages.stream().mapToInt(StageStatistics::timedAttempts).sum();
        double seconds = stages.stream().mapToDouble(StageStatistics::totalDurationSeconds).sum();
        return new PracticeStatistics(attempts, timed, seconds, timed == 0 ? null : seconds / timed,
                stages.stream().mapToLong(StageStatistics::verifiedErrors).sum(),
                stages.stream().mapToInt(StageStatistics::timedOutAttempts).sum(), changes, stages);
    }
}
