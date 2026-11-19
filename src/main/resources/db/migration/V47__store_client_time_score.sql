ALTER TABLE learning_attempts ADD COLUMN client_time_score INTEGER;

ALTER TABLE learning_attempts ADD CONSTRAINT learning_attempts_client_time_score_check
    CHECK (client_time_score IS NULL OR (status = 'completed' AND client_time_score BETWEEN 0 AND 1000));
