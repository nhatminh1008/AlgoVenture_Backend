-- Preserve prior receipts and unscoped quizzes. No inferred departures, zeros or retrospective deadlines.
ALTER TABLE classrooms ADD COLUMN locked_at timestamptz, ADD COLUMN exported_at timestamptz;
ALTER TABLE assignments DROP CONSTRAINT assignments_check1;
ALTER TABLE assignments ALTER COLUMN allow_retake SET DEFAULT true;
UPDATE assignments SET allow_retake=true WHERE NOT allow_retake;

CREATE TABLE classroom_departures (
    class_id varchar(36) REFERENCES classrooms ON DELETE CASCADE,
    user_id varchar(36) REFERENCES app_users ON DELETE CASCADE,
    removed boolean NOT NULL,
    allowed boolean NOT NULL DEFAULT false,
    reason text,
    left_at timestamptz NOT NULL DEFAULT clock_timestamp(),
    PRIMARY KEY(class_id,user_id),
    CHECK (NOT removed OR (NOT allowed AND reason IS NOT NULL AND btrim(reason)<>''))
);

-- Both kinds of delivery share the same policy. Keep their typed foreign keys for cleanup.
CREATE TABLE classroom_work (
    id varchar(36) PRIMARY KEY,
    class_id varchar(36) NOT NULL REFERENCES classrooms ON DELETE CASCADE,
    assignment_id varchar(36) UNIQUE REFERENCES assignments ON DELETE CASCADE,
    quiz_id varchar(36) UNIQUE REFERENCES quizzes ON DELETE CASCADE,
    parent_id varchar(36) REFERENCES classroom_work ON DELETE CASCADE,
    closed_at timestamptz,
    close_reason text,
    canceled_at timestamptz,
    cancel_reason text,
    CHECK (num_nonnulls(assignment_id,quiz_id)=1 AND coalesce(assignment_id,quiz_id)=id),
    CHECK ((canceled_at IS NULL)=(cancel_reason IS NULL))
);
CREATE INDEX classroom_work_by_class ON classroom_work(class_id,parent_id);
INSERT INTO classroom_work(id,class_id,assignment_id) SELECT id,class_id,id FROM assignments;
INSERT INTO classroom_work(id,class_id,quiz_id) SELECT id,class_id,id FROM quizzes;
CREATE FUNCTION register_classroom_work() RETURNS trigger LANGUAGE plpgsql SET search_path FROM CURRENT AS $$
BEGIN
    INSERT INTO classroom_work(id,class_id,assignment_id,quiz_id)
        VALUES (NEW.id, NEW.class_id, CASE WHEN TG_TABLE_NAME='assignments' THEN NEW.id END,
                CASE WHEN TG_TABLE_NAME='quizzes' THEN NEW.id END);
    RETURN NULL;
END $$;
CREATE TRIGGER register_assignment AFTER INSERT ON assignments FOR EACH ROW EXECUTE FUNCTION register_classroom_work();
CREATE TRIGGER register_quiz AFTER INSERT ON quizzes FOR EACH ROW EXECUTE FUNCTION register_classroom_work();
CREATE TRIGGER classroom_work_changed AFTER UPDATE ON classroom_work FOR EACH ROW EXECUTE FUNCTION game_delivery_change();

CREATE TABLE classroom_rights (
    work_id varchar(36) REFERENCES classroom_work ON DELETE CASCADE,
    user_id varchar(36) REFERENCES app_users ON DELETE CASCADE,
    deadline timestamptz,
    device_id varchar(128),
    started_at timestamptz,
    finished_at timestamptz,
    end_reason varchar(40),
    replacement boolean NOT NULL DEFAULT false,
    replacement_reason text,
    replacement_at timestamptz,
    stage_scope jsonb,
    PRIMARY KEY (work_id,user_id)
);
CREATE INDEX classroom_due_rights ON classroom_rights(deadline) WHERE finished_at IS NULL;
CREATE TRIGGER classroom_rights_changed AFTER INSERT OR UPDATE OR DELETE ON classroom_rights
    FOR EACH ROW EXECUTE FUNCTION game_personal_change('true','false','true');
