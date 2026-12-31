-- Resolve mismatches at the common read boundary, without regrading a paper,
-- modifying the original receipts, or changing a frozen export.
CREATE FUNCTION classroom_receipt_matches(payload text, attempt text, quiz text, percent integer)
RETURNS boolean LANGUAGE plpgsql IMMUTABLE STRICT PARALLEL SAFE AS $$
DECLARE
    receipt jsonb;
    earned integer;
    maximum integer;
BEGIN
    receipt := payload::jsonb;
    IF (receipt->>'id') IS DISTINCT FROM attempt OR (receipt->>'assignmentId') IS DISTINCT FROM quiz
       OR jsonb_typeof(receipt->'earnedPoints') IS DISTINCT FROM 'number'
       OR jsonb_typeof(receipt->'maxPoints') IS DISTINCT FROM 'number' THEN
        RETURN false;
    END IF;
    earned := (receipt->>'earnedPoints')::integer;
    maximum := (receipt->>'maxPoints')::integer;
    IF maximum <= 0 OR earned < 0 OR earned > maximum THEN RETURN false; END IF;
    RETURN round(earned * 100.0 / maximum) = percent
       AND (NOT (receipt ? 'scorePercent') OR (receipt->>'scorePercent')::integer = percent)
       AND (NOT (receipt ? 'score') OR (receipt->>'score')::numeric = round(earned * 100.0 / maximum, 2));
EXCEPTION WHEN data_exception THEN
    RETURN false;
END $$;

-- A session is evidence only for this exact receipt, learner, attempt, work and timestamp.
-- Ordinarily both copies are byte-identical. Parse the JSON only on disagreement.
-- Two incompatible independent scores are left to the existing missing-grade workflow.
CREATE VIEW classroom_quiz_candidates AS
SELECT a.*,s.receipt_result,s.receipt_score,
       CASE WHEN s.receipt_id IS NULL OR (s.receipt_score=a.score AND s.receipt_result=a.result) THEN 1
            WHEN classroom_receipt_matches(s.receipt_result,a.id,a.quiz_id,s.receipt_score) THEN
                 CASE WHEN s.receipt_score<>a.score AND classroom_receipt_matches(a.result,a.id,a.quiz_id,a.score)
                      THEN 0 ELSE 2 END
            WHEN a.score=s.receipt_score OR classroom_receipt_matches(a.result,a.id,a.quiz_id,a.score) THEN 1
            ELSE 0 END AS source_number
FROM quiz_attempts a
LEFT JOIN quiz_sessions s ON (s.receipt_id,s.id,s.quiz_id,s.user_id,s.ended_at)
                          = (a.id,a.client_id,a.quiz_id,a.user_id,a.submitted_at);

CREATE OR REPLACE VIEW quiz_recorded_attempts AS
SELECT id,user_id,quiz_id,client_id,submitted_at,
       CASE WHEN source_number=2 THEN receipt_result ELSE result END AS result,
       CASE WHEN source_number=2 THEN receipt_score ELSE score END AS score
FROM classroom_quiz_candidates WHERE source_number<>0
UNION ALL SELECT * FROM quiz_restorable_attempts;

-- Check all ended attempts on start and when projecting an old recipient's right.
CREATE INDEX IF NOT EXISTS quiz_sessions_by_recipient ON quiz_sessions(quiz_id,user_id,started_at);

-- Before V96 voluntary departure also cleared an unused replacement. Recover only
-- grants proved by INS, a stopped old attempt, an open delivery and no later usage.
-- A removed account, expired grant, ambiguous legacy row or frozen class is untouched.
UPDATE classroom_rights r SET replacement=true
FROM classroom_work w JOIN quizzes q ON q.id=w.quiz_id
JOIN classrooms c ON c.id=w.class_id
WHERE r.work_id=w.id AND NOT r.replacement AND r.replacement_at IS NOT NULL
  AND nullif(btrim(r.replacement_reason),'') IS NOT NULL
  AND r.finished_at IS NULL AND r.end_reason IS NULL AND w.closed_at IS NULL AND w.canceled_at IS NULL
  AND q.status='Published' AND q.archived_at IS NULL AND c.archived_at IS NULL AND c.exported_at IS NULL
  AND greatest(r.deadline, (case when q.due_time is null then (q.due+1)::timestamp else q.due+q.due_time end)
                     at time zone 'Asia/Ho_Chi_Minh') > statement_timestamp()
  AND EXISTS (SELECT FROM quiz_recipients qr WHERE qr.quiz_id=q.id AND qr.user_id=r.user_id)
  AND EXISTS (SELECT FROM classroom_incidents i WHERE i.work_id=r.work_id AND i.user_id=r.user_id AND i.status='RESOLVED')
  AND NOT EXISTS (SELECT FROM classroom_departures d WHERE d.class_id=w.class_id AND d.user_id=r.user_id AND d.removed)
  AND (EXISTS (SELECT FROM enrollments e WHERE e.class_id=w.class_id AND e.user_id=r.user_id AND e.joined_at>=r.replacement_at)
    OR EXISTS (SELECT FROM classroom_departures d WHERE d.class_id=w.class_id AND d.user_id=r.user_id AND d.left_at>=r.replacement_at AND NOT d.removed))
  AND EXISTS (SELECT FROM quiz_sessions s WHERE s.quiz_id=r.work_id AND s.user_id=r.user_id
              AND s.end_reason='REPLACED' AND s.ended_at<=r.replacement_at)
  AND NOT EXISTS (SELECT FROM quiz_sessions s WHERE s.quiz_id=r.work_id AND s.user_id=r.user_id
                  AND (s.ended_at IS NULL OR s.started_at>=r.replacement_at OR s.ended_at>r.replacement_at))
  AND NOT EXISTS (SELECT FROM quiz_attempts a WHERE a.quiz_id=r.work_id AND a.user_id=r.user_id
                  AND a.submitted_at>=r.replacement_at);
