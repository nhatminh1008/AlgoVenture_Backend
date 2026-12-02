ALTER TABLE auth_rate_limits DROP CONSTRAINT auth_rate_limits_flow_check;
ALTER TABLE auth_rate_limits ADD CONSTRAINT auth_rate_limits_flow_check
    CHECK (flow IN ('registration', 'password_reset', 'game_credentials'));

CREATE TABLE game_credential_challenges (
    user_id VARCHAR(36) NOT NULL REFERENCES app_users(id) ON DELETE CASCADE,
    purpose VARCHAR(8) NOT NULL CHECK (purpose IN ('email', 'password')),
    challenge_id UUID NOT NULL,
    session_hash VARCHAR(64) NOT NULL,
    account_version BIGINT NOT NULL,
    new_email VARCHAR(254),
    current_code_mac VARCHAR(64) NOT NULL,
    new_code_mac VARCHAR(64),
    password_grant_hash VARCHAR(64),
    issued_at TIMESTAMPTZ NOT NULL,
    expires_at TIMESTAMPTZ NOT NULL,
    failed_attempts INTEGER NOT NULL DEFAULT 0 CHECK (failed_attempts BETWEEN 0 AND 5),
    PRIMARY KEY (user_id, purpose),
    CHECK ((purpose = 'email' AND new_email IS NOT NULL AND new_code_mac IS NOT NULL AND password_grant_hash IS NULL)
        OR (purpose = 'password' AND new_email IS NULL AND new_code_mac IS NULL))
);