CREATE INDEX classroom_stage_best ON accepted_attempts(assignment_id,user_id,lesson_id,stage,score DESC)
    WHERE assignment_id IS NOT NULL AND receipt_recorded;
CREATE INDEX classroom_submission_best ON quiz_attempts(quiz_id,user_id,score DESC);
CREATE TABLE classroom_exports (
    class_id varchar(36) PRIMARY KEY REFERENCES classrooms ON DELETE CASCADE,
    created_at timestamptz NOT NULL,
    contents bytea NOT NULL
);
CREATE TABLE classroom_notices (
    id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    user_id varchar(36) NOT NULL REFERENCES app_users ON DELETE CASCADE,
    event_key text NOT NULL,
    kind varchar(32) NOT NULL,
    title text NOT NULL,
    message text NOT NULL,
    class_id varchar(36) REFERENCES classrooms ON DELETE CASCADE,
    work_id varchar(36) REFERENCES classroom_work ON DELETE CASCADE,
    lesson_id text,
    created_at timestamptz NOT NULL DEFAULT clock_timestamp(),
    read_at timestamptz,
    UNIQUE(user_id,event_key)
);
CREATE INDEX classroom_inbox ON classroom_notices(user_id,id DESC);
CREATE TRIGGER classroom_notice_changed AFTER INSERT OR UPDATE OR DELETE ON classroom_notices
    FOR EACH ROW EXECUTE FUNCTION game_personal_change('false','true','false');
CREATE TABLE classroom_pauses (
    id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    scope text NOT NULL,
    started_at timestamptz NOT NULL DEFAULT clock_timestamp(),
    ended_at timestamptz
);
CREATE UNIQUE INDEX classroom_active_pause ON classroom_pauses(scope) WHERE ended_at IS NULL;
CREATE INDEX classroom_pause_history ON classroom_pauses(scope,started_at);
CREATE FUNCTION classroom_pause_change() RETURNS trigger LANGUAGE plpgsql SET search_path FROM CURRENT AS $$
DECLARE
    key text;
    paused boolean;
BEGIN
    IF TG_TABLE_NAME='classrooms' THEN
        key := 'class:' || NEW.id;
        paused := NEW.locked_at IS NOT NULL;
    ELSIF TG_TABLE_NAME='algorithms' THEN
        key := 'lesson:' || NEW.id;
        paused := NEW.status='Draft';
    ELSE
        key := 'platform';
        paused := NEW.maintenance;
    END IF;
    IF paused THEN
        INSERT INTO classroom_pauses(scope) VALUES(key) ON CONFLICT DO NOTHING;
    ELSE
        UPDATE classroom_pauses SET ended_at=clock_timestamp() WHERE scope=key AND ended_at IS NULL;
    END IF;
    RETURN NULL;
END $$;
CREATE TRIGGER classroom_pause AFTER UPDATE OF locked_at ON classrooms
    FOR EACH ROW WHEN (OLD.locked_at IS DISTINCT FROM NEW.locked_at) EXECUTE FUNCTION classroom_pause_change();
CREATE TRIGGER lesson_pause AFTER UPDATE OF status ON algorithms
    FOR EACH ROW WHEN (OLD.status IS DISTINCT FROM NEW.status) EXECUTE FUNCTION classroom_pause_change();
CREATE TRIGGER global_pause AFTER UPDATE OF maintenance ON system_settings
    FOR EACH ROW WHEN (OLD.maintenance IS DISTINCT FROM NEW.maintenance) EXECUTE FUNCTION classroom_pause_change();
ALTER TABLE classroom_work ADD COLUMN stage_scope jsonb;
ALTER TABLE game_challenges ADD COLUMN classroom_stage smallint CHECK (classroom_stage BETWEEN 1 AND 3);
