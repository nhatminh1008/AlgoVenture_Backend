package edu.algoventure.service;

import edu.algoventure.exception.ApplicationException;
import edu.algoventure.security.OtpProofs;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;

import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional(propagation = Propagation.REQUIRES_NEW, noRollbackFor = ApplicationException.class)
@RequiredArgsConstructor
public class AuthRateLimiter {
    private final JdbcTemplate jdbc;

    public void checkRegistration(String operation, String source, int limit) {
        check("registration", operation, source, limit);
    }

    public void checkPasswordReset(String operation, String source, int limit) {
        check("password_reset", operation, source, limit);
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void checkGameCredentials(String operation, String source, int limit) {
        check("game_credentials", operation, source, limit);
    }

    private void check(String flow, String operation, String source, int limit) {
        var window = Instant.now().truncatedTo(ChronoUnit.HOURS);
        jdbc.update("DELETE FROM auth_rate_limits WHERE flow = ? AND window_start < ?",
                flow, Timestamp.from(window.minus(1, ChronoUnit.HOURS)));
        int updated = jdbc.update("""
                INSERT INTO auth_rate_limits AS bucket (flow, window_start, bucket_key, attempts)
                VALUES (?, ?, ?, 1)
                ON CONFLICT (flow, window_start, bucket_key) DO UPDATE
                    SET attempts = bucket.attempts + 1
                    WHERE bucket.attempts < ?
                """, flow, Timestamp.from(window), operation + ":" + OtpProofs.hash(source), limit);
        if (updated == 0) throw ApplicationException.rateLimited("Bạn đã thử quá nhiều lần. Vui lòng thử lại sau.");
    }
}
