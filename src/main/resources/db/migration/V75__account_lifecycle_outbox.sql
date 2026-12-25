-- One immutable transition per auth version. Mail and game acknowledgements are independent.
CREATE TABLE account_outbox (
    event_id UUID PRIMARY KEY,
    account_id VARCHAR(36) NOT NULL REFERENCES app_users(id) ON DELETE CASCADE,
    auth_version BIGINT NOT NULL,
    event_type VARCHAR(32) NOT NULL CHECK (event_type IN ('AccountDeactivated','AccountReactivated')),
    occurred_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp(),
    recipient VARCHAR(254),
    mail_attempts INTEGER NOT NULL DEFAULT 0,
    mail_due TIMESTAMPTZ DEFAULT now(),
    mail_lease UUID,
    mail_status VARCHAR(12) NOT NULL DEFAULT 'pending'
        CHECK (mail_status IN ('pending','sending','sent','failed','superseded')),
    notice_read_at TIMESTAMPTZ,
    UNIQUE(account_id, auth_version)
);
CREATE INDEX account_mail_due ON account_outbox(mail_due, event_id)
    WHERE mail_due IS NOT NULL;
CREATE INDEX account_mail_order ON account_outbox(account_id, auth_version)
    WHERE mail_due IS NOT NULL;

-- One-use upgrade credentials. Never persist a bearer token.
CREATE TABLE game_stream_tickets (
    id UUID PRIMARY KEY,
    account_id VARCHAR(36) NOT NULL REFERENCES app_users(id) ON DELETE CASCADE,
    auth_version BIGINT NOT NULL,
    expires_at TIMESTAMPTZ NOT NULL,
    token_until TIMESTAMPTZ NOT NULL
);
CREATE INDEX game_stream_expiry ON game_stream_tickets(expires_at);

-- A change is only a hint. Clients still fetch and authorize their own data.
CREATE TABLE game_stream_revisions (
    account_id VARCHAR(36) PRIMARY KEY REFERENCES app_users(id) ON DELETE CASCADE,
    revision BIGINT NOT NULL DEFAULT 1
);
CREATE FUNCTION game_stream_changed() RETURNS trigger LANGUAGE plpgsql SET search_path FROM CURRENT AS $$
DECLARE
    classroom_id VARCHAR(36);
    learner_id VARCHAR(36);
BEGIN
    IF TG_TABLE_NAME='classrooms' THEN
        classroom_id := NEW.id;
    ELSIF TG_TABLE_NAME='assignments' THEN
        classroom_id := CASE WHEN TG_OP='DELETE' THEN OLD.class_id ELSE NEW.class_id END;
    ELSE
        learner_id := CASE WHEN TG_OP='DELETE' THEN OLD.user_id ELSE NEW.user_id END;
    END IF;
    INSERT INTO game_stream_revisions(account_id)
        SELECT u.id FROM app_users u WHERE u.id=learner_id
           OR (classroom_id IS NOT NULL AND u.id IN (SELECT user_id FROM enrollments WHERE class_id=classroom_id))
        ORDER BY u.id
        ON CONFLICT (account_id) DO UPDATE SET revision=game_stream_revisions.revision+1;
    RETURN NULL;
END $$;
CREATE TRIGGER game_class_change AFTER UPDATE OF archived_at,name ON classrooms
    FOR EACH ROW EXECUTE FUNCTION game_stream_changed();
CREATE TRIGGER game_enrollment_change AFTER INSERT OR DELETE ON enrollments
    FOR EACH ROW EXECUTE FUNCTION game_stream_changed();
CREATE TRIGGER game_assignment_change AFTER INSERT OR UPDATE OR DELETE ON assignments
    FOR EACH ROW EXECUTE FUNCTION game_stream_changed();
CREATE TRIGGER game_recipient_change AFTER INSERT OR DELETE ON assignment_recipients
    FOR EACH ROW EXECUTE FUNCTION game_stream_changed();
CREATE TRIGGER game_progress_change AFTER INSERT OR UPDATE OR DELETE ON lesson_progress
    FOR EACH ROW EXECUTE FUNCTION game_stream_changed();
CREATE TRIGGER game_completion_change AFTER INSERT OR UPDATE OR DELETE ON completion_records
    FOR EACH ROW EXECUTE FUNCTION game_stream_changed();
