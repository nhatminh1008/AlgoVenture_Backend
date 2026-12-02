CREATE TABLE classroom_join_codes (
    code varchar(8) PRIMARY KEY CHECK (code ~ '^[A-Z0-9]{8}$'),
    classroom_id varchar(36) NOT NULL REFERENCES classrooms(id) ON DELETE CASCADE,
    issued_at timestamptz,
    expires_at timestamptz NOT NULL
);

-- Reserve the former codes so new invitations cannot reuse them.
INSERT INTO classroom_join_codes (code, classroom_id, expires_at)
SELECT invite_code, id, TIMESTAMPTZ '1970-01-01 00:00:00+00'
FROM classrooms;

CREATE INDEX classroom_join_codes_latest ON classroom_join_codes (classroom_id, issued_at DESC)
    WHERE issued_at IS NOT NULL;

ALTER TABLE classrooms ALTER COLUMN invite_code DROP NOT NULL;
