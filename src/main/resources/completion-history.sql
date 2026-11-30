-- Reconstruct only facts visible when this learner's Easy map attempt finished and reached the server.
with anchor as (
    select greatest(t.occurred_at, t.received_at) as confirmed_at
    from learning_attempts a join learning_interactions t
      on (t.user_id,t.client_attempt_id,t.sequence_no)=(a.user_id,a.client_attempt_id,a.event_count)
    where a.user_id=:userId and a.client_attempt_id=:attempt and a.lesson_id in (:lessons)
      and a.status='completed' and t.kind='completed'
      and a.metadata::jsonb @> '{"source":"map","difficulty":"easy","mode":"play"}'
), attempts as (
    select a.client_attempt_id,a.lesson_id,a.status,a.event_count,a.metadata::jsonb as meta,
           t.evaluation::jsonb as grade,t.raw_event::jsonb as terminal_event,t.received_at,
           greatest(t.occurred_at,t.received_at) as confirmed_at,
           (a.finalized_legacy_score::jsonb->>'stars')::int as legacy_stars,
           g.id as challenge_id,g.issued_at,g.time_limit_seconds
    from anchor join learning_attempts a on a.user_id=:userId
    join learning_interactions t on (t.user_id,t.client_attempt_id,t.sequence_no)=(a.user_id,a.client_attempt_id,a.event_count)
    join game_challenges g on g.user_id=a.user_id and g.lesson_id=a.lesson_id
      and g.id=coalesce(a.metadata::jsonb->>'serverChallengeId',a.client_attempt_id)
      and g.difficulty=a.metadata::jsonb->>'difficulty'
      and g.assignment_id is not distinct from (a.metadata::jsonb->>'assignmentId')
    where a.lesson_id in (:lessons) and a.status in ('completed','timed_out') and t.kind=a.status
      and t.occurred_at>=a.started_at and greatest(t.occurred_at,t.received_at)<=anchor.confirmed_at
      and a.metadata::jsonb->>'mode'='play' and coalesce(a.metadata::jsonb->>'activity','minigame')='minigame'
      and not (a.metadata::jsonb @> '{"guestImported":true}') and (
          (a.metadata::jsonb->>'source'='map' and g.assignment_id is null) or
          (a.metadata::jsonb->>'source'='classroom' and exists (
              select 1 from assignment_recipients r where r.assignment_id=g.assignment_id and r.user_id=:userId)))
), receipt_candidates as (
    select a.client_attempt_id,r.client_attempt_id as receipt_id,
           case when r.client_attempt_id=a.client_attempt_id then 1 else 2 end as priority
    from attempts a join accepted_attempts r on r.user_id=:userId and r.lesson_id=a.lesson_id
      and r.receipt_recorded and r.assignment_id is not distinct from (a.meta->>'assignmentId')
      and r.client_attempt_id in (a.client_attempt_id,a.challenge_id)
    where a.status='completed' and r.completed_at<=(select confirmed_at from anchor)
), ranked as (
    select *,min(priority) over (partition by receipt_id) as best from receipt_candidates
), receipts as (
    select min(client_attempt_id) as attempt from ranked where priority=best group by receipt_id having count(*)=1
), history as (
    select a.*, (a.terminal_event->>'elapsedMs')::bigint as elapsed_ms, s.*,
           case when a.meta->>'engineVersion'='bubble-v1' then (a.terminal_event->>'elapsedMs')::bigint
                when jsonb_typeof(a.terminal_event#>'{details,activePlayMs}')='number'
                  and a.terminal_event#>>'{details,activePlayMs}' ~ '^[0-9]+$'
                then (a.terminal_event#>>'{details,activePlayMs}')::numeric end as active_ms
    from attempts a cross join lateral (
        select count(*) filter (where action and grade @> '{"serverVerified":true,"inputVerified":true,"correct":false}') as mistakes,
               count(*) filter (where first_response and grade->'correct'='true'::jsonb) as first_correct,
               count(*) filter (where first_response and grade->'correct'='false'::jsonb) as first_incorrect,
               count(*) as events,min(sequence_no) as first_sequence,max(sequence_no) as last_sequence,
               count(*) filter (where kind in ('completed','timed_out','abandoned')) as terminal_count,
               count(*) filter (where kind='move' and not (grade @> '{"serverVerified":true,"inputVerified":true}')) as unverified_moves,
               count(*) filter (where kind in ('pause','resume')) as pause_events
        from (
            select i.kind,i.sequence_no,i.evaluation::jsonb as grade,i.kind in ('action','move') as action,
                   i.kind in ('action','move') and i.evaluation::jsonb @>
                     '{"firstResponse":true,"serverVerified":true,"inputVerified":true,"inputProvenance":"server_challenge"}' as first_response
            from learning_interactions i where i.user_id=:userId and i.client_attempt_id=a.client_attempt_id
              and i.sequence_no<=a.event_count and i.received_at<=a.received_at
        ) actions
    ) s
)
select client_attempt_id,lesson_id,meta->>'source' as source,meta->>'difficulty' as difficulty,confirmed_at,
       status='completed' as passed,mistakes,first_correct,first_incorrect,
       case when active_ms>=0 and time_limit_seconds>0 then least(1.0,active_ms/(1000.0*time_limit_seconds))::float8 end as elapsed_fraction
from history h
where events=event_count and first_sequence=1 and last_sequence=event_count and terminal_count=1
  and (status<>'completed' or (legacy_stars is distinct from 0 and grade->'completionVerified' is distinct from 'false'::jsonb))
  and case when jsonb_exists(grade,'attemptOutcome') then
       grade->'attemptOutcome' @> jsonb_build_object('schemaVersion',1,'status',status,'verified',true,
           'evidence',case when status='completed' then 'issued_completion_replay' else 'issued_timeout_replay' end)
      when meta->>'engineVersion'='gameplay-v1' then status='completed' and
          (legacy_stars>0 or exists(select 1 from receipts r where r.attempt=h.client_attempt_id)
            or exists(select 1 from game_stage_scores v where v.user_id=:userId and v.client_attempt_id=h.client_attempt_id
              and v.lesson_id=h.lesson_id and v.terminal and v.stars>0 and v.earned_at<=(select confirmed_at from anchor)))
      when meta->>'engineVersion'='bubble-v1' then
          unverified_moves=0 and pause_events%2=0 and not exists (
              select 1 from (
                  select kind, (raw_event::jsonb->>'elapsedMs')::bigint as elapsed,
                         lag((raw_event::jsonb->>'elapsedMs')::bigint) over w as previous,
                         row_number() over w as pos
                  from learning_interactions i where i.user_id=:userId and i.client_attempt_id=h.client_attempt_id
                    and i.kind in ('pause','resume')
                  window w as (order by i.sequence_no)
              ) p where elapsed is null or elapsed<coalesce(previous,0)
                 or case when pos%2=1 then kind<>'pause' else kind<>'resume' or elapsed<>previous end)
          and coalesce(meta->>'timingRulesVersion','1')='1'
          and time_limit_seconds>0 and elapsed_ms between 0 and extract(epoch from (received_at-issued_at))*1000+1000
          and received_at>=issued_at and ((elapsed_ms*100 + time_limit_seconds*1000::bigint*
              (array[0,5,15,35,75,155])[least(mistakes,5)::int+1] >= time_limit_seconds*100000::bigint)=(status='timed_out'))
      else false end
order by confirmed_at,case when client_attempt_id=:attempt then 1 else 0 end,client_attempt_id
