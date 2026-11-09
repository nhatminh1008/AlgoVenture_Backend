-- Preserve existing values and allow the soft-delete state on deployed PostgreSQL databases.
ALTER TABLE app_users DROP CONSTRAINT IF EXISTS app_users_status_check;
ALTER TABLE app_users
  ADD CONSTRAINT app_users_status_check
  CHECK (status IN ('Active', 'Pending', 'Suspended', 'Deactive'));
