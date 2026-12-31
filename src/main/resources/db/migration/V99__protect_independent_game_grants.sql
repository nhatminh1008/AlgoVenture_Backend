-- stage_scope is the boundary for invalidating older boards. An additional
-- disjoint grant must preserve the other boards and their receipt cutoffs.
-- NULL retains the original single-grant interpretation for existing rows.
ALTER TABLE classroom_game_replacements
    ADD COLUMN protected_stages jsonb CHECK (jsonb_typeof(protected_stages) = 'object'),
    ADD COLUMN protected_from timestamptz CHECK (protected_from <= granted_at);
