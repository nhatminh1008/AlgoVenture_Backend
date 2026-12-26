-- These counters are committed or rolled back with the change they describe.
-- Missing rows mean version 1 (user) or 0 (room), so no backfill is necessary.
CREATE TABLE game_user_versions (
    user_id VARCHAR(36) PRIMARY KEY REFERENCES app_users(id) ON DELETE CASCADE,
    progress BIGINT NOT NULL DEFAULT 1,
    notifications BIGINT NOT NULL DEFAULT 1,
    classrooms BIGINT NOT NULL DEFAULT 1
);
CREATE TABLE game_class_versions (
    class_id VARCHAR(36) PRIMARY KEY REFERENCES classrooms(id) ON DELETE CASCADE,
    revision BIGINT NOT NULL
);
CREATE INDEX idx_enrollments_user_room ON enrollments(user_id, class_id);

CREATE FUNCTION advance_game_user(uid VARCHAR, prog BOOLEAN, notices BOOLEAN, rooms BOOLEAN)
RETURNS void LANGUAGE sql SET search_path FROM CURRENT AS $$
    INSERT INTO game_user_versions(user_id, progress, notifications, classrooms)
        SELECT id, 1 + prog::int, 1 + notices::int, 1 + rooms::int FROM app_users WHERE id=uid
        ON CONFLICT(user_id) DO UPDATE SET
            progress = game_user_versions.progress + prog::int,
            notifications = game_user_versions.notifications + notices::int,
            classrooms = game_user_versions.classrooms + rooms::int;
$$;

CREATE FUNCTION game_personal_change() RETURNS trigger LANGUAGE plpgsql SET search_path FROM CURRENT AS $$
DECLARE
    prog BOOLEAN := TG_ARGV[0]::boolean;
    notices BOOLEAN := TG_ARGV[1]::boolean;
    rooms BOOLEAN := TG_ARGV[2]::boolean;
BEGIN
    IF TG_OP='DELETE' OR (TG_OP='UPDATE' AND OLD.user_id IS DISTINCT FROM NEW.user_id) THEN
        PERFORM advance_game_user(OLD.user_id, prog, notices, rooms);
    END IF;
    IF TG_OP<>'DELETE' THEN
        PERFORM advance_game_user(NEW.user_id, prog, notices, rooms);
    END IF;
    RETURN NULL;
END $$;

-- Personal changes affect only the owning user. No triggers on learning_interactions,
-- and no invalidation when an upload only appends events to an in-progress attempt.
CREATE TRIGGER game_sync_attempt AFTER INSERT OR DELETE ON learning_attempts
    FOR EACH ROW EXECUTE FUNCTION game_personal_change('true','true','false');
CREATE TRIGGER game_sync_attempt_result AFTER UPDATE OF status, bubble_next_action_json ON learning_attempts
    FOR EACH ROW WHEN (OLD.status IS DISTINCT FROM NEW.status OR
                       OLD.bubble_next_action_json IS DISTINCT FROM NEW.bubble_next_action_json)
    EXECUTE FUNCTION game_personal_change('true','true','false');
CREATE TRIGGER game_sync_lesson_progress AFTER INSERT OR UPDATE OR DELETE ON lesson_progress
    FOR EACH ROW EXECUTE FUNCTION game_personal_change('true','false','false');
CREATE TRIGGER game_sync_activity_day AFTER INSERT OR DELETE ON learner_activity_days
    FOR EACH ROW EXECUTE FUNCTION game_personal_change('true','false','false');
CREATE TRIGGER game_sync_map_progress AFTER INSERT OR UPDATE OR DELETE ON game_map_courses
    FOR EACH ROW EXECUTE FUNCTION game_personal_change('true','false','false');
CREATE TRIGGER game_sync_guest_progress AFTER INSERT OR UPDATE OR DELETE ON guest_bubble_transfers
    FOR EACH ROW EXECUTE FUNCTION game_personal_change('true','false','false');
CREATE TRIGGER game_sync_score AFTER INSERT OR UPDATE OR DELETE ON game_stage_scores
    FOR EACH ROW EXECUTE FUNCTION game_personal_change('true','false','false');
CREATE TRIGGER game_sync_receipt AFTER INSERT OR UPDATE OR DELETE ON accepted_attempts
    FOR EACH ROW EXECUTE FUNCTION game_personal_change('true','true','false');
CREATE TRIGGER game_sync_award AFTER INSERT OR UPDATE OR DELETE ON player_achievements
    FOR EACH ROW EXECUTE FUNCTION game_personal_change('true','false','false');
