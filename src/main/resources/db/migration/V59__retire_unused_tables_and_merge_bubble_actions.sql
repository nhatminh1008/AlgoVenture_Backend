LOCK TABLE achievement_rule_versions, player_achievements, learning_attempts, bubble_next_actions,
    materials, quiz_materials IN ACCESS EXCLUSIVE MODE;

DO $$
BEGIN
    IF EXISTS (SELECT 1 FROM achievement_rule_versions)
        OR EXISTS (SELECT 1 FROM player_achievements WHERE revision IS NOT NULL) THEN
        RAISE EXCEPTION 'V59 cannot retire custom achievement rules while historical rules or awards exist';
    END IF;
    IF EXISTS (SELECT 1 FROM materials) OR EXISTS (SELECT 1 FROM quiz_materials) THEN
        RAISE EXCEPTION 'V59 cannot retire classroom materials while uploaded files or quiz links exist';
    END IF;
END $$;

ALTER TABLE player_achievements
    DROP COLUMN revision,
    ADD CONSTRAINT player_achievements_fixed_id_fk
        FOREIGN KEY (achievement_id) REFERENCES achievement_availability(achievement_id);
DROP TABLE achievement_rule_versions;

ALTER TABLE learning_attempts ADD COLUMN bubble_next_action_json TEXT;
DO $$
DECLARE
    copied BIGINT;
BEGIN
    UPDATE learning_attempts AS attempt
       SET bubble_next_action_json = action.action_json
      FROM bubble_next_actions AS action
     WHERE attempt.user_id = action.user_id AND attempt.client_attempt_id = action.client_attempt_id;
    GET DIAGNOSTICS copied = ROW_COUNT;
    IF copied <> (SELECT count(*) FROM bubble_next_actions) THEN
        RAISE EXCEPTION 'V59 cannot migrate a Bubble next action without its matching learning attempt';
    END IF;
END $$;

CREATE INDEX idx_learning_attempts_latest_bubble_action
    ON learning_attempts(user_id, received_at DESC, client_attempt_id DESC)
    WHERE bubble_next_action_json IS NOT NULL;

DROP TABLE bubble_next_actions;
DROP TABLE quiz_materials;
DROP TABLE materials;
