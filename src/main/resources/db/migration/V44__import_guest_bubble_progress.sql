CREATE TABLE guest_bubble_transfers (
    trial_id UUID PRIMARY KEY,
    user_id VARCHAR(36) NOT NULL UNIQUE REFERENCES app_users(id) ON DELETE CASCADE,
    completed_levels INTEGER NOT NULL CHECK (completed_levels BETWEEN 0 AND 7)
);
