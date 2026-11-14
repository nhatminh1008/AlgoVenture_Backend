package edu.algoventure.repository;

import edu.algoventure.model.PasswordResetToken;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

public interface PasswordResetTokenRepository extends JpaRepository<PasswordResetToken, UUID> {
    @Query("select token.userId from PasswordResetToken token where token.tokenHash = :hash")
    Optional<String> findUserIdByHash(String hash);

    Optional<PasswordResetToken> findByTokenHash(String tokenHash);

    long countByUserIdAndOtpGrantFalseAndCreatedAtAfter(String userId, Instant cutoff);

    @Modifying
    @Query("update PasswordResetToken token set token.usedAt = :now where token.userId = :userId and token.otpGrant = true and token.usedAt is null")
    void invalidateUnusedOtpGrants(String userId, Instant now);

    @Modifying
    @Query("delete from PasswordResetToken token where token.userId = :userId and token.expiresAt <= :cutoff")
    void deleteExpiredForUser(String userId, Instant cutoff);

    @Modifying
    @Query("update PasswordResetToken token set token.usedAt = :now where token.userId = :userId and token.otpGrant = false and token.usedAt is null")
    void invalidateUnusedLinks(String userId, Instant now);
}
