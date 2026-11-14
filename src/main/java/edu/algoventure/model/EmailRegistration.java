package edu.algoventure.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;
import java.util.UUID;

import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

@Entity
@Table(name = "email_registrations")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class EmailRegistration {
    public static final int MAX_FAILED_ATTEMPTS = 5;

    @Id
    private UUID id;

    @Column(nullable = false, length = 254)
    private String email;

    @Column(nullable = false, length = 64)
    private String otpMac;

    @Column(nullable = false, length = 64)
    private String linkHash;

    @Column(nullable = false)
    private Instant issuedAt;

    @Column(nullable = false)
    private Instant expiresAt;

    @Column(nullable = false)
    private int failedAttempts;

    private Instant verifiedAt;

    public void reissue(String otpMac, String linkHash, Instant now, Instant expiresAt) {
        this.otpMac = otpMac;
        this.linkHash = linkHash;
        this.issuedAt = now;
        this.expiresAt = expiresAt;
        this.failedAttempts = 0;
    }

    public void recordFailedAttempt() {
        failedAttempts++;
    }

    public void markVerified(Instant now) {
        verifiedAt = now;
    }
}
