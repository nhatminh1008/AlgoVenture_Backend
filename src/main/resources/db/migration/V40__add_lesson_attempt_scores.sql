CREATE TABLE lesson_attempt_scores (
    user_id VARCHAR(36) NOT NULL,
    client_attempt_id VARCHAR(36) NOT NULL,
    configuration_version BIGINT NOT NULL REFERENCES lesson_scoring_versions(version),
    valid_moves INTEGER NOT NULL CHECK (valid_moves BETWEEN 0 AND 128),
    verified_errors INTEGER NOT NULL CHECK (verified_errors BETWEEN 0 AND 10000),
    score INTEGER NOT NULL CHECK (score BETWEEN 0 AND 1280000),
    stars INTEGER NOT NULL CHECK (stars BETWEEN 0 AND 3),
    PRIMARY KEY (user_id, client_attempt_id),
    FOREIGN KEY (user_id, client_attempt_id) REFERENCES accepted_attempts(user_id, client_attempt_id)
);
