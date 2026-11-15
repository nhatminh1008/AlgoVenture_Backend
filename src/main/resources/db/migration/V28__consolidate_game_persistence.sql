-- PostgreSQL runs this migration transactionally. Do not overwrite conflicting evidence.
-- The four compatibility tables are removable only when empty or exactly represented below.
-- Hold the source snapshot stable through copying, verification and removal, including
-- writes from a client other than the backend that the operator has already stopped.
LOCK TABLE app_users, algorithms, assignments, assignment_lessons, learner_profiles,
  learner_sessions, game_classroom_accounts, practice_events, lesson_completion_receipts,
  lesson_completions, assignment_completions, assignment_progress, bubble_challenges,
  game_challenges, game_attempts, game_events, learning_attempts, learning_interactions
  IN ACCESS EXCLUSIVE MODE;

DO $$
BEGIN
  IF EXISTS (SELECT 1 FROM learner_sessions) THEN
    RAISE EXCEPTION 'V24 refuses to discard nonempty learner_sessions';
  END IF;
  IF EXISTS (SELECT 1 FROM game_classroom_accounts) THEN
    RAISE EXCEPTION 'V24 refuses to discard nonempty game_classroom_accounts';
  END IF;
  IF EXISTS (
    SELECT 1 FROM game_attempts legacy
    LEFT JOIN learning_attempts current USING (user_id, client_attempt_id)
    WHERE current.user_id IS NULL
       OR (to_jsonb(legacy) - 'challenge_id') IS DISTINCT FROM to_jsonb(current)
  ) THEN
    RAISE EXCEPTION 'V24 game_attempts contains rows not exactly represented by learning_attempts';
  END IF;
  IF EXISTS (
    SELECT 1 FROM game_attempts legacy JOIN game_challenges challenge ON challenge.id=legacy.challenge_id
    WHERE challenge.user_id <> legacy.user_id OR challenge.lesson_id <> legacy.lesson_id
       OR (legacy.challenge_id=legacy.client_attempt_id
           OR legacy.metadata::jsonb ->> 'serverChallengeId'=legacy.challenge_id) IS NOT TRUE
  ) THEN
    RAISE EXCEPTION 'V24 game_attempts has an unrepresentable challenge association';
  END IF;
  IF EXISTS (
    SELECT 1 FROM game_events legacy
    LEFT JOIN learning_interactions current USING (user_id, client_attempt_id, sequence_no)
    WHERE current.user_id IS NULL OR to_jsonb(legacy) IS DISTINCT FROM to_jsonb(current)
  ) THEN
    RAISE EXCEPTION 'V24 game_events contains rows not exactly represented by learning_interactions';
  END IF;
  IF EXISTS (
    SELECT 1 FROM practice_events practice JOIN lesson_completion_receipts receipt
      ON receipt.user_id=practice.user_id AND receipt.client_attempt_id=practice.client_id
    WHERE (practice.lesson_id,practice.stage) IS DISTINCT FROM (receipt.lesson_id,receipt.stage)
  ) THEN
    RAISE EXCEPTION 'V24 practice and receipt disagree about the same user/attempt lesson or stage';
  END IF;
  IF EXISTS (
    SELECT 1 FROM bubble_challenges bubble JOIN game_challenges game ON game.id=bubble.id
    WHERE (game.user_id,game.lesson_id,game.assignment_id,game.difficulty,game.input_json)
       IS DISTINCT FROM (bubble.user_id,'bubble'::varchar,bubble.assignment_id,bubble.difficulty,bubble.input_json)
  ) THEN
    RAISE EXCEPTION 'V24 Bubble challenge ID conflicts with an existing game challenge';
  END IF;
END $$;

