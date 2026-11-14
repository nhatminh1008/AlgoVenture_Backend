UPDATE app_users SET status = 2, auth_version = auth_version + 1 WHERE status = 1;

ALTER TABLE app_users DROP CONSTRAINT app_users_status_check;
ALTER TABLE app_users ADD CONSTRAINT app_users_status_check CHECK (status IN (0, 2, 3));

ALTER TABLE system_settings ADD COLUMN topic_names TEXT NOT NULL DEFAULT '{}';
