-- Historical scores predate stage timing storage. NULL means unavailable, never zero.
ALTER TABLE game_stage_scores ADD COLUMN active_ms BIGINT CHECK (active_ms >= 0);
