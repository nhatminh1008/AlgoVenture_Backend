-- Drain pre-V56 backend instances before the new service starts Flyway.
LOCK TABLE email_registration_rate_limits, password_reset_rate_limits IN ACCESS EXCLUSIVE MODE;

CREATE TABLE auth_rate_limits (
    flow VARCHAR(16) NOT NULL CHECK (flow IN ('registration', 'password_reset')),
    window_start TIMESTAMPTZ NOT NULL,
    bucket_key VARCHAR(80) NOT NULL,
    attempts INTEGER NOT NULL CHECK (attempts > 0),
    PRIMARY KEY (flow, window_start, bucket_key)
);

INSERT INTO auth_rate_limits (flow, window_start, bucket_key, attempts)
SELECT 'registration', window_start, bucket_key, attempts FROM email_registration_rate_limits
UNION ALL
SELECT 'password_reset', window_start, bucket_key, attempts FROM password_reset_rate_limits;

DROP TABLE email_registration_rate_limits, password_reset_rate_limits;
