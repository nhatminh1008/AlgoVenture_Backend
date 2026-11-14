INSERT INTO app_users(id,email,name,password_hash,role,status,joined) VALUES
 ('u1','u1@consolidation.example.test','Learner One','retained-hash-one',2,0,'2020-01-01T01:02:03Z'),
 ('u2','u2@consolidation.example.test','Learner Two','retained-hash-two',2,0,'2020-01-02T01:02:03Z'),
 ('teacher','teacher@consolidation.example.test','Teacher','retained-teacher-hash',1,0,'2020-01-03T01:02:03Z');
INSERT INTO algorithms(id,topic_id,name,difficulty,status,config) VALUES
 ('bubble','sorting','Bubble','Easy','Published','{}'),
 ('selection','sorting','Selection','Easy','Published','{}'),
 ('linear','searching','Linear','Easy','Published','{}');
INSERT INTO classrooms(id,instructor_id,name,name_key,description,topic_id,level,invite_code)
 VALUES('class','teacher','Class','class','','sorting','basic','ABC12345');
INSERT INTO assignments(id,class_id,title,description,status,lesson_ids,lesson_configs) VALUES
 ('a1','class','Mixed','','Active','["bubble","selection"]','{"bubble":{}}'),
 ('a2','class','Standard','','Active','["linear"]','{}');
-- Only one projection exists; V24 must fill the missing rows and preserve explicit-empty config.
INSERT INTO assignment_lessons(assignment_id,lesson_id,sort_order,config_json) VALUES('a1','bubble',1,'{}');
INSERT INTO learner_profiles(user_id,game_id,display_name,avatar,avatar_image) VALUES
 ('u1',1000000010,'Original Display','owl','data:image/png;base64,original-image-evidence'),
 ('u2',1000000020,'Other Display','fox',NULL);
-- Consumed sequence values can exceed the maximum surviving ID and must not be reused.
SELECT setval(pg_get_serial_sequence('learner_profiles','game_id'),1000000900,TRUE);
INSERT INTO bubble_challenges(id,user_id,input_json,assignment_id,difficulty) VALUES
 ('bubble-only','u1','[3, 1, 2]','a1','easy'),
 ('bubble-copy','u1','[4, 2, 1]',NULL,'hard');
INSERT INTO game_challenges(id,user_id,lesson_id,assignment_id,difficulty,input_json,issued_at) VALUES
 ('bubble-copy','u1','bubble',NULL,'hard','[4, 2, 1]','2021-01-01T01:02:03.456789Z'),
 ('generic-challenge','u2','linear','a2','hard','{"values":[7,3],"target":3}','2021-01-02T01:02:03.456789Z');
INSERT INTO practice_events(id,user_id,client_id,lesson_id,stage,completed_at) VALUES
 ('practice-linked-receipt','u1','accepted-standard','bubble',1,'2022-02-01T02:03:04.123456Z'),
 ('practice-only','u1','legacy-attempt','selection',2,'2022-02-02T02:03:04.123456Z');
INSERT INTO lesson_completion_receipts(user_id,client_attempt_id,lesson_id,stage,assignment_id) VALUES
 ('u1','accepted-standard','bubble',1,'a1'),
 ('u2','receipt-only-custom','linear',1,'a2');
INSERT INTO lesson_completions(id,user_id,lesson_id,stage,completed_at) VALUES
 ('original-map-id','u1','bubble',1,'2022-02-01T02:03:04.123456Z'),
 ('historical-stage-five','u1','selection',5,'2022-02-03T02:03:04.123456Z');
INSERT INTO assignment_completions(assignment_id,user_id,lesson_id,completed_at) VALUES
 ('a1','u1','bubble','2022-03-01T02:03:04.123456Z'),
 ('a1','u2','selection','2022-03-02T02:03:04.123456Z');
INSERT INTO assignment_progress(assignment_id,user_id,lesson_id,status,completed_at) VALUES
 ('a1','u1','bubble','completed','2022-03-04T02:03:04.123456Z'),
 ('a2','u2','linear','completed','2022-03-05T02:03:04.123456Z');
INSERT INTO lesson_progress(user_id,lesson_id,highest_stage,status,first_completed_at,last_completed_at)
 VALUES('u1','bubble',1,'completed','2022-02-01T02:03:04.123456Z','2022-02-01T02:03:04.123456Z');
INSERT INTO learner_activity_days(user_id,activity_date,first_activity_at,last_activity_at)
 VALUES('u1','2022-02-01','2022-02-01T02:03:04.123456Z','2022-02-01T02:03:04.123456Z');
INSERT INTO learning_attempts(user_id,client_attempt_id,lesson_id,metadata,started_at,received_at,updated_at,status,event_count)
 VALUES('u1','bubble-copy','bubble','{"engineVersion":"bubble-v1"}',
 '2021-02-01T01:02:03Z','2021-02-01T01:02:04Z','2021-02-01T01:02:05Z','abandoned',1);
INSERT INTO learning_interactions(user_id,client_attempt_id,sequence_no,event_id,kind,occurred_at,raw_event,evaluation,received_at)
 VALUES('u1','bubble-copy',1,'original-event','abandoned','2021-02-01T01:02:04Z',
 '{"reason":"leave"}','{}','2021-02-01T01:02:05Z');
