-- The playable stages and the stages affected by a technical replacement are distinct.
-- Keep the cutoffs of previous grants as well: replacing another cell must not revive
-- an older, invalidated board. The per-learner index supports the issued_at range check.
CREATE TABLE classroom_game_replacements (
    work_id varchar(36) NOT NULL,
    user_id varchar(36) NOT NULL,
    granted_at timestamptz NOT NULL,
    stage_scope jsonb,
    PRIMARY KEY (work_id, user_id, granted_at),
    FOREIGN KEY (work_id, user_id) REFERENCES classroom_rights(work_id, user_id) ON DELETE CASCADE,
    CHECK (stage_scope IS NULL OR jsonb_typeof(stage_scope) = 'object')
);

-- Existing restricted grants may have reopened a previously settled game. Preserve
-- their recorded access; do not infer permission to replay unrelated closed stages.
INSERT INTO classroom_game_replacements (work_id, user_id, granted_at, stage_scope)
SELECT r.work_id, r.user_id, r.replacement_at, r.stage_scope
FROM classroom_rights r JOIN classroom_work w ON w.id = r.work_id
WHERE w.assignment_id IS NOT NULL AND r.replacement_at IS NOT NULL;
