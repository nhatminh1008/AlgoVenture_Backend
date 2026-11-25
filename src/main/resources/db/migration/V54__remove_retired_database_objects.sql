-- V45 removed the trigger when achievements switched to a fixed catalog.
DROP FUNCTION snapshot_achievement_rules();

-- The primary key (user_id, activity_date) supports per-user chronological reads.
DROP INDEX idx_learner_activity_days_user_date;
