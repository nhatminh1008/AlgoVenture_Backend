package edu.algoventure;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import edu.algoventure.dto.request.CompleteLessonRequest;
import edu.algoventure.enums.AttemptStatus;
import edu.algoventure.model.GameChallenge;
import edu.algoventure.model.LearningAttempt;
import edu.algoventure.model.LearningAttemptId;
import edu.algoventure.model.LearningInteraction;
import edu.algoventure.repository.GameChallengeRepository;
import edu.algoventure.repository.LearningAttemptRepository;
import edu.algoventure.repository.LearningInteractionRepository;
import edu.algoventure.service.OfficialLessonScores;
import edu.algoventure.service.PortalService;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class OfficialLessonStageTimingTest {
    @Test
    void stageTimingGradesTheLastStageAndKeepsPriorErrorsInStatistics() throws Exception {
        for (String lesson : List.of("tree-basics", "matrix")) {
            var id = UUID.randomUUID();
            var started = Instant.parse("2026-01-01T00:00:00Z");
            var finished = started.plusSeconds(115);
            String difficulty = lesson.equals("matrix") ? "easy" : "hard";
            var attemptId = id.toString();
            var challenge = new GameChallenge(attemptId, "player", lesson, null, difficulty, "{}", 60);
            ReflectionTestUtils.setField(challenge, "resultConfig", "{}");
            ReflectionTestUtils.setField(challenge, "issuedAt", started);
            var attempt = new LearningAttempt("player", attemptId, lesson, """
                    {"source":"map","stage":1,"difficulty":"%s","mode":"play","engineVersion":"gameplay-v1","serverChallengeId":"%s"}
                    """.formatted(difficulty, attemptId), started);
            var requested = CompleteLessonRequest.builder().clientAttemptId(id).lessonId(lesson).stage(1).build();

            var challenges = mock(GameChallengeRepository.class);
            var attempts = mock(LearningAttemptRepository.class);
            var interactions = mock(LearningInteractionRepository.class);
            var portal = mock(PortalService.class);
            var json = new ObjectMapper();
            when(portal.decode(anyString(), eq(JsonNode.class))).thenAnswer(call -> json.readTree(call.<String>getArgument(0)));
            when(challenges.findById(attemptId)).thenReturn(Optional.of(challenge));
            when(attempts.findById(new LearningAttemptId("player", attemptId))).thenReturn(Optional.of(attempt));
            var service = new OfficialLessonScores(null, portal, challenges, attempts, interactions);

            var opening = event(attemptId, 1, "started", "{}", "{}", started);
            var wrong = event(attemptId, 2, "action", "{}", """
                    {"serverVerified":true,"inputVerified":true,"correct":false}
                    """, started);
            var complete = event(attemptId, 5, "completed", timing(115000, 110000), """
                    {"completionVerified":true,"matrixCompletionVerified":true}
                    """, finished);
            attempt.acknowledge(AttemptStatus.COMPLETED, 5, 833);

            var secondStage = event(attemptId, 3, "stage", timing(51000, 50000), "{}", started.plusSeconds(51));
            when(interactions.findAllByUserIdAndClientAttemptIdOrderBySequenceNo("player", attemptId)).thenReturn(List.of(
                    opening, wrong, secondStage,
                    event(attemptId, 4, "stage", timing(102000, 100000), "{}", started.plusSeconds(102)),
                    complete));
            var score = service.calculate("player", requested, finished).orElseThrow();
            assertEquals(3, score.stars(), lesson);
            assertEquals(1, score.verifiedErrors(), lesson);

            when(interactions.findAllByUserIdAndClientAttemptIdOrderBySequenceNo("player", attemptId)).thenReturn(
                    List.of(opening, wrong, event(attemptId, 3, "stage", "{}", "{}", finished),
                            event(attemptId, 4, "stage", "{}", "{}", finished), complete));
            assertEquals(0, service.calculate("player", requested, finished).orElseThrow().stars(), lesson);

            when(interactions.findAllByUserIdAndClientAttemptIdOrderBySequenceNo("player", attemptId)).thenReturn(
                    List.of(opening, wrong, secondStage,
                            event(attemptId, 4, "stage", timing(113000, 112000), "{}", finished),
                            complete));
            assertTrue(service.calculate("player", requested, finished).isEmpty(), lesson);
        }
    }

    private static String timing(int elapsedMs, int activePlayMs) {
        return """
                {"elapsedMs":%d,"details":{"activePlayMs":%d}}
                """.formatted(elapsedMs, activePlayMs);
    }

    private static LearningInteraction event(String attempt, int sequence, String kind, String raw, String grade, Instant time) {
        return new LearningInteraction("player", attempt, sequence, UUID.randomUUID().toString(), kind, time, raw, grade, time);
    }
}
