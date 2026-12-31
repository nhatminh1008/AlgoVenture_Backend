-- Keep the device cutoff authoritative while an earlier upload is verified.
-- Existing decisions and notifications have already been finalized.
ALTER TABLE classroom_rights ADD COLUMN settle_device boolean NOT NULL DEFAULT false;
CREATE INDEX classroom_device_settlements ON classroom_rights (work_id, user_id)
    WHERE settle_device;
