ALTER TABLE system_settings
    ADD COLUMN maintenance_reason VARCHAR(500),
    ADD COLUMN maintenance_started_at TIMESTAMPTZ,
    ADD COLUMN maintenance_estimated_end_at TIMESTAMPTZ,
    ADD COLUMN maintenance_updated_at TIMESTAMPTZ,
    ADD COLUMN maintenance_updated_by VARCHAR(36) REFERENCES app_users(id);
