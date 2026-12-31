-- Claim a schedule once, independently of the number of people in its audience.
-- The claim, inbox rows and audit event commit in the same transaction.
CREATE TABLE maintenance_announcements (
    event_key text PRIMARY KEY,
    starts_at timestamptz NOT NULL,
    ends_at timestamptz NOT NULL,
    message text NOT NULL
);

-- V78 already invalidates progress and notifications. Invalidate the learner's
-- classrooms as well for a recorded stage or an improvement to an existing one.
CREATE TRIGGER game_classroom_receipt_added AFTER INSERT ON accepted_attempts
    FOR EACH ROW WHEN (NEW.assignment_id IS NOT NULL AND NEW.receipt_recorded)
    EXECUTE FUNCTION game_personal_change('false','false','true');
CREATE TRIGGER game_classroom_receipt_removed AFTER DELETE ON accepted_attempts
    FOR EACH ROW WHEN (OLD.assignment_id IS NOT NULL AND OLD.receipt_recorded)
    EXECUTE FUNCTION game_personal_change('false','false','true');
CREATE TRIGGER game_classroom_receipt_updated AFTER UPDATE ON accepted_attempts
    FOR EACH ROW WHEN ((OLD.assignment_id IS NOT NULL AND OLD.receipt_recorded
                        OR NEW.assignment_id IS NOT NULL AND NEW.receipt_recorded)
                       AND OLD IS DISTINCT FROM NEW)
    EXECUTE FUNCTION game_personal_change('false','false','true');

-- V90 can recover points from a verified terminal score without changing the
-- accepted receipt. Only invalidate classes for recipients using this fallback.
CREATE FUNCTION classroom_recovered_points_changed() RETURNS trigger
LANGUAGE plpgsql SET search_path FROM CURRENT AS $$
BEGIN
    PERFORM advance_game_user(a.user_id,false,false,true)
      FROM accepted_attempts a
     WHERE (a.user_id,a.client_attempt_id) IN
               ((OLD.user_id,OLD.client_attempt_id),(NEW.user_id,NEW.client_attempt_id))
       AND a.assignment_id IS NOT NULL AND a.receipt_recorded
       AND a.time_score IS NULL AND a.score IS NULL;
    RETURN NULL;
END $$;
CREATE TRIGGER game_classroom_fallback_added AFTER INSERT ON game_stage_scores
    FOR EACH ROW WHEN (NEW.terminal AND NOT NEW.ranked)
    EXECUTE FUNCTION classroom_recovered_points_changed();
CREATE TRIGGER game_classroom_fallback_removed AFTER DELETE ON game_stage_scores
    FOR EACH ROW WHEN (OLD.terminal AND NOT OLD.ranked)
    EXECUTE FUNCTION classroom_recovered_points_changed();
CREATE TRIGGER game_classroom_fallback_updated AFTER UPDATE ON game_stage_scores
    FOR EACH ROW WHEN ((OLD.terminal AND NOT OLD.ranked OR NEW.terminal AND NOT NEW.ranked)
                       AND OLD IS DISTINCT FROM NEW)
    EXECUTE FUNCTION classroom_recovered_points_changed();
