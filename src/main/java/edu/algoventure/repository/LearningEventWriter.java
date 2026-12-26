package edu.algoventure.repository;

import edu.algoventure.model.LearningAttempt;
import edu.algoventure.model.LearningInteraction;
import jakarta.persistence.EntityManager;
import java.time.ZoneOffset;
import java.util.Collections;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** Used inside the upload transaction, after locking the owner and replaying the entire prefix. */
@Repository
@RequiredArgsConstructor
public class LearningEventWriter {
    private static final int ROWS_PER_INSERT = 64;
    private static final String INSERT = """
            insert into learning_interactions
                (user_id, client_attempt_id, sequence_no, event_id, kind, occurred_at, raw_event, evaluation, received_at)
            values
            """;

    private final EntityManager entityManager;
    private final JdbcTemplate jdbc;

    public LearningAttempt create(LearningAttempt attempt) {
        // The locked lookup already established absence. Flush the parent for the event and score FKs.
        entityManager.persist(attempt);
        entityManager.flush();
        return attempt;
    }

    public void append(List<LearningInteraction> events) {
        for (int start = 0; start < events.size(); start += ROWS_PER_INSERT) {
            var rows = events.subList(start, Math.min(start + ROWS_PER_INSERT, events.size()));
            String values = String.join(",", Collections.nCopies(rows.size(), "(?,?,?,?,?,?,?,?,?)"));
            // No upsert. A conflict must roll back all the batches together with the score and ACK.
            int inserted = jdbc.update(INSERT + values, statement -> {
                int i = 0;
                for (var row : rows) {
                    statement.setString(++i, row.getUserId());
                    statement.setString(++i, row.getClientAttemptId());
                    statement.setInt(++i, row.getSequenceNo());
                    statement.setString(++i, row.getEventId());
                    statement.setString(++i, row.getKind());
                    statement.setObject(++i, row.getOccurredAt().atOffset(ZoneOffset.UTC));
                    statement.setString(++i, row.getRawEvent());
                    statement.setString(++i, row.getEvaluation());
                    statement.setObject(++i, row.getReceivedAt().atOffset(ZoneOffset.UTC));
                }
            });
            if (inserted != rows.size()) throw new IllegalStateException("Incomplete gameplay event insert");
        }
    }
}
