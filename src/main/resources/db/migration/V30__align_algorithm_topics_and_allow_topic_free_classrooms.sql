-- Align existing algorithm rows with the topic IDs used on the Unity map.
-- The seed catalog supplies the same IDs for rows created after Flyway runs.
UPDATE algorithms AS lesson
SET topic_id = game_topic.id
FROM (VALUES
  ('array', ARRAY[
    'linear', 'binary', 'bubble', 'selection', 'insertion', 'merge', 'quick', 'matrix', 'matrix-transpose', 'matrix-spiral', 'matrix-bfs', 'matrix-dfs'
  ]),
  ('linked', ARRAY[
    'linked-list', 'linked-traversal', 'linked-search', 'linked-insertion', 'linked-deletion', 'linked-reversal'
  ]),
  ('stack', ARRAY[
    'stack-push', 'stack-pop', 'stack-peek', 'stack'
  ]),
  ('queue', ARRAY[
    'queue-enqueue', 'queue-dequeue', 'queue-peek', 'queue'
  ]),
  ('tree', ARRAY[
    'tree-basics', 'tree-dfs', 'tree-bfs', 'bst-search', 'bst-insert', 'bst-delete', 'tree-traversal', 'bst'
  ]),
  ('graph', ARRAY[
    'graph-basics', 'bfs', 'dfs', 'dijkstra'
  ])
) AS game_topic(id, lesson_ids)
WHERE lesson.id = ANY(game_topic.lesson_ids)
  AND lesson.topic_id IS DISTINCT FROM game_topic.id;

-- Topic selection now belongs to the challenge set. Keep legacy values for history.
ALTER TABLE classrooms ALTER COLUMN topic_id DROP NOT NULL;
