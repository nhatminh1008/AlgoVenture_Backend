ALTER TABLE game_challenges ADD COLUMN time_limit_seconds INTEGER
  CHECK (time_limit_seconds BETWEEN 10 AND 86400);
