-- Before V62 an unscoped quiz followed the live class roster. Pin only students
-- whose delivery or participation we can verify. Existing supplemental rows stay
-- intact. An open quiz without evidence can still be assigned explicitly by INS.
WITH legacy AS (
    SELECT id, publication_recipients
    FROM quizzes WHERE NOT recipient_scoped AND status <> 'Draft'
), evidence(quiz_id, user_id) AS (
    SELECT q.id, u.id FROM legacy q
    CROSS JOIN LATERAL jsonb_array_elements_text(
        CASE WHEN q.publication_recipients IS JSON ARRAY
             THEN q.publication_recipients::jsonb ELSE '[]'::jsonb END
    ) AS original(id)
    JOIN app_users u ON u.id = original.id
    UNION
    SELECT q.id, a.user_id FROM legacy q JOIN quiz_attempts a ON a.quiz_id = q.id
    UNION
    SELECT q.id, s.user_id FROM legacy q JOIN quiz_sessions s ON s.quiz_id = q.id
    UNION
    SELECT q.id, r.user_id FROM legacy q JOIN classroom_rights r ON r.work_id = q.id
    UNION
    SELECT q.id, n.user_id FROM legacy q JOIN classroom_notices n ON n.work_id = q.id
      WHERE n.kind IN ('QUIZ_COMPLETED', 'WORK_CLOSED', 'WORK_CANCELED')
)
INSERT INTO quiz_recipients(quiz_id, user_id)
SELECT quiz_id, user_id FROM evidence
ON CONFLICT DO NOTHING;

UPDATE quizzes SET recipient_scoped = true WHERE NOT recipient_scoped AND status <> 'Draft';
ALTER TABLE quizzes
    ALTER COLUMN recipient_scoped SET DEFAULT true,
    ADD CONSTRAINT quiz_deliveries_are_scoped CHECK (status = 'Draft' OR recipient_scoped);

-- Recover only verified classroom activity on delivered games. Standalone
-- practice, unstarted recipients and rights for an unused replacement must
-- not be turned into ongoing attempts. Never reconstruct a score or device.
WITH evidence(assignment_id, user_id, observed_at) AS (
    SELECT assignment_id, user_id, issued_at
      FROM game_challenges WHERE assignment_id IS NOT NULL
    UNION ALL
    SELECT assignment_id, user_id, completed_at
      FROM accepted_attempts WHERE assignment_id IS NOT NULL AND receipt_recorded
    UNION ALL
    SELECT assignment_id, user_id, least(completed_at, progress_completed_at)
      FROM completion_records WHERE assignment_id IS NOT NULL AND (award_recorded OR progress_recorded)
), starts AS (
    SELECT assignment_id, user_id, min(observed_at) AS first_seen
      FROM evidence GROUP BY assignment_id, user_id
)
INSERT INTO classroom_rights(work_id, user_id, started_at, finished_at, end_reason)
SELECT s.assignment_id, s.user_id,
       -- V28 imported some undated receipts and challenges. Tracking begins
       -- at migration (or recorded departure) when no earlier timestamp exists.
       coalesce(s.first_seen, d.left_at, transaction_timestamp()),
       d.left_at, CASE WHEN d.removed THEN 'REMOVED' WHEN d.left_at IS NOT NULL THEN 'LEFT_CLASS' END
  FROM starts s
  JOIN assignment_recipients r USING (assignment_id, user_id)
  JOIN assignments a ON a.id = s.assignment_id
  JOIN classroom_work w ON w.id = a.id
  LEFT JOIN classroom_departures d ON d.class_id = a.class_id AND d.user_id = s.user_id
 WHERE a.status = 'Active' AND a.archived_at IS NULL AND w.canceled_at IS NULL
ON CONFLICT (work_id, user_id) DO UPDATE
    SET started_at = excluded.started_at, finished_at = excluded.finished_at, end_reason = excluded.end_reason
    WHERE classroom_rights.started_at IS NULL AND classroom_rights.finished_at IS NULL
      AND classroom_rights.end_reason IS NULL AND NOT classroom_rights.replacement
      AND classroom_rights.replacement_at IS NULL;
