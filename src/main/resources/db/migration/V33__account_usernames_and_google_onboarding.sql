ALTER TABLE app_users ADD COLUMN username VARCHAR(30);
ALTER TABLE app_users ADD CONSTRAINT uq_app_users_username UNIQUE (username);
ALTER TABLE app_users ADD CONSTRAINT ck_app_users_username CHECK (username ~ '^[a-z0-9][a-z0-9_.-]{2,29}$');

CREATE TABLE google_onboarding_grants (
    token_hash CHAR(64) PRIMARY KEY,
    google_subject VARCHAR(255) NOT NULL,
    email VARCHAR(254) NOT NULL,
    portal BOOLEAN NOT NULL,
    expires_at TIMESTAMP WITH TIME ZONE NOT NULL
);
CREATE INDEX idx_google_onboarding_expiry ON google_onboarding_grants (expires_at);
