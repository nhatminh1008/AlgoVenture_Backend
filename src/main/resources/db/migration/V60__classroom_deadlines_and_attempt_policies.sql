ALTER TABLE assignments
    ADD COLUMN due_time time,
    ADD COLUMN max_attempts integer CHECK (max_attempts BETWEEN 1 AND 100),
    ADD COLUMN allow_retake boolean,
    ADD CHECK (due_time IS NULL OR due IS NOT NULL);

ALTER TABLE quizzes
    ADD COLUMN due_time time,
    ADD COLUMN max_attempts integer CHECK (max_attempts BETWEEN 1 AND 100),
    ADD COLUMN allow_retake boolean,
    ADD CHECK (due_time IS NULL OR due IS NOT NULL);

CREATE INDEX game_challenges_assignment_attempt_idx
    ON game_challenges (assignment_id, user_id, lesson_id, difficulty)
    WHERE assignment_id IS NOT NULL;
