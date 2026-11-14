ALTER TABLE password_reset_tokens ADD COLUMN otp_grant BOOLEAN NOT NULL DEFAULT FALSE;

CREATE TABLE password_reset_otps (
    user_id VARCHAR(36) PRIMARY KEY REFERENCES app_users(id) ON DELETE CASCADE,
    code_mac VARCHAR(64) NOT NULL,
    account_version BIGINT NOT NULL,
    issued_at TIMESTAMPTZ NOT NULL,
    expires_at TIMESTAMPTZ NOT NULL,
    window_started_at TIMESTAMPTZ NOT NULL,
    sent_in_window INTEGER NOT NULL CHECK (sent_in_window BETWEEN 1 AND 5),
    failed_attempts INTEGER NOT NULL CHECK (failed_attempts BETWEEN 0 AND 5),
    verified_at TIMESTAMPTZ
);
