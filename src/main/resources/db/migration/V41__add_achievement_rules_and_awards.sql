CREATE TABLE achievement_rule_clock (
    singleton BOOLEAN PRIMARY KEY CHECK (singleton),
    revision BIGINT NOT NULL CHECK (revision >= 0)
);
INSERT INTO achievement_rule_clock VALUES (true, 0);

CREATE TABLE achievement_rule_versions (
    revision BIGINT PRIMARY KEY,
    rule_id VARCHAR(36) NOT NULL,
    name VARCHAR(100) NOT NULL,
    description VARCHAR(255) NOT NULL,
    icon VARCHAR(16) NOT NULL CHECK (icon IN ('first','region','streak','all')),
    lesson_id VARCHAR(50) REFERENCES algorithms(id),
    round_number INTEGER CHECK (round_number BETWEEN 1 AND 3),
    minimum_score INTEGER CHECK (minimum_score BETWEEN 1 AND 1280000),
    minimum_stars INTEGER CHECK (minimum_stars BETWEEN 1 AND 3),
    enabled BOOLEAN NOT NULL,
    updated_by VARCHAR(36) REFERENCES app_users(id) ON DELETE SET NULL,
    published_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CHECK (lesson_id IS NOT NULL OR round_number IS NOT NULL OR minimum_score IS NOT NULL OR minimum_stars IS NOT NULL)
);
CREATE INDEX idx_achievement_rule_versions_latest ON achievement_rule_versions (rule_id, revision DESC);

ALTER TABLE game_challenges ADD COLUMN achievement_revision BIGINT;

CREATE FUNCTION snapshot_achievement_rules() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
    SELECT revision INTO NEW.achievement_revision
    FROM achievement_rule_clock WHERE singleton FOR SHARE;
    RETURN NEW;
END;
$$;

CREATE TRIGGER snapshot_achievement_rules_before_issue BEFORE INSERT ON game_challenges
FOR EACH ROW EXECUTE FUNCTION snapshot_achievement_rules();

CREATE TABLE player_achievements (
    user_id VARCHAR(36) NOT NULL REFERENCES app_users(id) ON DELETE CASCADE,
    achievement_id VARCHAR(36) NOT NULL,
    revision BIGINT REFERENCES achievement_rule_versions(revision),
    client_attempt_id VARCHAR(36),
    awarded_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    PRIMARY KEY (user_id, achievement_id),
    FOREIGN KEY (user_id, client_attempt_id) REFERENCES accepted_attempts(user_id, client_attempt_id),
    CHECK ((revision IS NULL AND client_attempt_id IS NULL AND achievement_id IN ('first','region','streak','all'))
           OR (revision IS NOT NULL AND client_attempt_id IS NOT NULL))
);
CREATE INDEX idx_player_achievement_attempt ON player_achievements (user_id, client_attempt_id);
