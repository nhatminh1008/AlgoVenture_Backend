-- Gradebook fallback when both copies of a score are missing. This lookup
-- cannot use the existing receipt index because receipt_id may be null.
CREATE INDEX quiz_submission_evidence_by_recipient
    ON quiz_sessions(quiz_id, user_id, ended_at)
    WHERE end_reason IN ('SUBMITTED','ABANDONED','DEADLINE','TIMEOUT','DEVICE_CHANGED','LEFT_CLASS');
