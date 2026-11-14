CREATE TABLE email_registrations (
    id UUID PRIMARY KEY,
    email VARCHAR(254) NOT NULL UNIQUE,
    otp_mac VARCHAR(64) NOT NULL,
    link_hash VARCHAR(64) NOT NULL,
    issued_at TIMESTAMPTZ NOT NULL,
    expires_at TIMESTAMPTZ NOT NULL,
    failed_attempts INTEGER NOT NULL DEFAULT 0 CHECK (failed_attempts BETWEEN 0 AND 5),
    verified_at TIMESTAMPTZ
);

CREATE INDEX idx_email_registrations_expires ON email_registrations (expires_at);

CREATE TABLE email_registration_rate_limits (
    window_start TIMESTAMPTZ NOT NULL,
    bucket_key VARCHAR(80) NOT NULL,
    attempts INTEGER NOT NULL CHECK (attempts > 0),
    PRIMARY KEY (window_start, bucket_key)
);
