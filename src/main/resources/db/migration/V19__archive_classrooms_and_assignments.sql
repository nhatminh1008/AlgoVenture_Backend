ALTER TABLE classrooms ADD COLUMN archived_at TIMESTAMP WITH TIME ZONE;
ALTER TABLE assignments ADD COLUMN archived_at TIMESTAMP WITH TIME ZONE;
ALTER TABLE quizzes ADD COLUMN archived_at TIMESTAMP WITH TIME ZONE;

ALTER TABLE classrooms DROP CONSTRAINT classrooms_instructor_id_name_key_key;
CREATE UNIQUE INDEX uq_active_classroom_instructor_name
    ON classrooms(instructor_id, name_key) WHERE archived_at IS NULL;
