CREATE TABLE quiz_templates (
    id VARCHAR(36) PRIMARY KEY,
    instructor_id VARCHAR(36) NOT NULL REFERENCES app_users(id),
    title VARCHAR(100) NOT NULL,
    description VARCHAR(1000) NOT NULL,
    questions TEXT NOT NULL,
    locked_at TIMESTAMP WITH TIME ZONE,
    archived_at TIMESTAMP WITH TIME ZONE
);
CREATE INDEX idx_quiz_templates_instructor ON quiz_templates(instructor_id);

ALTER TABLE quizzes ADD COLUMN quiz_template_id VARCHAR(36) REFERENCES quiz_templates(id);
CREATE INDEX idx_quizzes_template ON quizzes(quiz_template_id);

-- A draft has no student attempts. Reuse its ID for instructor bookmarks.
INSERT INTO quiz_templates(id, instructor_id, title, description, questions)
SELECT quiz.id, classroom.instructor_id, quiz.title, quiz.description, quiz.questions
FROM quizzes quiz
JOIN classrooms classroom ON classroom.id = quiz.class_id
WHERE quiz.status = 'Draft' AND quiz.archived_at IS NULL
  AND NOT EXISTS (SELECT 1 FROM quiz_attempts attempt WHERE attempt.quiz_id = quiz.id);

UPDATE quizzes quiz SET archived_at = CURRENT_TIMESTAMP
FROM quiz_templates template WHERE template.id = quiz.id;
