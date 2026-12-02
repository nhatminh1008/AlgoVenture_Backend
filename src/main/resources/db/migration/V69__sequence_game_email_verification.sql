ALTER TABLE game_credential_challenges
    ADD COLUMN current_verified_at TIMESTAMPTZ,
    DROP CONSTRAINT game_credential_challenges_check;

ALTER TABLE game_credential_challenges
    ADD CONSTRAINT game_credential_challenges_email_state_check
        CHECK ((purpose = 'email' AND password_grant_hash IS NULL AND (new_email IS NULL) = (new_code_mac IS NULL))
            OR (purpose = 'password' AND new_email IS NULL AND new_code_mac IS NULL AND current_verified_at IS NULL));
