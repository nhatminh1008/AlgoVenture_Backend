-- The validated snapshot and its arrival time survive a slow grader or a process restart.
ALTER TABLE quiz_sessions
    ADD COLUMN saved_at timestamptz,
    ADD COLUMN received_at timestamptz,
    ADD COLUMN received_reason varchar(20),
    ADD CONSTRAINT quiz_arrival_consistent CHECK (
        (received_at IS NULL AND received_reason IS NULL) OR
        (received_at IS NOT NULL AND received_reason IS NOT NULL AND received_reason IN ('SUBMITTED','ABANDONED'))
    );

-- 00:00 explicitly entered by INS and the end of the previous day are the same instant.
-- For older data keep the original presentation when it cannot be inferred.
ALTER TABLE classroom_rights ADD COLUMN precise_deadline boolean;
UPDATE classroom_rights SET precise_deadline=true
WHERE deadline IS NOT NULL AND (deadline AT TIME ZONE 'Asia/Ho_Chi_Minh')::time <> time '00:00';

-- One heartbeat shared by all API instances serving this database.
CREATE TABLE classroom_availability (
    singleton boolean PRIMARY KEY DEFAULT true CHECK (singleton),
    last_seen timestamptz NOT NULL
);
CREATE INDEX quiz_active_by_user_and_work ON quiz_sessions(user_id,quiz_id) WHERE ended_at IS NULL;
