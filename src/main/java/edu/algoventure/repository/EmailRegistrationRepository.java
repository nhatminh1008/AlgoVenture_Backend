package edu.algoventure.repository;

import edu.algoventure.model.EmailRegistration;
import jakarta.persistence.LockModeType;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

public interface EmailRegistrationRepository extends JpaRepository<EmailRegistration, UUID> {
    @Modifying
    @Query(value = """
            INSERT INTO email_registrations (id, email, otp_mac, link_hash, issued_at, expires_at)
            VALUES (:id, :email, :otpMac, :linkHash, :issuedAt, :expiresAt)
            ON CONFLICT (email) DO NOTHING
            """, nativeQuery = true)
    int insertIfAbsent(UUID id, String email, String otpMac, String linkHash, Instant issuedAt, Instant expiresAt);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select registration from EmailRegistration registration where registration.email = :email")
    Optional<EmailRegistration> lockByEmail(String email);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select registration from EmailRegistration registration where registration.id = :id")
    Optional<EmailRegistration> lockById(UUID id);

    @Query("select registration.email from EmailRegistration registration where registration.id = :id")
    Optional<String> findEmailById(UUID id);

    @Modifying
    @Query("delete from EmailRegistration registration where registration.expiresAt < :cutoff")
    int deleteExpired(Instant cutoff);
}
