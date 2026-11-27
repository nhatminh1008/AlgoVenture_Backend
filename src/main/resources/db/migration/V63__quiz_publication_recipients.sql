ALTER TABLE quizzes ADD COLUMN publication_recipients TEXT;

-- The original publication retry must still match after supplemental recipients are added.
UPDATE quizzes quiz
SET publication_recipients = COALESCE((
    SELECT jsonb_agg(recipient.user_id ORDER BY recipient.user_id)::text
    FROM quiz_recipients recipient
    WHERE recipient.quiz_id = quiz.id
), '[]')
WHERE quiz.publish_request_id IS NOT NULL;
