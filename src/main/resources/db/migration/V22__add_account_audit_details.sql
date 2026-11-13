ALTER TABLE audit_events
  ADD COLUMN target_account_id VARCHAR(36),
  ADD COLUMN changed_fields VARCHAR(255);
