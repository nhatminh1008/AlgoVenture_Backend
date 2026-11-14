CREATE TABLE password_reset_rate_limits (
    window_start TIMESTAMPTZ NOT NULL,
    bucket_key VARCHAR(80) NOT NULL,
    attempts INTEGER NOT NULL CHECK (attempts > 0),
    PRIMARY KEY (window_start, bucket_key)
);
