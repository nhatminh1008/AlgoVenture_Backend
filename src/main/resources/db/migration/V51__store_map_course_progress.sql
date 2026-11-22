CREATE TABLE game_map_courses (
    id VARCHAR(36) PRIMARY KEY,
    user_id VARCHAR(36) NOT NULL REFERENCES app_users(id) ON DELETE CASCADE,
    lesson_id VARCHAR(50) NOT NULL REFERENCES algorithms(id),
    cleared_stage SMALLINT NOT NULL CHECK (cleared_stage BETWEEN 0 AND 3),
    valid_moves INTEGER NOT NULL CHECK (valid_moves >= 0),
    verified_errors INTEGER NOT NULL CHECK (verified_errors >= 0),
    plan_json TEXT NOT NULL
);

CREATE UNIQUE INDEX uq_active_game_map_course
    ON game_map_courses (user_id, lesson_id) WHERE cleared_stage < 3;
