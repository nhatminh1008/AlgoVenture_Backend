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
@RequiredArgsConstructor
public class PasswordResetRateLimiter {
    private final JdbcTemplate jdbc;

    @Transactional(propagation = Propagation.REQUIRES_NEW, noRollbackFor = ApplicationException.class)
    public void check(String operation, String source, int limit) {
        var window = Instant.now().truncatedTo(ChronoUnit.HOURS);
        jdbc.update("DELETE FROM password_reset_rate_limits WHERE window_start < ?",
                Timestamp.from(window.minus(1, ChronoUnit.HOURS)));
        int updated = jdbc.update("""
                INSERT INTO password_reset_rate_limits (window_start, bucket_key, attempts)
                VALUES (?, ?, 1)
                ON CONFLICT (window_start, bucket_key) DO UPDATE
                    SET attempts = password_reset_rate_limits.attempts + 1
                    WHERE password_reset_rate_limits.attempts < ?
                """, Timestamp.from(window), operation + ":" + OtpProofs.hash(source), limit);
        if (updated == 0) throw ApplicationException.rateLimited("Bạn đã thử quá nhiều lần. Vui lòng thử lại sau.");
    }
}
