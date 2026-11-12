CREATE TABLE game_challenges (
  id VARCHAR(36) PRIMARY KEY,
  user_id VARCHAR(36) NOT NULL REFERENCES app_users(id) ON DELETE CASCADE,
  lesson_id VARCHAR(50) NOT NULL REFERENCES algorithms(id),
  assignment_id VARCHAR(36) REFERENCES assignments(id) ON DELETE SET NULL,
  difficulty VARCHAR(10) NOT NULL,
  input_json TEXT NOT NULL,
  issued_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE TABLE game_attempts (
  user_id VARCHAR(36) NOT NULL REFERENCES app_users(id) ON DELETE CASCADE,
  client_attempt_id VARCHAR(36) NOT NULL,
  challenge_id VARCHAR(36) REFERENCES game_challenges(id) ON DELETE SET NULL,
  lesson_id VARCHAR(50) NOT NULL REFERENCES algorithms(id),
  metadata TEXT NOT NULL,
  started_at TIMESTAMP WITH TIME ZONE NOT NULL,
  received_at TIMESTAMP WITH TIME ZONE NOT NULL,
  updated_at TIMESTAMP WITH TIME ZONE NOT NULL,
  status VARCHAR(20) NOT NULL,
  event_count INTEGER NOT NULL DEFAULT 0,
  PRIMARY KEY (user_id, client_attempt_id)
);

CREATE TABLE game_events (
  user_id VARCHAR(36) NOT NULL,
  client_attempt_id VARCHAR(36) NOT NULL,
  sequence_no INTEGER NOT NULL,
  event_id VARCHAR(36) NOT NULL,
  kind VARCHAR(20) NOT NULL,
  occurred_at TIMESTAMP WITH TIME ZONE NOT NULL,
  raw_event TEXT NOT NULL,
  evaluation TEXT NOT NULL,
  received_at TIMESTAMP WITH TIME ZONE NOT NULL,
  PRIMARY KEY (user_id, client_attempt_id, sequence_no),
  UNIQUE (user_id, client_attempt_id, event_id),
  FOREIGN KEY (user_id, client_attempt_id) REFERENCES game_attempts(user_id, client_attempt_id) ON DELETE CASCADE
);

INSERT INTO game_challenges(id,user_id,lesson_id,assignment_id,difficulty,input_json)
SELECT id,user_id,'bubble',assignment_id,difficulty,input_json FROM bubble_challenges
WHERE NOT EXISTS (SELECT 1 FROM game_challenges challenge WHERE challenge.id=bubble_challenges.id);

INSERT INTO game_attempts(user_id,client_attempt_id,challenge_id,lesson_id,metadata,started_at,received_at,updated_at,status,event_count)
SELECT a.user_id,a.client_attempt_id,c.id,a.lesson_id,a.metadata,a.started_at,a.received_at,a.updated_at,a.status,a.event_count
FROM learning_attempts a LEFT JOIN bubble_challenges c ON c.id=a.client_attempt_id AND c.user_id=a.user_id
WHERE NOT EXISTS (
  SELECT 1 FROM game_attempts attempt
  WHERE attempt.user_id=a.user_id AND attempt.client_attempt_id=a.client_attempt_id
);

INSERT INTO game_events(user_id,client_attempt_id,sequence_no,event_id,kind,occurred_at,raw_event,evaluation,received_at)
SELECT user_id,client_attempt_id,sequence_no,event_id,kind,occurred_at,raw_event,evaluation,received_at FROM learning_interactions
WHERE NOT EXISTS (
  SELECT 1 FROM game_events event
  WHERE event.user_id=learning_interactions.user_id
    AND event.client_attempt_id=learning_interactions.client_attempt_id
    AND event.sequence_no=learning_interactions.sequence_no
);

CREATE INDEX idx_game_attempts_user_received ON game_attempts(user_id, received_at DESC);
CREATE INDEX idx_game_challenges_user_issued ON game_challenges(user_id, issued_at DESC);
