CREATE TABLE lesson_completion_receipts (
  user_id VARCHAR(36) NOT NULL REFERENCES app_users(id),
  client_attempt_id VARCHAR(36) NOT NULL,
  lesson_id VARCHAR(50) NOT NULL REFERENCES algorithms(id),
  stage INTEGER NOT NULL CHECK (stage BETWEEN 1 AND 3),
  assignment_id VARCHAR(36) REFERENCES assignments(id),
  PRIMARY KEY (user_id, client_attempt_id)
);
