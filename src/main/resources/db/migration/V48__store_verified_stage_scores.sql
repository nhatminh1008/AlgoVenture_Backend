CREATE TABLE game_stage_scores (
    user_id VARCHAR(36) NOT NULL,
    client_attempt_id VARCHAR(36) NOT NULL,
    lesson_id VARCHAR(50) NOT NULL REFERENCES algorithms(id),
    stage SMALLINT NOT NULL CHECK (stage BETWEEN 1 AND 3),
    time_score INTEGER NOT NULL CHECK (time_score BETWEEN 0 AND 1000),
    stars SMALLINT NOT NULL CHECK (stars = CASE
        WHEN time_score >= 800 THEN 3 WHEN time_score >= 500 THEN 2 ELSE 1 END),
    valid_moves INTEGER NOT NULL,
    verified_errors INTEGER NOT NULL,
    terminal BOOLEAN NOT NULL,
    ranked BOOLEAN NOT NULL,
    earned_at TIMESTAMP WITH TIME ZONE NOT NULL,
    PRIMARY KEY (user_id, client_attempt_id, stage),
    FOREIGN KEY (user_id, client_attempt_id) REFERENCES learning_attempts(user_id, client_attempt_id) ON DELETE CASCADE
);

CREATE INDEX idx_game_stage_scores_leaderboard ON game_stage_scores (earned_at, user_id, lesson_id, stage)
    INCLUDE (time_score) WHERE ranked;

ALTER TABLE lesson_attempt_scores ADD COLUMN time_score INTEGER CHECK (time_score BETWEEN 0 AND 1000);
