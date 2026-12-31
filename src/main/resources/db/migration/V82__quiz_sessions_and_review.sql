-- Retain submitted attempts and their original scores. This table stores a working
-- copy from the first confirmed start, even if no answer has been selected.
ALTER TABLE quizzes
    ADD COLUMN duration_minutes INTEGER CHECK (duration_minutes > 0),
    ADD COLUMN answers_published BOOLEAN NOT NULL DEFAULT FALSE,
    ADD COLUMN ever_published BOOLEAN NOT NULL DEFAULT FALSE,
    ADD CONSTRAINT quiz_published_answer_history CHECK (NOT answers_published OR ever_published);

CREATE TABLE quiz_sessions (
    id VARCHAR(36) PRIMARY KEY,
    quiz_id VARCHAR(36) NOT NULL REFERENCES quizzes(id) ON DELETE CASCADE,
    user_id VARCHAR(36) NOT NULL REFERENCES app_users(id),
    device_id VARCHAR(200) NOT NULL,
    started_at TIMESTAMPTZ NOT NULL,
    next_check_at TIMESTAMPTZ,
    ended_at TIMESTAMPTZ,
    end_reason VARCHAR(40),
    presentation TEXT NOT NULL,
    answers TEXT NOT NULL DEFAULT '[]',
    revision BIGINT NOT NULL DEFAULT 0 CHECK (revision >= 0),
    CHECK ((ended_at IS NULL) = (end_reason IS NULL))
);

-- A replacement stops an old session but its independent submission remains valid.
CREATE UNIQUE INDEX uq_quiz_session_active ON quiz_sessions (quiz_id, user_id) WHERE ended_at IS NULL;
CREATE INDEX idx_quiz_sessions_due ON quiz_sessions (next_check_at, id) WHERE ended_at IS NULL;
CREATE TRIGGER game_sync_quiz_session AFTER INSERT OR DELETE OR UPDATE OF ended_at ON quiz_sessions
    FOR EACH ROW EXECUTE FUNCTION game_personal_change('false','false','true');
