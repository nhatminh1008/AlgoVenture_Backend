package edu.algoventure;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import edu.algoventure.enums.GameDifficulty;
import edu.algoventure.service.PendingAttemptGrading;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class OfficialLessonStageTimingTest {
    private final ObjectMapper json = new ObjectMapper();

    @Test
    void legacyGradeUsesIssuedClockForTheLastStageAndKeepsPriorErrorsInStatistics() throws Exception {
        for (String lesson : List.of("tree-basics", "matrix")) {
            var started = Instant.parse("2026-01-01T00:00:00Z");
            var finished = started.plusSeconds(115);
            var difficulty = lesson.equals("matrix") ? GameDifficulty.EASY : GameDifficulty.HARD;
            var issued = new PendingAttemptGrading.Issued("player", "attempt", lesson, null, difficulty, 60, started,
                    json.createObjectNode(), json.createObjectNode());
            var metadata = json.readTree("""
                    {"source":"map","stage":1,"difficulty":"%s","mode":"play","engineVersion":"gameplay-v1","serverChallengeId":"attempt"}
                    """.formatted(difficulty.value()));
            var grader = new PendingAttemptGrading(json, null);
            var opening = event("started", "{}", "{}", started);
            var wrong = event("action", "{}", """
                    {"serverVerified":true,"inputVerified":true,"correct":false}
                    """, started);
            var complete = event("completed", timing(115000, 110000), """
                    {"completionVerified":true,"matrixCompletionVerified":true}
                    """, finished);
            var secondStage = event("stage", timing(51000, 50000), "{}", started.plusSeconds(51));
            var score = grader.finalizeUpload(issued, metadata, List.of(opening, wrong, secondStage,
                    event("stage", timing(102000, 100000), "{}", started.plusSeconds(102)), complete));
            assertEquals(3, score.stars(), lesson);
            assertEquals(1, score.verifiedErrors(), lesson);

            var untimedStage = event("stage", "{}", "{}", finished);
            assertEquals(0, grader.finalizeUpload(issued, metadata,
                    List.of(opening, wrong, untimedStage, untimedStage, complete)).stars(), lesson);
            assertNull(grader.finalizeUpload(issued, metadata, List.of(opening, wrong, secondStage,
                    event("stage", timing(113000, 112000), "{}", finished), complete)), lesson);
        }
    }

    private static String timing(int elapsedMs, int activePlayMs) {
        return """
                {"elapsedMs":%d,"details":{"activePlayMs":%d}}
                """.formatted(elapsedMs, activePlayMs);
    }

    private PendingAttemptGrading.Event event(String kind, String raw, String grade, Instant time) throws Exception {
        return new PendingAttemptGrading.Event(((ObjectNode) json.readTree(raw)).put("kind", kind),
                json.readTree(grade), time);
    }
}
