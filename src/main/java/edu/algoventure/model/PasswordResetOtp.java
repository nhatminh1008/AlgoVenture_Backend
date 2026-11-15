package edu.algoventure.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Duration;
import java.time.Instant;

import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

@Entity
@Table(name = "password_reset_otps")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class PasswordResetOtp {
    private static final Duration SEND_WINDOW = Duration.ofMinutes(30);
    private static final Duration RESEND_WAIT = Duration.ofSeconds(60);
    private static final int MAX_SENDS = 5;
    private static final int MAX_FAILURES = 5;

    @Id
    @Column(length = 36)
    private String userId;

    @Column(nullable = false, length = 64)
    private String codeMac;

    @Column(nullable = false)
    private long accountVersion;

    @Column(nullable = false)
    private Instant issuedAt;

    @Column(nullable = false)
    private Instant expiresAt;

    @Column(nullable = false)
    private Instant windowStartedAt;

    @Column(nullable = false)
    private int sentInWindow;

    @Column(nullable = false)
    private int failedAttempts;

    private Instant verifiedAt;

    public PasswordResetOtp(String userId) {
        this.userId = userId;
    }

    public boolean canIssue(Instant now) {
        return (issuedAt == null || !issuedAt.plus(RESEND_WAIT).isAfter(now))
                && (windowEnded(now) || sentInWindow < MAX_SENDS);
    }

    public void issue(String mac, long version, Instant now, Instant expiresAt) {
        if (windowEnded(now)) {
            windowStartedAt = now;
            sentInWindow = 0;
        }
        sentInWindow++;
        codeMac = mac;
        accountVersion = version;
        issuedAt = now;
        this.expiresAt = expiresAt;
        failedAttempts = 0;
        verifiedAt = null;
    }

    public boolean canVerify(long version, Instant now) {
        return accountVersion == version && verifiedAt == null
                && failedAttempts < MAX_FAILURES && expiresAt.isAfter(now);
    }

    public void recordFailure() {
        failedAttempts++;
    }

    public void markVerified(Instant now) {
        verifiedAt = now;
    }

    private boolean windowEnded(Instant now) {
        return windowStartedAt == null || !windowStartedAt.plus(SEND_WINDOW).isAfter(now);
    }
}