CREATE TRIGGER game_sync_completion AFTER INSERT OR UPDATE OR DELETE ON completion_records
    FOR EACH ROW EXECUTE FUNCTION game_personal_change('true','true','true');
CREATE TRIGGER game_sync_quiz_attempt AFTER INSERT OR UPDATE OR DELETE ON quiz_attempts
    FOR EACH ROW EXECUTE FUNCTION game_personal_change('true','true','true');
CREATE TRIGGER game_sync_enrollment AFTER INSERT OR UPDATE OR DELETE ON enrollments
    FOR EACH ROW EXECUTE FUNCTION game_personal_change('true','true','true');
CREATE TRIGGER game_sync_challenge_recipient AFTER INSERT OR UPDATE OR DELETE ON assignment_recipients
    FOR EACH ROW EXECUTE FUNCTION game_personal_change('false','true','true');
CREATE TRIGGER game_sync_quiz_recipient AFTER INSERT OR UPDATE OR DELETE ON quiz_recipients
    FOR EACH ROW EXECUTE FUNCTION game_personal_change('false','true','true');

-- A class-wide change updates a single counter even for a class of thousands.
CREATE FUNCTION advance_game_class(cid VARCHAR) RETURNS void LANGUAGE sql SET search_path FROM CURRENT AS $$
    INSERT INTO game_class_versions(class_id, revision)
        SELECT id, 1 FROM classrooms WHERE id=cid
        ON CONFLICT(class_id) DO UPDATE SET revision = game_class_versions.revision + 1;
$$;
CREATE FUNCTION game_delivery_change() RETURNS trigger LANGUAGE plpgsql SET search_path FROM CURRENT AS $$
BEGIN
    IF TG_OP='DELETE' OR (TG_OP='UPDATE' AND OLD.class_id IS DISTINCT FROM NEW.class_id) THEN
        PERFORM advance_game_class(OLD.class_id);
    END IF;
    IF TG_OP<>'DELETE' THEN
        PERFORM advance_game_class(NEW.class_id);
    END IF;
    RETURN NULL;
END $$;
CREATE TRIGGER game_sync_assignment AFTER INSERT OR UPDATE OR DELETE ON assignments
    FOR EACH ROW EXECUTE FUNCTION game_delivery_change();
CREATE TRIGGER game_sync_quiz AFTER INSERT OR UPDATE OR DELETE ON quizzes
    FOR EACH ROW EXECUTE FUNCTION game_delivery_change();

CREATE FUNCTION game_class_change_http() RETURNS trigger LANGUAGE plpgsql SET search_path FROM CURRENT AS $$
BEGIN
    -- Enrollments cascade on delete, so former learners receive a personal change too.
    IF TG_OP='DELETE' OR (TG_OP='UPDATE' AND OLD.instructor_id IS DISTINCT FROM NEW.instructor_id) THEN
        PERFORM advance_game_user(OLD.instructor_id, false, true, true);
    END IF;
    IF TG_OP='INSERT' OR (TG_OP='UPDATE' AND OLD.instructor_id IS DISTINCT FROM NEW.instructor_id) THEN
        PERFORM advance_game_user(NEW.instructor_id, false, true, true);
    END IF;
    IF TG_OP='UPDATE' THEN
        PERFORM advance_game_class(NEW.id);
    END IF;
    RETURN NULL;
END $$;
CREATE TRIGGER game_sync_class AFTER INSERT OR UPDATE OR DELETE ON classrooms
    FOR EACH ROW EXECUTE FUNCTION game_class_change_http();

CREATE FUNCTION game_profile_change() RETURNS trigger LANGUAGE plpgsql SET search_path FROM CURRENT AS $$
BEGIN
    IF OLD.name IS DISTINCT FROM NEW.name THEN
        PERFORM advance_game_class(id) FROM classrooms WHERE instructor_id=NEW.id ORDER BY id;
    END IF;
    IF ROW(OLD.game_id, OLD.display_name, OLD.avatar, OLD.avatar_image)
        IS DISTINCT FROM ROW(NEW.game_id, NEW.display_name, NEW.avatar, NEW.avatar_image) THEN
        PERFORM advance_game_user(NEW.id, true, false, false);
    END IF;
    RETURN NULL;
END $$;
CREATE TRIGGER game_sync_profile AFTER UPDATE OF name, game_id, display_name, avatar, avatar_image ON app_users
    FOR EACH ROW EXECUTE FUNCTION game_profile_change();
