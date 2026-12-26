-- Issuing a challenge can consume a classroom attempt before the first event upload.
-- On the map only selectionStarted depends on issuance alone.
CREATE TRIGGER game_sync_assignment_issued AFTER INSERT ON game_challenges
    FOR EACH ROW WHEN (NEW.assignment_id IS NOT NULL)
    EXECUTE FUNCTION game_personal_change('false','false','true');
CREATE TRIGGER game_sync_assignment_removed AFTER DELETE ON game_challenges
    FOR EACH ROW WHEN (OLD.assignment_id IS NOT NULL)
    EXECUTE FUNCTION game_personal_change('false','false','true');
CREATE TRIGGER game_sync_selection_issued AFTER INSERT ON game_challenges
    FOR EACH ROW WHEN (NEW.assignment_id IS NULL AND NEW.lesson_id='selection')
    EXECUTE FUNCTION game_personal_change('true','false','false');
CREATE TRIGGER game_sync_selection_removed AFTER DELETE ON game_challenges
    FOR EACH ROW WHEN (OLD.assignment_id IS NULL AND OLD.lesson_id='selection')
    EXECUTE FUNCTION game_personal_change('true','false','false');
