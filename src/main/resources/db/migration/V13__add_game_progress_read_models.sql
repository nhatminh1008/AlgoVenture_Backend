CREATE TABLE lesson_progress (
  user_id VARCHAR(36) NOT NULL REFERENCES app_users(id) ON DELETE CASCADE,
  lesson_id VARCHAR(50) NOT NULL REFERENCES algorithms(id),
  highest_stage INTEGER NOT NULL DEFAULT 0 CHECK (highest_stage >= 0),
  status VARCHAR(20) NOT NULL DEFAULT 'in_progress' CHECK (status IN ('in_progress', 'completed')),
  first_completed_at TIMESTAMP WITH TIME ZONE,
  last_completed_at TIMESTAMP WITH TIME ZONE,
  PRIMARY KEY (user_id, lesson_id)
);

CREATE TABLE learner_activity_days (
  user_id VARCHAR(36) NOT NULL REFERENCES app_users(id) ON DELETE CASCADE,
  activity_date DATE NOT NULL,
  first_activity_at TIMESTAMP WITH TIME ZONE NOT NULL,
  last_activity_at TIMESTAMP WITH TIME ZONE NOT NULL,
  PRIMARY KEY (user_id, activity_date)
);

WITH grouped_progress AS (
  SELECT user_id, lesson_id, MAX(stage) AS highest_stage,
         MIN(completed_at) AS first_completed_at,
         MAX(completed_at) AS last_completed_at
  FROM lesson_completions
  GROUP BY user_id, lesson_id
)
INSERT INTO lesson_progress(user_id, lesson_id, highest_stage, status, first_completed_at, last_completed_at)
SELECT grouped_progress.user_id, grouped_progress.lesson_id, grouped_progress.highest_stage,
       'completed', grouped_progress.first_completed_at, grouped_progress.last_completed_at
FROM grouped_progress
WHERE NOT EXISTS (
  SELECT 1 FROM lesson_progress progress
  WHERE progress.user_id = grouped_progress.user_id
    AND progress.lesson_id = grouped_progress.lesson_id
);

WITH grouped_activity AS (
  SELECT user_id,
         (completed_at AT TIME ZONE 'Asia/Ho_Chi_Minh')::date AS activity_date,
         MIN(completed_at) AS first_activity_at,
         MAX(completed_at) AS last_activity_at
  FROM practice_events
  GROUP BY user_id, (completed_at AT TIME ZONE 'Asia/Ho_Chi_Minh')::date
)
INSERT INTO learner_activity_days(user_id, activity_date, first_activity_at, last_activity_at)
SELECT grouped_activity.user_id, grouped_activity.activity_date,
       grouped_activity.first_activity_at, grouped_activity.last_activity_at
FROM grouped_activity
WHERE NOT EXISTS (
  SELECT 1 FROM learner_activity_days activity
  WHERE activity.user_id = grouped_activity.user_id
    AND activity.activity_date = grouped_activity.activity_date
);

CREATE INDEX idx_lesson_progress_user ON lesson_progress(user_id, status);
CREATE INDEX idx_learner_activity_days_user_date ON learner_activity_days(user_id, activity_date DESC);
