-- A replacement starts a new playing window, but must not change how we validate
-- requests already received in the old one. Historical grants have no such snapshot.
ALTER TABLE classroom_game_replacements
    ADD COLUMN prior_device_id varchar(128),
    ADD COLUMN prior_stage_scope jsonb,
    ADD COLUMN prior_deadline timestamptz,
    ADD COLUMN prior_finished_at timestamptz,
    ADD COLUMN prior_end_reason varchar(40),
    ADD COLUMN prior_submission_at timestamptz;

-- A verified log alone is not a submission. Recover only a missing numeric grade on
-- an accepted classroom receipt for the same player, board, assignment and lesson.
-- Internal engine stage numbers can differ from the assigned difficulty number.
CREATE VIEW classroom_game_receipts AS
SELECT b.assignment_id, b.user_id, b.client_attempt_id, b.lesson_id, b.completed_at,
       coalesce(g.classroom_stage,b.stage) AS stage,
       coalesce(b.time_score, CASE WHEN b.score BETWEEN 0 AND 1000 THEN b.score END,
                verified.points) AS points,
       verified.valid_moves, verified.verified_errors, verified.stars
FROM accepted_attempts b
LEFT JOIN game_challenges g ON g.id=b.client_attempt_id AND g.user_id=b.user_id
    AND g.assignment_id=b.assignment_id AND g.lesson_id=b.lesson_id
LEFT JOIN LATERAL (
    SELECT max(s.time_score) AS points, least(128,max(s.valid_moves)) AS valid_moves,
           max(s.verified_errors) AS verified_errors,max(s.stars) AS stars
    FROM game_stage_scores s
    JOIN learning_attempts l USING(user_id,client_attempt_id)
    WHERE b.time_score IS NULL AND b.score IS NULL
      AND s.client_attempt_id=g.id AND s.user_id=g.user_id AND s.lesson_id=g.lesson_id
      AND l.lesson_id=g.lesson_id AND l.status='completed' AND s.terminal AND NOT s.ranked
    HAVING count(*)=1
) verified ON true
WHERE b.receipt_recorded AND b.assignment_id IS NOT NULL;
