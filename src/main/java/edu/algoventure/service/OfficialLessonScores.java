package edu.algoventure.service;

import edu.algoventure.dto.response.LessonAttemptScore;
import java.util.Optional;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
public class OfficialLessonScores {
    private final JdbcTemplate jdbc;

    public void persist(String userId, LessonAttemptScore result) {
        jdbc.update("""
                insert into lesson_attempt_scores
                    (user_id, client_attempt_id, configuration_version, valid_moves, verified_errors, score, stars, time_score)
                values (?, ?, ?, ?, ?, ?, ?, ?)
                """, userId, result.clientAttemptId(), result.configurationVersion(), result.validMoves(),
                result.verifiedErrors(), result.score(), result.stars(), result.timeScore());
    }

    public Optional<LessonAttemptScore> find(String userId, String attemptId) {
        return jdbc.query("""
                select configuration_version, valid_moves, verified_errors, score, stars, time_score
                from lesson_attempt_scores where user_id = ? and client_attempt_id = ?
                """, (row, number) -> new LessonAttemptScore(attemptId, row.getObject("configuration_version", Long.class),
                row.getInt("valid_moves"), row.getInt("verified_errors"), row.getObject("score", Integer.class), row.getInt("stars"), row.getObject("time_score", Integer.class)),
                userId, attemptId).stream().findFirst();
    }
}
