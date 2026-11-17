LOCK TABLE assignment_templates IN SHARE ROW EXCLUSIVE MODE;

CREATE FUNCTION assignment_template_title_key(value TEXT) RETURNS TEXT
LANGUAGE SQL IMMUTABLE STRICT PARALLEL SAFE
RETURN lower(regexp_replace(value COLLATE "und-x-icu", '^[[:space:]]+|[[:space:]]+$', '', 'g'));

UPDATE assignment_templates
SET title = regexp_replace(title COLLATE "und-x-icu", '^[[:space:]]+|[[:space:]]+$', '', 'g')
WHERE archived_at IS NULL AND title ~ ('^[[:space:]]|[[:space:]]$' COLLATE "und-x-icu");

DO $$
DECLARE
  duplicate RECORD;
  number INTEGER;
  suffix TEXT;
  candidate TEXT;
BEGIN
  FOR duplicate IN
    SELECT id, instructor_id, title FROM (
      SELECT id, instructor_id, title, row_number() OVER (
        PARTITION BY instructor_id, assignment_template_title_key(title)
        ORDER BY locked_at ASC NULLS LAST, id
      ) AS position
      FROM assignment_templates WHERE archived_at IS NULL
    ) ranked WHERE position > 1 ORDER BY instructor_id, title, id
  LOOP
    number := 2;
    LOOP
      suffix := ' (' || number || ')';
      candidate := left(duplicate.title, 100 - char_length(suffix)) || suffix;
      EXIT WHEN NOT EXISTS (
        SELECT 1 FROM assignment_templates
        WHERE instructor_id = duplicate.instructor_id AND archived_at IS NULL
          AND assignment_template_title_key(title) = assignment_template_title_key(candidate)
      );
      number := number + 1;
    END LOOP;
    UPDATE assignment_templates SET title = candidate WHERE id = duplicate.id;
  END LOOP;
END $$;

CREATE UNIQUE INDEX uq_active_assignment_template_instructor_title
  ON assignment_templates(instructor_id, assignment_template_title_key(title)) WHERE archived_at IS NULL;
