-- Map access has its own evidence. It never creates a lesson award, ranking point or class submission.
with official as (
    -- Personal completion requests replay the exact issued board. Some earlier clients have no terminal log.
    select r.lesson_id, r.client_attempt_id as attempt, r.completed_at as confirmed_at
    from accepted_attempts r where r.user_id=:userId and r.assignment_id is null and r.receipt_recorded
        and r.stage=1 and r.completed_at is not null and coalesce(r.stars,1)>0
    union all
    -- For staged courses the server records the first board's verified score, even before the full course is over.
    select s.lesson_id, s.client_attempt_id, s.earned_at from game_stage_scores s
    where s.user_id=:userId and s.ranked and s.stars>0
        and (s.lesson_id in (:selectable) and s.terminal or s.lesson_id not in (:selectable) and s.stage=1)
), official_times as (
    select lesson_id,attempt,min(confirmed_at) as confirmed_at from official group by lesson_id,attempt
), logs as (
    select a.lesson_id, a.client_attempt_id as attempt, g.id as challenge,
           g.difficulty, case when jsonb_exists(t.evaluation::jsonb,'attemptOutcome') or a.finalized_legacy_score is not null
                then t.received_at else greatest(t.received_at,least(log_receipt.confirmed_at,issued_receipt.confirmed_at)) end as confirmed_at
    from learning_attempts a
    join learning_interactions t on (t.user_id,t.client_attempt_id,t.sequence_no)=(a.user_id,a.client_attempt_id,a.event_count)
    join game_challenges g on g.id=coalesce(a.metadata::jsonb->>'serverChallengeId',a.client_attempt_id)
        and g.user_id=a.user_id and g.lesson_id=a.lesson_id and g.assignment_id is null
    left join official_times log_receipt on log_receipt.lesson_id=a.lesson_id and log_receipt.attempt=a.client_attempt_id
    left join official_times issued_receipt on issued_receipt.lesson_id=a.lesson_id and issued_receipt.attempt=g.id
    where a.user_id=:userId and a.lesson_id in (:selectable) and a.status='completed' and t.kind='completed'
        and a.metadata::jsonb @> '{"source":"map","mode":"play"}' and a.metadata::jsonb->>'difficulty'=g.difficulty
        and a.metadata::jsonb->>'assignmentId' is null and a.metadata::jsonb->>'activity' is null
        and not (a.metadata::jsonb @> '{"guestImported":true}')
        and t.evaluation::jsonb->'completionVerified' is distinct from 'false'::jsonb
        and (a.finalized_legacy_score::jsonb->>'stars')::int is distinct from 0
        and case when jsonb_exists(t.evaluation::jsonb,'attemptOutcome') then t.evaluation::jsonb @>
                '{"attemptOutcome":{"schemaVersion":1,"status":"completed","verified":true,"evidence":"issued_completion_replay"}}'
            else (a.finalized_legacy_score::jsonb->>'stars')::int > 0 or log_receipt.confirmed_at is not null or issued_receipt.confirmed_at is not null end
), proofs as (
    select * from logs
    union all
    select p.lesson_id,p.attempt,g.id,
           case when p.lesson_id in (:selectable) then g.difficulty else 'easy' end,p.confirmed_at from official p
    join game_challenges g on g.id=p.attempt and g.user_id=:userId and g.lesson_id=p.lesson_id and g.assignment_id is null
    left join learning_attempts a on a.user_id=:userId and a.client_attempt_id=p.attempt
    left join learning_interactions t on (t.user_id,t.client_attempt_id,t.sequence_no)=(a.user_id,a.client_attempt_id,a.event_count)
    where coalesce(g.input_json::jsonb->>'mapStage','1')='1'
        and (p.lesson_id not like 'linked-%' or g.input_json::jsonb->>'stage'='1')
        and (a.client_attempt_id is null or (a.metadata::jsonb @> '{"source":"map","mode":"play"}'
            and a.metadata::jsonb->>'assignmentId' is null and a.metadata::jsonb->>'activity' is null
            and not (a.metadata::jsonb @> '{"guestImported":true}')))
        and (p.lesson_id not in (:selectable) or t.evaluation is null or
            (t.kind not in ('timed_out','abandoned') and t.evaluation::jsonb->'completionVerified' is distinct from 'false'::jsonb
             and (not jsonb_exists(t.evaluation::jsonb,'attemptOutcome') or t.evaluation::jsonb @>
                '{"attemptOutcome":{"schemaVersion":1,"status":"completed","verified":true,"evidence":"issued_completion_replay"}}')))
)
select distinct on (lesson_id,difficulty) lesson_id,attempt,challenge,confirmed_at,difficulty
from proofs
order by lesson_id,difficulty,confirmed_at,attempt,challenge
