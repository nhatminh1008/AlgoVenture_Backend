-- A pre-V91 supplemental route could add someone directly to an existing makeup.
-- Preserve the exact link before detaching it. Do not infer from current enrollment:
-- former learners can have valid historical submissions.
CREATE TABLE classroom_invalid_makeup_links (
    work_id varchar(36) NOT NULL REFERENCES classroom_work ON DELETE CASCADE,
    user_id varchar(36) NOT NULL REFERENCES app_users ON DELETE CASCADE,
    reason varchar(32) NOT NULL,
    recorded_at timestamptz NOT NULL DEFAULT clock_timestamp(),
    PRIMARY KEY (work_id,user_id)
);

INSERT INTO classroom_invalid_makeup_links(work_id,user_id,reason)
SELECT c.id,r.user_id,'NO_ORIGINAL'
FROM classroom_work c
JOIN quiz_recipients r ON r.quiz_id=c.id
JOIN quizzes original ON original.id=c.parent_id AND original.recipient_scoped
WHERE NOT EXISTS (SELECT 1 FROM quiz_recipients p WHERE p.quiz_id=c.parent_id AND p.user_id=r.user_id)
UNION ALL
SELECT c.id,r.user_id,'NO_ORIGINAL'
FROM classroom_work c
JOIN assignment_recipients r ON r.assignment_id=c.id
WHERE c.parent_id IS NOT NULL
  AND NOT EXISTS (SELECT 1 FROM assignment_recipients p WHERE p.assignment_id=c.parent_id AND p.user_id=r.user_id);

-- The initial quiz delivery snapshot distinguishes a duplicate added later from
-- an intended recipient. Never choose a winner based on score or submission time.
WITH open_quiz AS (
    SELECT w.id,w.parent_id,r.user_id,
           CASE WHEN q.publication_recipients IS JSON ARRAY
                THEN q.publication_recipients::jsonb ? r.user_id END AS original_recipient
      FROM classroom_work w JOIN quizzes q ON q.id=w.quiz_id
      JOIN quiz_recipients r ON r.quiz_id=w.id
     WHERE w.parent_id IS NOT NULL AND w.canceled_at IS NULL AND q.status='Published'
)
INSERT INTO classroom_invalid_makeup_links(work_id,user_id,reason)
SELECT a.id,a.user_id,'DUPLICATE_SUPPLEMENT'
FROM open_quiz a
WHERE a.original_recipient IS FALSE AND EXISTS (
    SELECT 1 FROM open_quiz b WHERE b.parent_id=a.parent_id AND b.user_id=a.user_id AND b.original_recipient
) ON CONFLICT DO NOTHING;

-- Keep submitted attempts, scores, frozen exports and original drafts intact.
-- An invalid in-flight draft must never be auto-submitted by a later sweep.
UPDATE quiz_sessions s SET ended_at=l.recorded_at,end_reason='UNASSIGNED',next_check_at=NULL
FROM classroom_invalid_makeup_links l
WHERE (s.quiz_id,s.user_id)=(l.work_id,l.user_id) AND s.ended_at IS NULL;

UPDATE classroom_rights r SET finished_at=coalesce(r.finished_at,l.recorded_at),
       end_reason=coalesce(r.end_reason,'UNASSIGNED'),replacement=false
FROM classroom_invalid_makeup_links l
WHERE (r.work_id,r.user_id)=(l.work_id,l.user_id) AND (r.finished_at IS NULL OR r.replacement);

DELETE FROM quiz_recipients r USING classroom_invalid_makeup_links l
WHERE (r.quiz_id,r.user_id)=(l.work_id,l.user_id);
DELETE FROM assignment_recipients r USING classroom_invalid_makeup_links l
WHERE (r.assignment_id,r.user_id)=(l.work_id,l.user_id);
