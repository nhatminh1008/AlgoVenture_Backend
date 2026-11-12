CREATE TABLE assignment_lessons (
  assignment_id VARCHAR(36) NOT NULL REFERENCES assignments(id) ON DELETE CASCADE,
  lesson_id VARCHAR(50) NOT NULL REFERENCES algorithms(id),
  sort_order SMALLINT NOT NULL,
  config_json TEXT NOT NULL DEFAULT '{}',
  PRIMARY KEY (assignment_id, lesson_id)
);

CREATE TABLE assignment_progress (
  assignment_id VARCHAR(36) NOT NULL REFERENCES assignments(id) ON DELETE CASCADE,
  user_id VARCHAR(36) NOT NULL REFERENCES app_users(id) ON DELETE CASCADE,
  lesson_id VARCHAR(50) NOT NULL REFERENCES algorithms(id),
  status VARCHAR(20) NOT NULL CHECK (status IN ('completed')),
  completed_at TIMESTAMP WITH TIME ZONE NOT NULL DEFAULT CURRENT_TIMESTAMP,
  PRIMARY KEY (assignment_id, user_id, lesson_id)
);

INSERT INTO assignment_lessons(assignment_id,lesson_id,sort_order,config_json)
SELECT a.id,lesson.lesson_id,lesson.sort_order,
       COALESCE(a.lesson_configs::jsonb -> lesson.lesson_id, '{}'::jsonb)::text
FROM assignments a
CROSS JOIN LATERAL jsonb_array_elements_text(a.lesson_ids::jsonb) WITH ORDINALITY AS lesson(lesson_id,sort_order)
WHERE EXISTS (SELECT 1 FROM algorithms algorithm WHERE algorithm.id=lesson.lesson_id)
  AND NOT EXISTS (
    SELECT 1 FROM assignment_lessons assigned
    WHERE assigned.assignment_id=a.id AND assigned.lesson_id=lesson.lesson_id
  );

INSERT INTO assignment_progress(assignment_id,user_id,lesson_id,status,completed_at)
SELECT assignment_id,user_id,lesson_id,'completed',completed_at FROM assignment_completions
WHERE EXISTS (SELECT 1 FROM assignment_lessons lesson
              WHERE lesson.assignment_id=assignment_completions.assignment_id
                AND lesson.lesson_id=assignment_completions.lesson_id)
  AND NOT EXISTS (
    SELECT 1 FROM assignment_progress progress
    WHERE progress.assignment_id=assignment_completions.assignment_id
      AND progress.user_id=assignment_completions.user_id
      AND progress.lesson_id=assignment_completions.lesson_id
  );

CREATE INDEX idx_assignment_progress_user ON assignment_progress(user_id, assignment_id);
