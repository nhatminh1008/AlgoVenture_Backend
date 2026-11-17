ALTER TABLE game_challenges ADD COLUMN result_config TEXT;

CREATE FUNCTION snapshot_lesson_result_rules() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    SELECT config INTO NEW.result_config FROM algorithms WHERE id = NEW.lesson_id;
    RETURN NEW;
END;
$$;

CREATE TRIGGER snapshot_lesson_result_rules_before_issue BEFORE INSERT ON game_challenges
FOR EACH ROW EXECUTE FUNCTION snapshot_lesson_result_rules();

ALTER TABLE lesson_attempt_scores
    ALTER COLUMN configuration_version DROP NOT NULL,
    ALTER COLUMN score DROP NOT NULL;
