-- Existing enrollments have no trustworthy join timestamp. Apply the default only to new rows.
ALTER TABLE enrollments ADD COLUMN joined_at timestamptz;
ALTER TABLE enrollments ALTER COLUMN joined_at SET DEFAULT clock_timestamp();

-- class=<uuid>,reason=<up to 1000 characters>, including punctuation and newlines.
ALTER TABLE audit_events ALTER COLUMN changed_fields TYPE text;

-- Removal is permanent for this class and learner. Restore truncated reasons only
-- when the archived decision matches the exact class, learner and saved prefix.
UPDATE audit_events a
SET changed_fields = 'class=' || d.class_id || ',reason=' || d.reason
FROM classroom_departures d
WHERE a.action = 'classroom.remove' AND d.removed AND d.user_id = a.target_account_id
  AND length(d.reason) > 180
  AND a.changed_fields = 'class=' || d.class_id || ',reason=' || left(d.reason, 180);

-- An instructor closing after the learner's effective cutoff did not cause
-- the missed deadline. Keep early closures and personal extensions intact.
WITH closed AS (
    SELECT w.id, w.closed_at, coalesce(q.due, a.due) AS due, coalesce(q.due_time, a.due_time) AS due_time
    FROM classroom_work w
    LEFT JOIN quizzes q ON q.id = w.quiz_id
    LEFT JOIN assignments a ON a.id = w.assignment_id
    WHERE w.closed_at IS NOT NULL
)
UPDATE classroom_rights r SET end_reason = 'NOT_STARTED'
FROM closed c
WHERE r.work_id = c.id AND r.started_at IS NULL AND r.end_reason = 'CLOSED_WHILE_AWAY'
  AND greatest(r.deadline,
        (CASE WHEN c.due_time IS NULL THEN (c.due + 1)::timestamp ELSE c.due + c.due_time END)
         AT TIME ZONE 'Asia/Ho_Chi_Minh') <= c.closed_at;
