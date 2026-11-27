UPDATE assignments SET max_attempts = 1, allow_retake = false
WHERE max_attempts IS DISTINCT FROM 1 OR allow_retake IS DISTINCT FROM false;

UPDATE quizzes SET max_attempts = 1, allow_retake = false
WHERE max_attempts IS DISTINCT FROM 1 OR allow_retake IS DISTINCT FROM false;

ALTER TABLE assignments
    ALTER COLUMN max_attempts SET DEFAULT 1,
    ALTER COLUMN max_attempts SET NOT NULL,
    ALTER COLUMN allow_retake SET DEFAULT false,
    ALTER COLUMN allow_retake SET NOT NULL,
    ADD CHECK (max_attempts = 1 AND NOT allow_retake);

ALTER TABLE quizzes
    ALTER COLUMN max_attempts SET DEFAULT 1,
    ALTER COLUMN max_attempts SET NOT NULL,
    ALTER COLUMN allow_retake SET DEFAULT false,
    ALTER COLUMN allow_retake SET NOT NULL,
    ADD CHECK (max_attempts = 1 AND NOT allow_retake);
