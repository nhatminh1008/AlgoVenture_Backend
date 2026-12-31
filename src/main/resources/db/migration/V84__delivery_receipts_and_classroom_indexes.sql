-- Preserve the original delivery intent independently of extensions and supplemental recipients.
-- Pre-upgrade rows retain their delivery metadata. Do not fabricate missing submissions.
ALTER TABLE assignments ADD COLUMN original_delivery text;
ALTER TABLE quizzes ADD COLUMN original_due date, ADD COLUMN original_due_time time;
UPDATE quizzes SET original_due=due, original_due_time=due_time WHERE publish_request_id IS NOT NULL;
CREATE INDEX classroom_active_games ON classroom_rights(work_id,user_id)
    WHERE started_at IS NOT NULL AND finished_at IS NULL;
CREATE INDEX classroom_work_parent ON classroom_work(parent_id) WHERE parent_id IS NOT NULL;
CREATE INDEX classroom_pause_end ON classroom_pauses(scope,ended_at) WHERE ended_at IS NOT NULL;
CREATE INDEX classroom_departures_person ON classroom_departures(user_id,class_id);
ALTER TABLE classroom_work ADD CONSTRAINT classroom_makeup_distinct CHECK (id IS DISTINCT FROM parent_id);