-- assignment JSON is the pre-V24 runtime authority. Missing projections can be filled;
-- a conflicting projection/config must be reconciled explicitly, never silently discarded.
DO $$
BEGIN
  IF EXISTS (SELECT 1 FROM assignments WHERE jsonb_typeof(lesson_ids::jsonb) <> 'array'
      OR jsonb_typeof(lesson_configs::jsonb) <> 'object') THEN
    RAISE EXCEPTION 'V24 assignment lesson JSON must be an array and its configs an object';
  END IF;
  IF EXISTS (SELECT 1 FROM assignments assignment
      CROSS JOIN LATERAL jsonb_array_elements(assignment.lesson_ids::jsonb) item(value)
      WHERE jsonb_typeof(item.value) <> 'string') THEN
    RAISE EXCEPTION 'V24 assignment lesson IDs must be JSON strings';
  END IF;
  IF EXISTS (SELECT 1 FROM assignments assignment
      CROSS JOIN LATERAL jsonb_array_elements_text(assignment.lesson_ids::jsonb) item(lesson_id)
      GROUP BY assignment.id HAVING COUNT(*) <> COUNT(DISTINCT item.lesson_id) OR COUNT(*) > 32767) THEN
    RAISE EXCEPTION 'V24 assignment lesson IDs are duplicated or exceed sort_order capacity';
  END IF;
  IF EXISTS (SELECT 1 FROM assignments assignment
      CROSS JOIN LATERAL jsonb_array_elements_text(assignment.lesson_ids::jsonb) item(lesson_id)
      LEFT JOIN algorithms lesson ON lesson.id=item.lesson_id WHERE lesson.id IS NULL) THEN
    RAISE EXCEPTION 'V24 assignment refers to an unknown lesson';
  END IF;
  IF EXISTS (SELECT 1 FROM assignments assignment
      CROSS JOIN LATERAL jsonb_each(assignment.lesson_configs::jsonb) config(lesson_id,value)
      WHERE NOT (assignment.lesson_ids::jsonb ? config.lesson_id) OR jsonb_typeof(config.value) <> 'object') THEN
    RAISE EXCEPTION 'V24 assignment config is not an object for a currently assigned lesson';
  END IF;
  IF EXISTS (SELECT 1 FROM assignment_lessons normalized JOIN assignments assignment ON assignment.id=normalized.assignment_id
      WHERE NOT (assignment.lesson_ids::jsonb ? normalized.lesson_id)) THEN
    RAISE EXCEPTION 'V24 assignment_lessons has a stale lesson absent from authoritative JSON';
  END IF;
  IF EXISTS (SELECT 1 FROM assignment_lessons normalized JOIN assignments assignment ON assignment.id=normalized.assignment_id
      CROSS JOIN LATERAL jsonb_array_elements_text(assignment.lesson_ids::jsonb) WITH ORDINALITY item(lesson_id,position)
      WHERE item.lesson_id=normalized.lesson_id AND
        (normalized.sort_order <> item.position OR normalized.config_json::jsonb IS DISTINCT FROM
          COALESCE(assignment.lesson_configs::jsonb -> normalized.lesson_id, '{}'::jsonb))) THEN
    RAISE EXCEPTION 'V24 assignment_lessons config/order conflicts with authoritative JSON';
  END IF;
END $$;

ALTER TABLE assignment_lessons ADD COLUMN configured BOOLEAN NOT NULL DEFAULT FALSE;
INSERT INTO assignment_lessons(assignment_id,lesson_id,sort_order,config_json,configured)
SELECT assignment.id,item.lesson_id,item.position,
       COALESCE(assignment.lesson_configs::jsonb -> item.lesson_id,'{}'::jsonb)::text,
       assignment.lesson_configs::jsonb ? item.lesson_id
FROM assignments assignment
CROSS JOIN LATERAL jsonb_array_elements_text(assignment.lesson_ids::jsonb)
  WITH ORDINALITY item(lesson_id,position)
ON CONFLICT (assignment_id,lesson_id) DO UPDATE SET configured=EXCLUDED.configured;

