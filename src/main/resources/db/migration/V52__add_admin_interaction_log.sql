CREATE TABLE gameplay_log_player_codes (
    user_id VARCHAR(36) PRIMARY KEY REFERENCES app_users(id) ON DELETE CASCADE,
    player_code VARCHAR(64) NOT NULL UNIQUE CHECK (player_code ~ '^[0-9a-f]{64}$')
);

CREATE VIEW admin_interaction_log WITH (security_barrier = true) AS
SELECT code.player_code,
       (event.received_at AT TIME ZONE 'UTC')::date AS event_day,
       attempt.lesson_id,
       event.kind AS event_kind,
       event.sequence_no,
       CASE
           WHEN event.evaluation IS JSON OBJECT THEN
               CASE event.evaluation::jsonb -> 'correct'
                   WHEN 'true'::jsonb THEN true
                   WHEN 'false'::jsonb THEN false
               END
       END AS correct
FROM learning_interactions event
JOIN learning_attempts attempt USING (user_id, client_attempt_id)
JOIN gameplay_log_player_codes code USING (user_id)
WHERE event.kind IN ('started', 'stage', 'stage_completed', 'action', 'move',
                     'pause', 'resume', 'completed', 'abandoned', 'timed_out');

REVOKE ALL ON gameplay_log_player_codes, admin_interaction_log FROM PUBLIC;
