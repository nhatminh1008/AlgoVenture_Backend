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
@Table(name = "password_reset_tokens")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class PasswordResetToken {
    @Id
    private UUID id;

    @Column(nullable = false, length = 36)
    private String userId;

    @Column(nullable = false, length = 64)
    private String tokenHash;

    @Column(nullable = false)
    private long accountVersion;

    @Column(nullable = false)
    private Instant createdAt;

    @Column(nullable = false)
    private Instant expiresAt;

    private Instant usedAt;

    @Column(nullable = false)
    private boolean otpGrant;

    public PasswordResetToken(String userId, String tokenHash, long accountVersion, Instant createdAt, Instant expiresAt) {
        this(userId, tokenHash, accountVersion, createdAt, expiresAt, false);
    }

    public static PasswordResetToken otpGrant(String userId, String tokenHash, long accountVersion, Instant now, Instant expiresAt) {
        return new PasswordResetToken(userId, tokenHash, accountVersion, now, expiresAt, true);
    }

    private PasswordResetToken(String userId, String tokenHash, long accountVersion,
                               Instant createdAt, Instant expiresAt, boolean otpGrant) {
        this.id = UUID.randomUUID();
        this.otpGrant = otpGrant;
        this.userId = userId;
        this.tokenHash = tokenHash;
        this.accountVersion = accountVersion;
        this.createdAt = createdAt;
        this.expiresAt = expiresAt;
    }

    public void markUsed(Instant now) {
        this.usedAt = now;
    }
}