-- Merge the optional game profile without allocating IDs for accounts that had no profile.
ALTER TABLE app_users
  ADD COLUMN game_id BIGINT,
  ADD COLUMN display_name VARCHAR(24),
  ADD COLUMN avatar VARCHAR(10),
  ADD COLUMN avatar_image TEXT;
UPDATE app_users account SET game_id=profile.game_id,display_name=profile.display_name,
  avatar=profile.avatar,avatar_image=profile.avatar_image
FROM learner_profiles profile WHERE profile.user_id=account.id;
ALTER TABLE app_users ADD CONSTRAINT uq_app_users_game_id UNIQUE(game_id);
ALTER TABLE app_users ADD CONSTRAINT ck_app_users_game_profile CHECK (
  (game_id IS NULL AND display_name IS NULL AND avatar IS NULL AND avatar_image IS NULL)
  OR (game_id IS NOT NULL AND display_name IS NOT NULL AND avatar IS NOT NULL)
);
CREATE SEQUENCE app_users_game_id_seq AS BIGINT START WITH 1000000000;
ALTER SEQUENCE app_users_game_id_seq OWNED BY app_users.game_id;
DO $$
DECLARE
  old_sequence regclass;
  old_value bigint;
  old_called boolean;
  largest_id bigint;
BEGIN
  old_sequence := pg_get_serial_sequence('learner_profiles','game_id')::regclass;
  IF old_sequence IS NULL THEN RAISE EXCEPTION 'V24 learner profile identity sequence is missing'; END IF;
  EXECUTE format('SELECT last_value,is_called FROM %s',old_sequence) INTO old_value,old_called;
  SELECT MAX(game_id) INTO largest_id FROM learner_profiles;
  IF largest_id IS NOT NULL AND largest_id >= old_value THEN
    PERFORM setval('app_users_game_id_seq'::regclass,largest_id,TRUE);
  ELSE
    PERFORM setval('app_users_game_id_seq'::regclass,old_value,old_called);
  END IF;
END $$;

-- A Bubble-only row never had an issuance timestamp: NULL preserves that unknown value.
-- Existing game challenge timestamps and raw JSON arrays are retained verbatim.
ALTER TABLE game_challenges ALTER COLUMN issued_at DROP NOT NULL;
INSERT INTO game_challenges(id,user_id,lesson_id,assignment_id,difficulty,input_json,issued_at)
SELECT bubble.id,bubble.user_id,'bubble',bubble.assignment_id,bubble.difficulty,bubble.input_json,NULL
FROM bubble_challenges bubble WHERE NOT EXISTS (SELECT 1 FROM game_challenges game WHERE game.id=bubble.id);

CREATE TABLE accepted_attempts (
  user_id VARCHAR(36) NOT NULL REFERENCES app_users(id),
  client_attempt_id VARCHAR(36) NOT NULL,
  lesson_id VARCHAR(50) NOT NULL REFERENCES algorithms(id),
  stage INTEGER NOT NULL CHECK(stage BETWEEN 1 AND 3),
  assignment_id VARCHAR(36) REFERENCES assignments(id),
  receipt_recorded BOOLEAN NOT NULL,
  practice_event_id VARCHAR(36) UNIQUE,
  completed_at TIMESTAMP WITH TIME ZONE,
  provenance VARCHAR(30) NOT NULL CHECK(provenance IN ('receipt','legacy_practice')),
  PRIMARY KEY(user_id,client_attempt_id),
  CONSTRAINT ck_accepted_attempt_sources CHECK (
    (receipt_recorded AND provenance='receipt')
    OR (NOT receipt_recorded AND provenance='legacy_practice' AND practice_event_id IS NOT NULL AND assignment_id IS NULL)
  ),
  CONSTRAINT ck_accepted_attempt_practice_time CHECK (
    (practice_event_id IS NULL AND completed_at IS NULL)
    OR (practice_event_id IS NOT NULL AND completed_at IS NOT NULL)
  )
);
INSERT INTO accepted_attempts(user_id,client_attempt_id,lesson_id,stage,assignment_id,
                              receipt_recorded,practice_event_id,completed_at,provenance)
