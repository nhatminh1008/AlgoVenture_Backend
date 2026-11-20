package db.migration;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import edu.algoventure.enums.GameDifficulty;
import edu.algoventure.service.GameStageScores;
import edu.algoventure.service.PendingAttemptGrading;
import edu.algoventure.service.impl.GameplayObservationEvaluator;
import java.sql.SQLException;
import java.util.ArrayList;
import org.flywaydb.core.api.migration.BaseJavaMigration;
import org.flywaydb.core.api.migration.Context;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;

public class V50__finalize_pending_attempt_scores extends BaseJavaMigration {
    @Override
    public void migrate(Context context) throws Exception {
        var connection = context.getConnection();
        var json = new ObjectMapper().registerModule(new JavaTimeModule());
        var jdbc = new JdbcTemplate(new SingleConnectionDataSource(connection, true));
        var stageScores = new GameStageScores(jdbc);
        var grader = new PendingAttemptGrading(json, stageScores);
        var evaluator = new GameplayObservationEvaluator(json);
        jdbc.execute("ALTER TABLE learning_attempts ADD COLUMN finalized_legacy_score TEXT");

        // A Unity client may have already acknowledged and deleted its local copy of the log.
        int restoredStage = 0;
        int restoredLegacy = 0;
        int withoutFinalScore = 0;
        try (var pending = connection.prepareStatement("""
                SELECT a.user_id, a.client_attempt_id, a.lesson_id, a.metadata, a.event_count,
                       c.assignment_id, c.difficulty, c.input_json, c.result_config, c.time_limit_seconds, c.issued_at
                FROM learning_attempts a
                JOIN game_challenges c ON c.id = a.client_attempt_id AND c.user_id = a.user_id AND c.lesson_id = a.lesson_id
                WHERE a.status = 'completed' AND c.issued_at IS NOT NULL
                  AND NOT EXISTS (SELECT 1 FROM accepted_attempts r
                                  WHERE r.user_id = a.user_id AND r.client_attempt_id = a.client_attempt_id)
                  AND NOT EXISTS (SELECT 1 FROM game_stage_scores s
                                  WHERE s.user_id = a.user_id AND s.client_attempt_id = a.client_attempt_id AND s.terminal)
                """);
             var log = connection.prepareStatement("""
                SELECT raw_event, evaluation, received_at FROM learning_interactions
                WHERE user_id = ? AND client_attempt_id = ? ORDER BY sequence_no
                """)) {
            pending.setFetchSize(128);
            try (var rows = pending.executeQuery()) {
                while (rows.next()) {
                    String user = rows.getString("user_id");
                    String id = rows.getString("client_attempt_id");
                    String config = rows.getString("result_config");
                    var issued = new PendingAttemptGrading.Issued(user, id, rows.getString("lesson_id"),
                            rows.getString("assignment_id"), GameDifficulty.fromValue(rows.getString("difficulty")),
                            rows.getObject("time_limit_seconds", Integer.class), rows.getTimestamp("issued_at").toInstant(),
                            json.readTree(rows.getString("input_json")), config == null ? null : json.readTree(config));
                    log.setString(1, user);
                    log.setString(2, id);
                    var events = new ArrayList<PendingAttemptGrading.Event>();
                    try (var items = log.executeQuery()) {
                        while (items.next()) {
                            JsonNode raw = json.readTree(items.getString("raw_event"));
                            JsonNode evaluation = json.readTree(items.getString("evaluation"));
                            events.add(new PendingAttemptGrading.Event(raw, evaluation, items.getTimestamp("received_at").toInstant()));
                        }
                    }
                    if (events.size() != rows.getInt("event_count")) {
                        withoutFinalScore++;
                        continue;
                    }
                    var metadata = json.readTree(rows.getString("metadata"));
                    grader.restoreStageScores(issued, metadata, events, evaluator);
                    var result = grader.finalizeUpload(issued, metadata, events);
                    if (result != null) {
                        int changed = jdbc.update("UPDATE learning_attempts SET finalized_legacy_score = ? WHERE user_id = ? AND client_attempt_id = ?",
                                json.writeValueAsString(result), user, id);
                        if (changed != 1) throw new SQLException("Pending learning attempt disappeared during migration");
                        restoredLegacy++;
                    } else if (stageScores.terminal(user, id).isPresent()) {
                        restoredStage++;
                    } else {
                        withoutFinalScore++;
                    }
                }
            }
        }
        LoggerFactory.getLogger(getClass()).info(
                "Pending scores restored: {} stage-based, {} legacy, {} without a verified final score",
                restoredStage, restoredLegacy, withoutFinalScore);
    }
}
