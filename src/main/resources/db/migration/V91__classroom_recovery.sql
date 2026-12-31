-- A second copy of the issued grade belongs to the exact finished session.
-- The paper and the learner's draft alone are never used to recreate a grade.
ALTER TABLE quiz_sessions
    ADD COLUMN receipt_id varchar(36),
    ADD COLUMN receipt_score integer,
    ADD COLUMN receipt_result text,
    ADD CONSTRAINT quiz_receipt_consistent CHECK (
        num_nonnulls(receipt_id,receipt_score,receipt_result)=0 OR
        (num_nonnulls(receipt_id,receipt_score,receipt_result)=3
          AND ended_at IS NOT NULL AND receipt_score BETWEEN 0 AND 100
          AND end_reason NOT IN ('CANCELED','REMOVED','REPLACED')));

UPDATE quiz_sessions s
   SET receipt_id=a.id, receipt_score=a.score, receipt_result=a.result
  FROM quiz_attempts a
 WHERE (s.id,s.quiz_id,s.user_id,s.ended_at)=(a.client_id,a.quiz_id,a.user_id,a.submitted_at)
   AND a.score BETWEEN 0 AND 100 AND s.end_reason NOT IN ('CANCELED','REMOVED','REPLACED');

CREATE INDEX quiz_session_receipts_by_user ON quiz_sessions(quiz_id,user_id) WHERE receipt_id IS NOT NULL;
CREATE UNIQUE INDEX quiz_session_receipt_id ON quiz_sessions(receipt_id) WHERE receipt_id IS NOT NULL;

-- A missing primary row is immediately recoverable, even on a read-only history
-- request. No repeated grading, notification, achievement or extra attempt.
CREATE VIEW quiz_restorable_attempts AS
SELECT s.receipt_id AS id, s.user_id, s.quiz_id, s.id AS client_id, s.ended_at AS submitted_at,
       s.receipt_result AS result, s.receipt_score AS score
FROM quiz_sessions s
WHERE s.receipt_id IS NOT NULL
  AND NOT EXISTS (SELECT 1 FROM quiz_attempts a WHERE a.id=s.receipt_id)
  AND NOT EXISTS (SELECT 1 FROM quiz_attempts a WHERE (a.user_id,a.client_id)=(s.user_id,s.id));

CREATE VIEW quiz_recorded_attempts AS
SELECT id,user_id,quiz_id,client_id,submitted_at,result,score FROM quiz_attempts
UNION ALL SELECT * FROM quiz_restorable_attempts;

ALTER TABLE classroom_work ADD COLUMN makeup_reason text;

-- One current decision per recipient. The audit journal retains each transition.
CREATE TABLE classroom_incidents (
    work_id varchar(36) NOT NULL REFERENCES classroom_work ON DELETE CASCADE,
    user_id varchar(36) NOT NULL REFERENCES app_users ON DELETE CASCADE,
    status varchar(16) NOT NULL CHECK (status IN ('VERIFYING','CONFIRMED','RESOLVED','FINAL_LOSS')),
    reason text NOT NULL CHECK (length(btrim(reason)) BETWEEN 1 AND 1000),
    stage_scope jsonb,
    changed_at timestamptz NOT NULL DEFAULT clock_timestamp(),
    PRIMARY KEY(work_id,user_id)
);
CREATE TRIGGER classroom_incident_changed AFTER INSERT OR UPDATE OR DELETE ON classroom_incidents
    FOR EACH ROW EXECUTE FUNCTION game_personal_change('true','false','true');
