ALTER TABLE classrooms ADD COLUMN topic_ids VARCHAR(40)[];

UPDATE classrooms SET topic_ids = ARRAY[topic_id];

ALTER TABLE classrooms ADD CONSTRAINT ck_classroom_topic_ids_nonempty
  CHECK (cardinality(topic_ids) > 0 AND array_position(topic_ids, NULL) IS NULL);
