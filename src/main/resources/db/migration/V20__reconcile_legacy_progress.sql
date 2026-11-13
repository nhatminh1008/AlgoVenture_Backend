-- Linked lesson completion is based on the three recorded stages, not on practice retries.
-- Keep the evidence in lesson_completions and rebuild only its read model.
WITH linked_progress AS (
  SELECT user_id, lesson_id,
         COALESCE(MAX(stage) FILTER (WHERE stage IN (1, 2, 3)), 0) AS highest_stage,
         CASE WHEN COUNT(*) FILTER (WHERE stage IN (1, 2, 3)) = 3
              THEN MAX(completed_at) FILTER (WHERE stage IN (1, 2, 3)) END AS completed_at
  FROM lesson_completions
  WHERE lesson_id LIKE 'linked-%'
  GROUP BY user_id, lesson_id
)
INSERT INTO lesson_progress AS current_progress
  (user_id, lesson_id, highest_stage, status, first_completed_at, last_completed_at)
SELECT user_id, lesson_id, highest_stage,
       CASE WHEN completed_at IS NULL THEN 'in_progress' ELSE 'completed' END,
       completed_at, completed_at
FROM linked_progress
ON CONFLICT (user_id, lesson_id) DO UPDATE
SET highest_stage = EXCLUDED.highest_stage,
    status = EXCLUDED.status,
    first_completed_at = EXCLUDED.first_completed_at,
    last_completed_at = EXCLUDED.last_completed_at
WHERE (current_progress.highest_stage, current_progress.status,
       current_progress.first_completed_at, current_progress.last_completed_at)
   IS DISTINCT FROM
      (EXCLUDED.highest_stage, EXCLUDED.status, EXCLUDED.first_completed_at, EXCLUDED.last_completed_at);

-- V9/V10 already changed the assignment JSON. V16 skipped replacement IDs
-- absent from the catalog because SeedData runs after Flyway.
INSERT INTO algorithms (id, topic_id, name, difficulty, status, config)
SELECT replacement.id, 'data-structures', replacement.name, 'Easy', 'Published',
       '{"timeLimit":300,"starThresholds":[100,200,300],"hintsAllowed":true,"prerequisites":[]}'
FROM (VALUES
  ('stack-push', 'Stack · Push'),
  ('stack-pop', 'Stack · Pop'),
  ('stack-peek', 'Stack · Peek'),
  ('queue-enqueue', 'Queue · Enqueue'),
  ('queue-dequeue', 'Queue · Dequeue'),
  ('queue-peek', 'Queue · Peek'),
  ('tree-dfs', 'Tree DFS'),
  ('tree-bfs', 'Tree BFS')
) AS replacement(id, name)
WHERE EXISTS (
  SELECT 1 FROM assignments WHERE lesson_ids::jsonb ? replacement.id
)
ON CONFLICT (id) DO NOTHING;

-- Assignments and their original completions remain the sources for these projections.
-- Fill missing rows without replacing recorded progress or awarding new completions.
INSERT INTO assignment_lessons (assignment_id, lesson_id, sort_order, config_json)
SELECT DISTINCT ON (assignment.id, lesson.id)
       assignment.id, lesson.id, lesson.position,
       COALESCE(assignment.lesson_configs::jsonb -> lesson.id, '{}'::jsonb)::text
FROM assignments assignment
CROSS JOIN LATERAL jsonb_array_elements_text(assignment.lesson_ids::jsonb)
  WITH ORDINALITY AS lesson(id, position)
JOIN algorithms algorithm ON algorithm.id = lesson.id
ORDER BY assignment.id, lesson.id, lesson.position
ON CONFLICT (assignment_id, lesson_id) DO NOTHING;

INSERT INTO assignment_progress (assignment_id, user_id, lesson_id, status, completed_at)
SELECT completion.assignment_id, completion.user_id, completion.lesson_id, 'completed', completion.completed_at
FROM assignment_completions completion
JOIN assignment_lessons lesson
  ON lesson.assignment_id = completion.assignment_id AND lesson.lesson_id = completion.lesson_id
JOIN assignments assignment
  ON assignment.id = completion.assignment_id AND assignment.lesson_ids::jsonb ? completion.lesson_id
ON CONFLICT (assignment_id, user_id, lesson_id) DO NOTHING;
