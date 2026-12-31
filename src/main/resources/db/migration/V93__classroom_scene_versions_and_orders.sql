-- Versions belong to the lesson, not to the assignment. A compatible release keeps
-- the previous minimum; an incompatible release advances it without deleting receipts.
ALTER TABLE algorithms
    ADD COLUMN scene_version integer NOT NULL DEFAULT 1,
    ADD COLUMN minimum_scene_version integer NOT NULL DEFAULT 1,
    ADD COLUMN maintenance_estimated_end_at timestamptz,
    ADD CONSTRAINT lesson_scene_versions CHECK (minimum_scene_version BETWEEN 1 AND scene_version),
    ADD CONSTRAINT lesson_maintenance_end CHECK (maintenance_estimated_end_at IS NULL OR status='Draft');

ALTER TABLE game_challenges ADD COLUMN scene_version integer NOT NULL DEFAULT 1 CHECK (scene_version>0);
CREATE INDEX classroom_boards_by_scene
    ON game_challenges(lesson_id,scene_version,assignment_id,user_id,issued_at DESC)
    WHERE assignment_id IS NOT NULL;

-- Older deliveries inherited the live order. Preserve explicit policies and all other
-- settings, including nested stage timers. The original inherited order is unknown,
-- so pin its current value for future attempts only. Never change issued boards.
WITH snapshots AS (
    SELECT a.id, x.algorithm_id, x.sort_order,
           coalesce(a.delivered_lesson_configs::jsonb -> x.algorithm_id,x.config_json::jsonb) cfg,
           CASE WHEN l.config::jsonb->>'sortOrder' IN ('ascending','descending')
                THEN l.config::jsonb->>'sortOrder' ELSE 'random' END policy
    FROM assignments a
    JOIN assignment_template_algorithms x ON x.assignment_template_id=a.assignment_template_id
    JOIN algorithms l ON l.id=x.algorithm_id
    WHERE a.status='Active'
), normalized AS (
    SELECT *,algorithm_id IN ('bubble','selection','insertion','merge','quick')
        AND cfg->>'sortOrder' IS NULL AS inherited
    FROM snapshots
), updates AS (
    SELECT id,jsonb_object_agg(algorithm_id,
        CASE WHEN inherited THEN cfg || jsonb_build_object('sortOrder',policy) ELSE cfg END
        ORDER BY sort_order) AS configs
    FROM normalized GROUP BY id HAVING bool_or(inherited)
)
UPDATE assignments a SET delivered_lesson_configs=u.configs::text FROM updates u WHERE a.id=u.id;
