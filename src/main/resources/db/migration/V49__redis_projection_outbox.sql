-- Additive projections only. PostgreSQL business data and historical migrations are unchanged.
CREATE SEQUENCE cache_projection_revision_seq;
CREATE TABLE leaderboard_outbox (
    user_id VARCHAR(36) PRIMARY KEY,
    revision BIGINT NOT NULL DEFAULT nextval('cache_projection_revision_seq'),
    created_at TIMESTAMPTZ NOT NULL DEFAULT clock_timestamp()
);
-- No FK: a deleted account must still be removed. Coalesce while Redis is disabled/down.
CREATE INDEX idx_leaderboard_outbox_created ON leaderboard_outbox(created_at);
CREATE FUNCTION mark_leaderboard_dirty(uid VARCHAR) RETURNS void LANGUAGE sql SET search_path FROM CURRENT AS $$
    INSERT INTO leaderboard_outbox(user_id) VALUES (uid)
    ON CONFLICT(user_id) DO UPDATE SET revision=nextval('cache_projection_revision_seq');
$$;
CREATE FUNCTION enqueue_leaderboard_change() RETURNS trigger LANGUAGE plpgsql SET search_path FROM CURRENT AS $$
BEGIN
    IF TG_TABLE_NAME = 'completion_records' THEN
        IF TG_OP <> 'INSERT' AND OLD.assignment_id IS NULL AND OLD.award_recorded THEN
            PERFORM mark_leaderboard_dirty(OLD.user_id);
        END IF;
        IF TG_OP <> 'DELETE' AND NEW.assignment_id IS NULL AND NEW.award_recorded
           AND (TG_OP <> 'UPDATE' OR ROW(NEW.user_id,NEW.lesson_id,NEW.stage,NEW.completed_at,NEW.assignment_id,NEW.award_recorded)
                IS DISTINCT FROM ROW(OLD.user_id,OLD.lesson_id,OLD.stage,OLD.completed_at,OLD.assignment_id,OLD.award_recorded)) THEN
            PERFORM mark_leaderboard_dirty(NEW.user_id);
        END IF;
    ELSE
        IF TG_OP = 'DELETE' THEN
            IF OLD.game_id IS NOT NULL THEN PERFORM mark_leaderboard_dirty(OLD.id); END IF;
        ELSIF TG_OP = 'INSERT' THEN
            IF NEW.game_id IS NOT NULL THEN PERFORM mark_leaderboard_dirty(NEW.id); END IF;
        ELSIF ROW(NEW.role,NEW.status,NEW.game_id,NEW.display_name,NEW.avatar,NEW.avatar_image)
             IS DISTINCT FROM ROW(OLD.role,OLD.status,OLD.game_id,OLD.display_name,OLD.avatar,OLD.avatar_image) THEN
            PERFORM mark_leaderboard_dirty(NEW.id);
        END IF;
    END IF;
    RETURN NULL;
END $$;
CREATE TRIGGER leaderboard_completion_change AFTER INSERT OR UPDATE OR DELETE
    ON completion_records FOR EACH ROW EXECUTE FUNCTION enqueue_leaderboard_change();
CREATE TRIGGER leaderboard_account_change AFTER INSERT OR UPDATE OR DELETE
    ON app_users FOR EACH ROW EXECUTE FUNCTION enqueue_leaderboard_change();
CREATE TABLE shared_cache_versions (
    domain VARCHAR(40) PRIMARY KEY,
    revision BIGINT NOT NULL DEFAULT 1 CHECK (revision>0)
);
INSERT INTO shared_cache_versions(domain) VALUES ('algorithms'),('features'),('settings'),('achievements');
CREATE FUNCTION advance_shared_cache_version() RETURNS trigger LANGUAGE plpgsql SET search_path FROM CURRENT AS $$
BEGIN
    UPDATE shared_cache_versions SET revision=revision+1 WHERE domain=TG_ARGV[0];
    RETURN NULL;
END $$;
CREATE TRIGGER algorithms_cache_version AFTER INSERT OR UPDATE OR DELETE OR TRUNCATE
    ON algorithms FOR EACH STATEMENT EXECUTE FUNCTION advance_shared_cache_version('algorithms');
CREATE TRIGGER features_cache_version AFTER INSERT OR UPDATE OR DELETE OR TRUNCATE
    ON feature_toggles FOR EACH STATEMENT EXECUTE FUNCTION advance_shared_cache_version('features');
CREATE TRIGGER settings_cache_version AFTER INSERT OR UPDATE OR DELETE OR TRUNCATE
    ON system_settings FOR EACH STATEMENT EXECUTE FUNCTION advance_shared_cache_version('settings');
CREATE TRIGGER achievements_cache_version AFTER INSERT OR UPDATE OR DELETE OR TRUNCATE
    ON achievement_availability FOR EACH STATEMENT EXECUTE FUNCTION advance_shared_cache_version('achievements');
