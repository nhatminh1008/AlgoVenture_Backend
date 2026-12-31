package edu.algoventure.service;

import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Expiry is independent of the Unity process, HTTP polling and Redis availability. */
@Component
@EnableScheduling
@ConditionalOnProperty(name = "app.quiz.expiry-enabled", havingValue = "true", matchIfMissing = true)
@RequiredArgsConstructor
@Slf4j
public class QuizExpiryJob {
    private final JdbcTemplate jdbc;
    private final QuizSessions sessions;

    private record Pending(String id, String user, String quiz) {}

    @Scheduled(fixedDelayString = "${app.quiz.expiry-ms:2000}", initialDelayString = "${app.quiz.expiry-ms:2000}")
    public void expire() {
        var due = jdbc.query("""
                SELECT id, user_id, quiz_id FROM quiz_sessions
                 WHERE ended_at IS NULL AND next_check_at <= statement_timestamp()
                 ORDER BY next_check_at, id LIMIT 128
                """, (r, i) -> new Pending(r.getString(1), r.getString(2), r.getString(3)));
        for (var row : due) {
            try {
                // Each transaction rechecks ownership, end marker, extensions and pauses.
                sessions.expireFor(row.user(), row.quiz());
            } catch (RuntimeException ex) {
                log.error("Could not settle quiz session {}", row.id(), ex);
                jdbc.update("""
                        UPDATE quiz_sessions SET next_check_at=statement_timestamp() + interval '30 seconds'
                         WHERE id=? AND ended_at IS NULL AND next_check_at <= statement_timestamp()
                        """, row.id());
            }
        }
    }
}
