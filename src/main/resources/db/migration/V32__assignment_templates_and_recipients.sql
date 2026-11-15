CREATE TABLE assignment_templates (
  id VARCHAR(36) PRIMARY KEY,
  instructor_id VARCHAR(36) NOT NULL REFERENCES app_users(id),
  title VARCHAR(100) NOT NULL,
  description VARCHAR(1000) NOT NULL,
  locked_at TIMESTAMP WITH TIME ZONE
);
CREATE INDEX idx_assignment_templates_instructor ON assignment_templates(instructor_id);

CREATE TABLE assignment_template_algorithms (
  assignment_template_id VARCHAR(36) NOT NULL REFERENCES assignment_templates(id) ON DELETE CASCADE,
  algorithm_id VARCHAR(50) NOT NULL REFERENCES algorithms(id),
  sort_order SMALLINT NOT NULL,
  config_json TEXT NOT NULL DEFAULT '{}',
  configured BOOLEAN NOT NULL,
  PRIMARY KEY (assignment_template_id, algorithm_id)
);

ALTER TABLE assignments ADD COLUMN assignment_template_id VARCHAR(36) REFERENCES assignment_templates(id);
ALTER TABLE assignments ADD COLUMN delivery_request_id UUID UNIQUE;

INSERT INTO assignment_templates(id, instructor_id, title, description, locked_at)
SELECT assignment.id, classroom.instructor_id, assignment.title, assignment.description,
       CASE WHEN assignment.status <> 'Draft' THEN CURRENT_TIMESTAMP END
FROM assignments assignment JOIN classrooms classroom ON classroom.id = assignment.class_id;

INSERT INTO assignment_template_algorithms(assignment_template_id, algorithm_id, sort_order, config_json, configured)
SELECT assignment_id, lesson_id, sort_order, config_json, configured FROM assignment_lessons;

UPDATE assignments SET assignment_template_id = id;
ALTER TABLE assignments ALTER COLUMN assignment_template_id SET NOT NULL;
CREATE INDEX idx_assignments_template ON assignments(assignment_template_id);

CREATE TABLE assignment_recipients (
  assignment_id VARCHAR(36) NOT NULL REFERENCES assignments(id) ON DELETE CASCADE,
  user_id VARCHAR(36) NOT NULL REFERENCES app_users(id),
  PRIMARY KEY (assignment_id, user_id)
);
CREATE INDEX idx_assignment_recipients_user ON assignment_recipients(user_id, assignment_id);

INSERT INTO assignment_recipients(assignment_id, user_id)
SELECT assignment.id, enrollment.user_id
FROM assignments assignment JOIN enrollments enrollment ON enrollment.class_id = assignment.class_id
WHERE assignment.status <> 'Draft';

DROP TABLE assignment_lessons;

ALTER TABLE accepted_attempts DROP CONSTRAINT ck_accepted_attempt_practice_time;
ALTER TABLE accepted_attempts ADD CONSTRAINT ck_accepted_attempt_practice_time CHECK (
  (practice_event_id IS NULL AND (completed_at IS NULL OR (assignment_id IS NOT NULL AND receipt_recorded)))
  OR (practice_event_id IS NOT NULL AND completed_at IS NOT NULL)
);
