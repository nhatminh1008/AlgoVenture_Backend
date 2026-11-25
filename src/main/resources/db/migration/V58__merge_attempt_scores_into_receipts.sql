LOCK TABLE accepted_attempts, lesson_attempt_scores IN ACCESS EXCLUSIVE MODE;

ALTER TABLE accepted_attempts
    ADD COLUMN configuration_version BIGINT REFERENCES lesson_scoring_versions(version),
    ADD COLUMN valid_moves INTEGER CHECK (valid_moves BETWEEN 0 AND 128),
    ADD COLUMN verified_errors INTEGER CHECK (verified_errors BETWEEN 0 AND 10000),
    ADD COLUMN score INTEGER CHECK (score BETWEEN 0 AND 1280000),
    ADD COLUMN stars INTEGER CHECK (stars BETWEEN 0 AND 3),
    ADD COLUMN time_score INTEGER CHECK (time_score BETWEEN 0 AND 1000),
    ADD CONSTRAINT ck_accepted_attempt_score CHECK (
        (valid_moves IS NOT NULL AND verified_errors IS NOT NULL AND stars IS NOT NULL)
        OR (valid_moves IS NULL AND verified_errors IS NULL AND stars IS NULL
            AND score IS NULL AND time_score IS NULL AND configuration_version IS NULL)
    );

DO $$
DECLARE
    copied BIGINT;
BEGIN
    UPDATE accepted_attempts AS receipt
       SET configuration_version = result.configuration_version, valid_moves = result.valid_moves,
           verified_errors = result.verified_errors, score = result.score,
           stars = result.stars, time_score = result.time_score
      FROM lesson_attempt_scores AS result
     WHERE receipt.user_id = result.user_id AND receipt.client_attempt_id = result.client_attempt_id;
    GET DIAGNOSTICS copied = ROW_COUNT;
    IF copied <> (SELECT count(*) FROM lesson_attempt_scores) THEN
        RAISE EXCEPTION 'Some lesson attempt scores have no matching receipt';
    END IF;
END $$;

DROP TABLE lesson_attempt_scores;
