ALTER TABLE audit_events
    ADD COLUMN previous_role SMALLINT,
    ADD COLUMN requested_role SMALLINT,
    ADD COLUMN source VARCHAR(32),
    ADD COLUMN outcome VARCHAR(16),
    ADD CONSTRAINT ck_audit_events_role_change_outcome CHECK (outcome IN ('SUCCESS', 'REJECTED'));
