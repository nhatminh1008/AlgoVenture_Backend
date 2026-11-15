ALTER TABLE app_users ADD COLUMN google_subject VARCHAR(255);
ALTER TABLE app_users ADD CONSTRAINT uq_app_users_google_subject UNIQUE (google_subject);
