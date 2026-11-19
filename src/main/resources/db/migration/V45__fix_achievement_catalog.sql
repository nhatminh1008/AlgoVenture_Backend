CREATE TABLE achievement_availability (
    achievement_id VARCHAR(36) PRIMARY KEY CHECK (achievement_id IN ('first', 'region', 'streak', 'all')),
    enabled BOOLEAN NOT NULL DEFAULT true,
    updated_by VARCHAR(36) REFERENCES app_users(id) ON DELETE SET NULL
);
INSERT INTO achievement_availability (achievement_id) VALUES ('first'), ('region'), ('streak'), ('all');

ALTER TABLE player_achievements DROP CONSTRAINT player_achievements_check;
ALTER TABLE player_achievements ADD CONSTRAINT player_achievements_award_source_check
    CHECK ((revision IS NULL AND achievement_id IN ('first', 'region', 'streak', 'all'))
           OR (revision IS NOT NULL AND client_attempt_id IS NOT NULL));

-- Existing rule revisions and awards remain available as history.
DROP TRIGGER snapshot_achievement_rules_before_issue ON game_challenges;
