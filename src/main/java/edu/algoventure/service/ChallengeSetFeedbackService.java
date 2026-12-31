package edu.algoventure.service;

import edu.algoventure.dto.response.BubbleNextActionResponse;
import edu.algoventure.dto.response.ChallengeSetFeedback;
import edu.algoventure.dto.response.LearnerAssignmentResponse;
import edu.algoventure.enums.GameDifficulty;
import edu.algoventure.exception.ResourceNotFoundException;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
public class ChallengeSetFeedbackService {
    private final LearnerService learner;
    private final AdaptiveService adaptive;
    private final JdbcTemplate jdbc;

    private record Attempt(String id, String lessonId, int stage, String difficulty, boolean timedOut, int correct, int incorrect) {}

    public ChallengeSetFeedback feedback(Authentication auth, String assignmentId) {
        var assignment = challenge(auth, assignmentId);
        var attempts = latestAttempts(learner.user(auth), assignment);
        var lessonIds = assignment.getLessonIds();
        var feedback = lessonIds.stream().map(id -> {
            var rows = attempts.stream().filter(attempt -> id.equals(attempt.lessonId())).toList();
            if (rows.isEmpty()) return null;
            return new ChallengeSetFeedback.Lesson(id, assignedDifficulty(assignment, id, rows.getFirst().difficulty()),
                    rows.stream().mapToInt(Attempt::correct).sum(), rows.stream().mapToInt(Attempt::incorrect).sum(),
                    (int) rows.stream().filter(Attempt::timedOut).count());
        }).filter(Objects::nonNull).toList();
        var completed = lessonIds.stream().filter(assignment.getCompletedLessonIds()::contains).toList();
        return new ChallengeSetFeedback(completed.size(), lessonIds.size(), completed, feedback);
    }

    public BubbleNextActionResponse.Replay bubbleReplay(Authentication auth, String assignmentId) {
        var assignment = challenge(auth, assignmentId);
        if (!assignment.getLessonIds().contains("bubble")) return null;
        String userId = learner.user(auth);
        var attempt = latestAttempts(userId, assignment).stream()
                .filter(row -> "bubble".equals(row.lessonId()) && row.incorrect() > 0).findFirst().orElse(null);
        if (attempt == null) return null;
        String difficulty = assignedDifficulty(assignment, "bubble", attempt.difficulty());
        var maximum = switch (difficulty == null ? "" : difficulty) {
            case "medium" -> GameDifficulty.MEDIUM;
            case "hard" -> GameDifficulty.HARD;
            default -> GameDifficulty.EASY;
        };
        // Use a personal replay. It keeps the classroom attempt as provenance without an assignment for the new log.
        return adaptive.recommendBubbleReplay(userId, UUID.fromString(attempt.id()), maximum);
    }

    private LearnerAssignmentResponse challenge(Authentication auth, String assignmentId) {
        var assignment = learner.assignment(auth, assignmentId);
        if (!"challenge".equals(assignment.getKind())) throw new ResourceNotFoundException();
        return assignment;
    }

    private static String assignedDifficulty(LearnerAssignmentResponse assignment, String lesson, String fallback) {
        var configs = assignment.getLessonConfigs();
        var config = configs == null ? Map.<String, Object>of() : configs.getOrDefault(lesson, Map.of());
        // The recorded engine level is not an assigned difficulty for manual or mixed-stage work.
        if (config.get("input") != null || config.get("stages") instanceof List<?> levels && levels.size() > 1)
            return null;
        if (fallback != null) return fallback;
        return Objects.toString(config.get("difficulty"), fallback);
    }

    private List<Attempt> latestAttempts(String userId, LearnerAssignmentResponse assignment) {
        var assigned = assignment.getAssignedStages();
        // Bubble logs do not carry the classroom stage. Use the same board identity as INS statistics.
        return jdbc.query("""
                with latest as (
                    select distinct on (a.lesson_id, coalesce(g.classroom_stage, m.stage, 1))
                           a.user_id, a.client_attempt_id, a.lesson_id, a.status, a.event_count, m.difficulty,
                           coalesce(g.classroom_stage, m.stage, 1) as stage, a.started_at
                      from learning_attempts a
                      cross join lateral jsonb_to_record(a.metadata::jsonb)
                          as m(source text, "assignmentId" text, activity text, stage int, difficulty text, "serverChallengeId" text)
                      left join game_challenges g on g.id=coalesce(m."serverChallengeId",a.client_attempt_id)
                          and g.user_id=a.user_id and g.lesson_id=a.lesson_id and g.assignment_id=m."assignmentId"
                     where a.user_id = ? and m."assignmentId" = ? and m.source = 'classroom'
                       and (m.activity is null or m.activity = 'minigame')
                     order by a.lesson_id, coalesce(g.classroom_stage, m.stage, 1), a.started_at desc, a.client_attempt_id desc
                )
                select a.client_attempt_id, a.lesson_id, a.stage, a.difficulty, graded.correct, graded.incorrect,
                       a.status = 'timed_out' and terminal.kind = 'timed_out'
                           and terminal.evaluation::jsonb->'attemptOutcome' @>
                               '{"schemaVersion":1,"status":"timed_out","verified":true}'::jsonb as timed_out
                  from latest a
                  join learning_interactions terminal on terminal.user_id = a.user_id
                       and terminal.client_attempt_id = a.client_attempt_id and terminal.sequence_no = a.event_count
                  cross join lateral (
                      select count(*) filter (where e.correct) as correct,
                             count(*) filter (where not e.correct) as incorrect
                        from learning_interactions i
                        cross join lateral jsonb_to_record(i.evaluation::jsonb)
                           as e(correct boolean, "firstResponse" boolean, "serverVerified" boolean)
                       where i.user_id = a.user_id and i.client_attempt_id = a.client_attempt_id
                         and i.kind in ('move', 'action') and e."firstResponse"
                         and (e."serverVerified" or (a.lesson_id = 'bubble' and e."serverVerified" is null))
                  ) graded where a.status in ('completed', 'timed_out')
                 order by a.started_at desc, a.client_attempt_id desc
                """, (row, n) -> new Attempt(row.getString("client_attempt_id"), row.getString("lesson_id"),
                row.getInt("stage"), row.getString("difficulty"), row.getBoolean("timed_out"),
                row.getInt("correct"), row.getInt("incorrect")), userId, assignment.getId()).stream()
                .filter(row -> assigned == null || assigned.getOrDefault(row.lessonId(), List.of()).contains(row.stage()))
                .toList();
    }
}
