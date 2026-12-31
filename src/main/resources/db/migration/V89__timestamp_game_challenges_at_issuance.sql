-- A transaction can wait for an instructor's replacement grant before issuing a board.
-- CURRENT_TIMESTAMP would predate the grant and immediately invalidate the new board.
ALTER TABLE game_challenges ALTER COLUMN issued_at SET DEFAULT clock_timestamp();
