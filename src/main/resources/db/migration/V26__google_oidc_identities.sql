CREATE TABLE google_account_links (
    google_subject VARCHAR(255) PRIMARY KEY,
    user_id VARCHAR(36) NOT NULL UNIQUE REFERENCES app_users(id) ON DELETE CASCADE
);

CREATE TABLE google_oidc_challenges (
    nonce_hash VARCHAR(64) PRIMARY KEY,
    client_type VARCHAR(10) NOT NULL CHECK (client_type IN ('PORTAL', 'GAME')),
    browser_session_hash VARCHAR(64),
    expires_at TIMESTAMPTZ NOT NULL,
    CHECK ((client_type = 'PORTAL') = (browser_session_hash IS NOT NULL))
);

CREATE INDEX idx_google_oidc_challenges_expiration ON google_oidc_challenges (expires_at);
