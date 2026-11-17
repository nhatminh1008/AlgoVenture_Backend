CREATE TABLE lesson_scoring_versions (
    version BIGINT GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    lesson_id VARCHAR(50) NOT NULL REFERENCES algorithms(id),
    formula VARCHAR(40) NOT NULL CHECK (formula = 'insertion_moves_v1'),
    points_per_step INTEGER NOT NULL CHECK (points_per_step BETWEEN 1 AND 10000),
    penalty_per_error INTEGER NOT NULL CHECK (penalty_per_error BETWEEN 0 AND 10000),
    star_one INTEGER NOT NULL CHECK (star_one > 0),
    star_two INTEGER NOT NULL,
    star_three INTEGER NOT NULL CHECK (star_three <= 1280000),
    updated_by VARCHAR(36) REFERENCES app_users(id) ON DELETE SET NULL,
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CHECK (star_one < star_two AND star_two < star_three)
);

CREATE INDEX idx_lesson_scoring_latest ON lesson_scoring_versions (lesson_id, version DESC);