SELECT COALESCE(receipt.user_id,practice.user_id),COALESCE(receipt.client_attempt_id,practice.client_id),
       COALESCE(receipt.lesson_id,practice.lesson_id),COALESCE(receipt.stage,practice.stage),receipt.assignment_id,
       receipt.user_id IS NOT NULL,practice.id,practice.completed_at,
       CASE WHEN receipt.user_id IS NOT NULL THEN 'receipt' ELSE 'legacy_practice' END
FROM lesson_completion_receipts receipt FULL OUTER JOIN practice_events practice
  ON practice.user_id=receipt.user_id AND practice.client_id=receipt.client_attempt_id;
CREATE INDEX idx_accepted_attempts_practice_history ON accepted_attempts(user_id,completed_at DESC,practice_event_id DESC)
  WHERE practice_event_id IS NOT NULL;

CREATE TABLE completion_records (
  id VARCHAR(36) PRIMARY KEY,
  user_id VARCHAR(36) NOT NULL REFERENCES app_users(id),
  lesson_id VARCHAR(50) NOT NULL REFERENCES algorithms(id),
  stage INTEGER NOT NULL,
  assignment_id VARCHAR(36) REFERENCES assignments(id),
  completed_at TIMESTAMP WITH TIME ZONE,
  award_recorded BOOLEAN NOT NULL,
  progress_recorded BOOLEAN NOT NULL,
  progress_status VARCHAR(20),
  progress_completed_at TIMESTAMP WITH TIME ZONE,
  CONSTRAINT ck_completion_record_sources CHECK (award_recorded OR progress_recorded),
  CONSTRAINT ck_completion_record_award_time CHECK (
    (award_recorded AND completed_at IS NOT NULL) OR (NOT award_recorded AND completed_at IS NULL)
  ),
  CONSTRAINT ck_completion_record_progress CHECK (
    (progress_recorded AND progress_status IS NOT NULL AND progress_completed_at IS NOT NULL)
    OR (NOT progress_recorded AND progress_status IS NULL AND progress_completed_at IS NULL)
  ),
  CONSTRAINT ck_completion_record_scope CHECK (
    (assignment_id IS NULL AND award_recorded AND NOT progress_recorded)
    OR (assignment_id IS NOT NULL AND stage=1)
  )
);
CREATE UNIQUE INDEX uq_completion_records_curriculum ON completion_records(user_id,lesson_id,stage)
  WHERE assignment_id IS NULL;
CREATE UNIQUE INDEX uq_completion_records_assignment ON completion_records(assignment_id,user_id,lesson_id)
  WHERE assignment_id IS NOT NULL;
CREATE INDEX idx_completion_records_user_assignment ON completion_records(user_id,assignment_id)
  WHERE assignment_id IS NOT NULL;
INSERT INTO completion_records(id,user_id,lesson_id,stage,assignment_id,completed_at,
                               award_recorded,progress_recorded,progress_status,progress_completed_at)
SELECT id,user_id,lesson_id,stage,NULL,completed_at,TRUE,FALSE,NULL,NULL FROM lesson_completions;
INSERT INTO completion_records(id,user_id,lesson_id,stage,assignment_id,completed_at,
                               award_recorded,progress_recorded,progress_status,progress_completed_at)
SELECT md5('assignment-completion:' || jsonb_build_array(
           COALESCE(award.assignment_id,progress.assignment_id),COALESCE(award.user_id,progress.user_id),
           COALESCE(award.lesson_id,progress.lesson_id))::text)::uuid::text,
       COALESCE(award.user_id,progress.user_id),COALESCE(award.lesson_id,progress.lesson_id),1,
       COALESCE(award.assignment_id,progress.assignment_id),award.completed_at,
       award.user_id IS NOT NULL,progress.user_id IS NOT NULL,progress.status,progress.completed_at
