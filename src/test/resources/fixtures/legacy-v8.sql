INSERT INTO app_users(id,email,name,password_hash,role,status) VALUES
  ('legacy-owner','legacy-owner@example.test','Legacy instructor','unused','instructor','Active'),
  ('legacy-learner','legacy-learner@example.test','Legacy learner','unused','learner','Active');

INSERT INTO classrooms(id,instructor_id,name,name_key,description,topic_id,level,invite_code)
VALUES ('legacy-room','legacy-owner','Legacy data structures','legacy data structures',
        '', 'data-structures','basic','LEGACY01');
INSERT INTO enrollments(id,class_id,user_id)
VALUES ('legacy-enrollment','legacy-room','legacy-learner');
INSERT INTO learner_profiles(user_id,display_name)
VALUES ('legacy-learner','Legacy learner');
INSERT INTO feature_toggles(id,category,title,description,enabled)
VALUES ('leaderboard','Social','Leaderboard','',true);

INSERT INTO algorithms(id,topic_id,name,difficulty,status,config) VALUES
  ('stack','data-structures','Stack','Easy','Published','{}'),
  ('queue','data-structures','Queue','Easy','Published','{}'),
  ('stack-push','data-structures','Custom stack push','Hard','Draft','{"hintsAllowed":false}'),
  ('tree-traversal','data-structures','Tree traversal','Medium','Draft','{"timeLimit":120,"prerequisites":[]}'),
  ('bst','data-structures','BST','Easy','Published','{}'),
  ('linked-list','data-structures','Linked List','Easy','Published','{}'),
  ('linked-traversal','data-structures','Linked traversal','Easy','Published','{}'),
  ('linked-search','data-structures','Linked search','Easy','Published','{}'),
  ('bubble','sorting','Bubble Sort','Easy','Published','{"prerequisites":["stack","tree-traversal"]}');

INSERT INTO assignments(id,class_id,title,description,status,lesson_ids,lesson_configs) VALUES
  ('legacy-mixed','legacy-room','Legacy assignment','','Active',
   '["stack","queue","tree-traversal","bst","bubble"]',
   '{"stack":{"hintsAllowed":false},"tree-traversal":{"timeLimit":150},"bubble":{"timeLimit":45}}'),
  ('legacy-bst','legacy-room','Legacy BST','','Active','["bst"]','{}');

INSERT INTO lesson_completions(id,user_id,lesson_id,stage,completed_at) VALUES
  ('stack-1','legacy-learner','stack',1,'2025-01-05 16:00:00+00'),
  ('queue-1','legacy-learner','queue',1,'2025-01-05 16:01:00+00'),
  ('tree-1','legacy-learner','tree-traversal',1,'2025-01-05 16:02:00+00'),
  ('bst-1','legacy-learner','bst',1,'2025-01-05 16:03:00+00'),
  ('bubble-1','legacy-learner','bubble',1,'2025-01-05 16:04:00+00'),
  ('linked-1','legacy-learner','linked-list',1,'2025-01-05 16:05:00+00'),
  ('linked-2','legacy-learner','linked-list',2,'2025-01-05 16:09:00+00'),
  ('linked-3','legacy-learner','linked-list',3,'2025-01-05 16:08:00+00'),
  ('linked-4','legacy-learner','linked-list',4,'2099-01-01 00:00:00+00'),
  ('partial-1','legacy-learner','linked-traversal',1,'2025-01-05 16:06:00+00'),
  ('partial-3','legacy-learner','linked-traversal',3,'2025-01-05 16:07:00+00'),
  ('partial-5','legacy-learner','linked-traversal',5,'2025-01-05 16:10:00+00'),
  ('invalid-4','legacy-learner','linked-search',4,'2025-01-05 16:11:00+00');

INSERT INTO assignment_completions(assignment_id,user_id,lesson_id,completed_at) VALUES
  ('legacy-mixed','legacy-learner','stack','2025-01-05 16:00:00+00'),
  ('legacy-mixed','legacy-learner','queue','2025-01-05 16:01:00+00'),
  ('legacy-mixed','legacy-learner','tree-traversal','2025-01-05 16:02:00+00'),
  ('legacy-mixed','legacy-learner','bubble','2025-01-05 16:04:00+00'),
  ('legacy-bst','legacy-learner','bst','2025-01-05 16:03:00+00');

INSERT INTO practice_events(id,user_id,client_id,lesson_id,stage,completed_at) VALUES
  ('practice-old','legacy-learner','original','linked-list',1,'2025-01-05 16:05:00+00'),
  ('practice-tree','legacy-learner','tree-practice','tree-traversal',1,'2025-01-05 17:00:00+00'),
  ('practice-retry','legacy-learner','retry','linked-list',1,'2025-01-05 17:01:00+00');

INSERT INTO bubble_challenges(id,user_id,input_json,assignment_id,difficulty)
VALUES ('bubble-run','legacy-learner','[2,1]','legacy-mixed','easy');
INSERT INTO learning_attempts(user_id,client_attempt_id,lesson_id,metadata,started_at,received_at,updated_at,status,event_count)
VALUES ('legacy-learner','bubble-run','bubble','{"source":"web"}','2025-01-05 16:00:00+00',
        '2025-01-05 16:01:00+00','2025-01-05 16:04:00+00','completed',1);
INSERT INTO learning_interactions(user_id,client_attempt_id,sequence_no,event_id,kind,occurred_at,raw_event,evaluation,received_at)
VALUES ('legacy-learner','bubble-run',1,'swap-1','swap','2025-01-05 16:03:00+00',
        '{"index":0}','{"accepted":true}','2025-01-05 16:04:00+00');

INSERT INTO quizzes(id,class_id,title,description,status,questions)
VALUES ('legacy-quiz','legacy-room','Legacy quiz','','Published','[]');
INSERT INTO quiz_attempts(id,user_id,quiz_id,client_id,submitted_at,result,score)
VALUES ('legacy-quiz-attempt','legacy-learner','legacy-quiz','quiz-run',
        '2025-01-05 17:03:00+00','{"correct":7}',87);
