-- Preserve an instructor's confirmed scope until it is handled. Other interrupted
-- stages return to verification after that decision, even if discovered meanwhile.
ALTER TABLE classroom_incidents ADD COLUMN pending_scene_scope jsonb,
    ADD CONSTRAINT classroom_pending_scenes CHECK (
        pending_scene_scope IS NULL OR
        (status='CONFIRMED' AND jsonb_typeof(pending_scene_scope)='object'));

-- Union two maps of lesson -> stage numbers, excluding the stages already handled.
-- The result is NULL when there is nothing left to investigate.
CREATE FUNCTION classroom_pending_stages(previous_scope jsonb, incoming_scope jsonb, handled_scope jsonb)
RETURNS jsonb LANGUAGE sql IMMUTABLE PARALLEL SAFE AS $$
    SELECT jsonb_object_agg(lesson, stages)
    FROM (
        SELECT part.key AS lesson, jsonb_agg(DISTINCT item.stage ORDER BY item.stage) AS stages
        FROM (VALUES (previous_scope), (incoming_scope)) AS scopes(data)
        CROSS JOIN LATERAL jsonb_each(scopes.data) AS part
        CROSS JOIN LATERAL jsonb_array_elements(part.value) AS item(stage)
        WHERE ((handled_scope -> part.key) @> jsonb_build_array(item.stage)) IS NOT TRUE
        GROUP BY part.key
    ) remaining
$$;

-- Preserve the same effective deadline already shown in legacy reports when
-- the expiry sweep ran late. Do not guess a former deadline after an extension.
UPDATE classroom_rights r
   SET finished_at = greatest(r.deadline,
        (CASE WHEN a.due_time IS NULL THEN (a.due+1)::timestamp ELSE a.due+a.due_time END)
            AT TIME ZONE 'Asia/Ho_Chi_Minh')
  FROM assignments a
 WHERE a.id=r.work_id AND r.end_reason='DEADLINE'
   AND r.finished_at > greatest(r.deadline,
        (CASE WHEN a.due_time IS NULL THEN (a.due+1)::timestamp ELSE a.due+a.due_time END)
            AT TIME ZONE 'Asia/Ho_Chi_Minh');