FROM assignment_completions award FULL OUTER JOIN assignment_progress progress
  USING(assignment_id,user_id,lesson_id);

-- Assert every source row is still represented before removing any source relation.
DO $$
BEGIN
  IF EXISTS (SELECT 1 FROM learner_profiles source LEFT JOIN app_users target ON target.id=source.user_id
      WHERE (source.game_id,source.display_name,source.avatar,source.avatar_image)
         IS DISTINCT FROM (target.game_id,target.display_name,target.avatar,target.avatar_image)) THEN
    RAISE EXCEPTION 'V24 profile preservation check failed';
  END IF;
  IF EXISTS (SELECT 1 FROM practice_events source LEFT JOIN accepted_attempts target
      ON target.user_id=source.user_id AND target.client_attempt_id=source.client_id
      WHERE (source.id,source.lesson_id,source.stage,source.completed_at)
         IS DISTINCT FROM (target.practice_event_id,target.lesson_id,target.stage,target.completed_at)) THEN
    RAISE EXCEPTION 'V24 practice history preservation check failed';
  END IF;
  IF EXISTS (SELECT 1 FROM lesson_completion_receipts source LEFT JOIN accepted_attempts target
      USING(user_id,client_attempt_id) WHERE target.receipt_recorded IS DISTINCT FROM TRUE
       OR (source.lesson_id,source.stage,source.assignment_id)
          IS DISTINCT FROM (target.lesson_id,target.stage,target.assignment_id)) THEN
    RAISE EXCEPTION 'V24 completion receipt preservation check failed';
  END IF;
  IF EXISTS (SELECT 1 FROM lesson_completions source LEFT JOIN completion_records target ON target.id=source.id
      WHERE (source.user_id,source.lesson_id,source.stage,source.completed_at)
         IS DISTINCT FROM (target.user_id,target.lesson_id,target.stage,target.completed_at)
         OR target.assignment_id IS NOT NULL OR target.award_recorded IS DISTINCT FROM TRUE) THEN
    RAISE EXCEPTION 'V24 curriculum completion preservation check failed';
  END IF;
  IF EXISTS (SELECT 1 FROM assignment_completions source LEFT JOIN completion_records target
      USING(assignment_id,user_id,lesson_id) WHERE target.award_recorded IS DISTINCT FROM TRUE
       OR source.completed_at IS DISTINCT FROM target.completed_at) THEN
    RAISE EXCEPTION 'V24 assignment award preservation check failed';
  END IF;
  IF EXISTS (SELECT 1 FROM assignment_progress source LEFT JOIN completion_records target
      USING(assignment_id,user_id,lesson_id) WHERE target.progress_recorded IS DISTINCT FROM TRUE
       OR (source.status,source.completed_at) IS DISTINCT FROM (target.progress_status,target.progress_completed_at)) THEN
    RAISE EXCEPTION 'V24 assignment progress preservation check failed';
  END IF;
  IF EXISTS (SELECT 1 FROM bubble_challenges source LEFT JOIN game_challenges target ON target.id=source.id
      WHERE (source.user_id,source.assignment_id,source.difficulty,source.input_json)
         IS DISTINCT FROM (target.user_id,target.assignment_id,target.difficulty,target.input_json)
         OR target.lesson_id IS DISTINCT FROM 'bubble') THEN
    RAISE EXCEPTION 'V24 Bubble challenge preservation check failed';
  END IF;
END $$;

DROP TABLE game_events;
DROP TABLE game_attempts;
DROP TABLE learner_sessions;
DROP TABLE game_classroom_accounts;
DROP TABLE learner_profiles;
DROP TABLE bubble_challenges;
DROP TABLE practice_events;
DROP TABLE lesson_completion_receipts;
DROP TABLE lesson_completions;
DROP TABLE assignment_completions;
DROP TABLE assignment_progress;
ALTER TABLE assignments DROP COLUMN lesson_ids, DROP COLUMN lesson_configs;
