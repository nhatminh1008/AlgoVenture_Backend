ALTER TABLE achievement_availability DROP CONSTRAINT achievement_availability_achievement_id_check;
ALTER TABLE achievement_availability ADD CONSTRAINT achievement_availability_fixed_id_check
    CHECK (achievement_id IN ('first', 'region', 'streak', 'all', 'account',
         'lessons-5', 'lessons-10', 'lessons-20', 'lessons-30', 'topics-3',
         'topic-array', 'topic-linked', 'topic-stack', 'topic-queue', 'topic-tree',
         'topic-graph', 'sorting-master', 'search-master', 'matrix-master', 'streak-2',
         'streak-7', 'streak-14', 'streak-30', 'class-join', 'assignment-first',
         'assignments-5', 'quiz-first', 'quiz-perfect', 'three-stars', 'practice-first',
         'sandbox-first', 'sandbox-perfect'));

INSERT INTO achievement_availability (achievement_id) VALUES
    ('account'),
    ('lessons-5'),
    ('lessons-10'),
    ('lessons-20'),
    ('lessons-30'),
    ('topics-3'),
    ('topic-array'),
    ('topic-linked'),
    ('topic-stack'),
    ('topic-queue'),
    ('topic-tree'),
    ('topic-graph'),
    ('sorting-master'),
    ('search-master'),
    ('matrix-master'),
    ('streak-2'),
    ('streak-7'),
    ('streak-14'),
    ('streak-30'),
    ('class-join'),
    ('assignment-first'),
    ('assignments-5'),
    ('quiz-first'),
    ('quiz-perfect'),
    ('three-stars'),
    ('practice-first'),
    ('sandbox-first'),
    ('sandbox-perfect');

-- New installations and upgrades both retain the initial four achievement IDs and toggle states.
ALTER TABLE player_achievements DROP CONSTRAINT player_achievements_award_source_check;
ALTER TABLE player_achievements ADD CONSTRAINT player_achievements_award_source_check
    CHECK ((revision IS NULL AND achievement_id IN ('first', 'region', 'streak', 'all', 'account',
         'lessons-5', 'lessons-10', 'lessons-20', 'lessons-30', 'topics-3',
         'topic-array', 'topic-linked', 'topic-stack', 'topic-queue', 'topic-tree',
         'topic-graph', 'sorting-master', 'search-master', 'matrix-master', 'streak-2',
         'streak-7', 'streak-14', 'streak-30', 'class-join', 'assignment-first',
         'assignments-5', 'quiz-first', 'quiz-perfect', 'three-stars', 'practice-first',
         'sandbox-first', 'sandbox-perfect'))
           OR (revision IS NOT NULL AND client_attempt_id IS NOT NULL));
