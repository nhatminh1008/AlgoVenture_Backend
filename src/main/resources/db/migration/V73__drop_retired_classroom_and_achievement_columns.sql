LOCK TABLE classrooms, game_challenges IN ACCESS EXCLUSIVE MODE;

DO $$
BEGIN
    IF EXISTS (
        SELECT 1 FROM classrooms classroom
        WHERE classroom.invite_code IS NOT NULL
          AND NOT EXISTS (
              SELECT 1 FROM classroom_join_codes reserved
              WHERE reserved.code = classroom.invite_code
                AND reserved.classroom_id = classroom.id
          )
    ) THEN
        RAISE EXCEPTION 'V73 cannot retire an invitation code that has not been reserved';
    END IF;

    IF EXISTS (SELECT 1 FROM game_challenges WHERE achievement_revision <> 0) THEN
        RAISE EXCEPTION 'V73 cannot retire a nonzero historical achievement revision';
    END IF;
END;
$$;

-- PostgreSQL also removes the index belonging to the retired invitation column.
ALTER TABLE classrooms DROP COLUMN invite_code;
ALTER TABLE game_challenges DROP COLUMN achievement_revision;
