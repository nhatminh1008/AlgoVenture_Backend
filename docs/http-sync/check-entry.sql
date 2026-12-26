-- Read-only cross-check after a 2,000-player GamePlayerLoadTest with AV_TEST_BURST_ENTRY=true.
-- Run on the isolated test database before starting another wave. The latest 2,000
-- synthetic accounts should each have one completed run, one score and two decks.
with wave as (select id from app_users where email like 'load-%@example.test' order by joined desc limit 2000),
events as (select user_id,client_attempt_id, count(*) n, max(sequence_no) last_event, min(sequence_no) first_event from learning_interactions group by 1,2),
scores as (select user_id,client_attempt_id, count(*) n, max(time_score) time_score, max(stars) stars,
                  bool_and(terminal) as terminal from game_stage_scores group by 1,2),
decks as (select user_id, count(*) n from game_challenges where lesson_id = 'linear' group by 1)
select json_build_object(
  'learners',count(distinct u.id),'completed', count(*) filter(where lower(a.status)='completed'),
  'events',sum(e.n),'wrongSequence',count(*) filter(where e.n is distinct from a.event_count or e.n is distinct from e.last_event or e.first_event is distinct from 1),
  'wrongScoreCount',count(*) filter(where s.n is distinct from 1),
  'wrongScoreValue',count(*) filter(where s.time_score is distinct from 1000 or s.stars is distinct from 3
      or s.terminal is not true or a.client_time_score is distinct from s.time_score
      or r.time_score is distinct from s.time_score or r.stars is distinct from s.stars),
  'missingProgress',count(*) filter(where p.user_id is null),
  'wrongChallengeCount',count(*) filter(where d.n is distinct from 2),
  'distinctReceipts',count(distinct r.client_attempt_id) filter(where r.receipt_recorded),
  'distinctPracticeEvents',count(distinct r.practice_event_id))
from wave u left join learning_attempts a on a.user_id=u.id
left join events e on e.user_id=u.id and e.client_attempt_id=a.client_attempt_id
left join scores s on s.user_id=u.id and s.client_attempt_id=a.client_attempt_id
left join decks d on d.user_id=u.id
left join lesson_progress p on p.user_id=u.id and p.lesson_id='linear'
left join accepted_attempts r on r.user_id=u.id and r.client_attempt_id=a.client_attempt_id;
