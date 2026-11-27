ALTER TABLE quizzes
    ADD COLUMN recipient_scoped BOOLEAN NOT NULL DEFAULT FALSE,
    ADD COLUMN publish_request_id UUID UNIQUE;

CREATE TABLE quiz_recipients (
    quiz_id VARCHAR(36) NOT NULL REFERENCES quizzes(id) ON DELETE CASCADE,
    user_id VARCHAR(36) NOT NULL REFERENCES app_users(id),
    PRIMARY KEY (quiz_id, user_id)
);
