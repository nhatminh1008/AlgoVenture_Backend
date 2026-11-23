package edu.algoventure;

import static org.junit.jupiter.api.Assertions.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import edu.algoventure.enums.AttemptStatus;
import edu.algoventure.enums.GameDifficulty;
import edu.algoventure.service.GameStageScores.Replay;
import java.time.Instant;
import java.util.Map;
import org.junit.jupiter.api.Test;

class AttemptOutcomeReplayTest {
    private final ObjectMapper json = new ObjectMapper();
    private final Instant issued = Instant.parse("2026-11-01T00:00:00Z");
    private final Instant received = issued.plusSeconds(500);

    @Test void insufficientTimeMissingVersionOrContradictoryGoalOnlyRecordTheReport() {
        var replay = new Replay(GameDifficulty.EASY, 100, json.createObjectNode());
        replay.accept("started", Map.of(), -1, 0, 0, false);
        assertFalse(replay.terminalOutcome(AttemptStatus.TIMED_OUT, 1, true, false, 99_999, 99_999, issued, received).verified());
        assertTrue(replay.terminalOutcome(AttemptStatus.TIMED_OUT, 1, true, false, 100_000, 100_000, issued, received).verified());
        assertFalse(replay.terminalOutcome(AttemptStatus.TIMED_OUT, 1, false, false, 100_000, 100_000, issued, received).verified());
        assertFalse(replay.terminalOutcome(AttemptStatus.TIMED_OUT, null, true, false, 100_000, 100_000, issued, received).verified());
        assertFalse(replay.terminalOutcome(AttemptStatus.TIMED_OUT, 1, true, false, 100_000, 100_000, issued, issued).verified());
        assertFalse(replay.terminalOutcome(AttemptStatus.COMPLETED, 1, true, false, 100_000, 100_000, issued, received).verified());
        replay.accept("action", Map.of("reason", "missing_action_coordinates"), -1, 0, 1, false);
        assertFalse(replay.terminalOutcome(AttemptStatus.TIMED_OUT, 1, true, false, 100_000, 100_000, issued, received).verified());
    }

    @Test void timeoutUsesOnlyCurrentStageActiveTimeAfterSubtractingPauseAndPreviousStage() throws Exception {
        var replay = new Replay(GameDifficulty.HARD, 120, json.readTree("{\"stageTimeLimits\":[30,60,120]}"));
        replay.accept("started", Map.of(), -1, 0, 0, false);
        replay.accept("action", Map.of("serverVerified", true, "inputVerified", true, "correct", false), -1, 1000, 1, false);
        replay.accept("stage_completed", Map.of("clearedStage", 1), 10_000, 10_000, 2, false);
        replay.accept("stage", Map.of("clearedStage", 1), 10_000, 10_000, 3, false);
        replay.accept("pause", Map.of(), -1, 20_000, 4, true);
        replay.accept("resume", Map.of(), -1, 40_000, 5, false);
        assertFalse(replay.terminalOutcome(AttemptStatus.TIMED_OUT, 1, true, false, 70_000, 70_000, issued, received).verified());
        assertFalse(replay.terminalOutcome(AttemptStatus.TIMED_OUT, 1, true, false, 69_000, 90_000, issued, received).verified());
        assertTrue(replay.terminalOutcome(AttemptStatus.TIMED_OUT, 1, true, false, 70_000, 90_000, issued, received).verified());
        replay.accept("stage", Map.of(), 70_000, 90_000, 6, false);
        assertFalse(replay.terminalOutcome(AttemptStatus.TIMED_OUT, 1, true, false, 190_000, 220_000, issued, received).verified());
    }
}
