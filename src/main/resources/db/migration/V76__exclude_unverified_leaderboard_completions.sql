-- V75 was released first. Leave its checksum intact on existing installations.
-- Keep personal history and independently verified intermediate stages.
-- The leaderboard trigger queues affected learners for Redis synchronization.
UPDATE game_stage_scores s
SET ranked = false
WHERE s.ranked AND s.terminal
  AND NOT EXISTS (
      SELECT 1 FROM learning_interactions i
      WHERE i.user_id = s.user_id AND i.client_attempt_id = s.client_attempt_id
        AND i.kind = 'completed'
        AND CASE WHEN i.evaluation IS JSON OBJECT THEN
            i.evaluation::jsonb @> '{"attemptOutcome":{"verified":true,"status":"completed"}}'
            ELSE false END
  );
