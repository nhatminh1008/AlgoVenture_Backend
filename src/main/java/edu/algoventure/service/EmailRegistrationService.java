package edu.algoventure.service;

import edu.algoventure.dto.request.RegistrationRequests;
import edu.algoventure.enums.UserRole;
import edu.algoventure.enums.UserStatus;
import edu.algoventure.exception.ApplicationError;
import edu.algoventure.exception.ApplicationException;
import edu.algoventure.integration.PasswordResetMail;
import edu.algoventure.model.EmailRegistration;
import edu.algoventure.repository.EmailRegistrationRepository;
import edu.algoventure.security.PasswordPolicy;
import edu.algoventure.security.RegistrationProofs;
import edu.algoventure.security.OtpProofs;

import java.time.Duration;
import java.time.Instant;
import java.util.Locale;
import java.util.UUID;

import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class EmailRegistrationService {
    private static final Duration TTL = Duration.ofMinutes(15);
    private static final Duration RESEND_WAIT = Duration.ofSeconds(60);
    private static final int SEND_LIMIT_PER_EMAIL = 5;
    private static final int SEND_LIMIT_PER_SOURCE = 30;
    private static final int VERIFY_LIMIT_PER_SOURCE = 60;

    private final EmailRegistrationRepository registrations;
    private final AuthRateLimiter rateLimiter;
    private final RegistrationProofs proofs;
    private final AccountService accounts;
    private final AuditService audit;
    private final PasswordEncoder passwords;
    private final PasswordResetMail mail;
    private final ApplicationEventPublisher events;
    private final GuestBubbleTransferService guestBubble;

    @Transactional
    public Challenge start(String email, String source) {
        requireEnabled();
        String normalized = email.toLowerCase(Locale.ROOT);
        rateLimiter.checkRegistration("send-ip", source, SEND_LIMIT_PER_SOURCE);
        rateLimiter.checkRegistration("send-email", normalized, SEND_LIMIT_PER_EMAIL);
        rejectExistingAccount(normalized);
        var now = Instant.now();
        registrations.deleteExpired(now.minus(Duration.ofDays(1)));
        UUID id = UUID.randomUUID();
        var issued = proofs.generate(id, null);
        if (registrations.insertIfAbsent(id, normalized, issued.otpMac(), issued.linkHash(), now, now.plus(TTL)) == 1) {
            return deliver(id, normalized, issued, now);
        }
        return reissue(registrations.lockByEmail(normalized).orElseThrow(this::invalidProof), now);
    }

    @Transactional
    public Challenge resend(UUID id, String source) {
        requireEnabled();
        rateLimiter.checkRegistration("send-ip", source, SEND_LIMIT_PER_SOURCE);
        var email = registrations.findEmailById(id).orElseThrow(this::invalidProof);
        rateLimiter.checkRegistration("send-email", email, SEND_LIMIT_PER_EMAIL);
        return reissue(registrations.lockById(id).orElseThrow(this::invalidProof), Instant.now());
    }

    @Transactional(noRollbackFor = InvalidProof.class)
    public Verified verify(RegistrationRequests.Verify request, String source) {
        requireEnabled();
        rateLimiter.checkRegistration("verify-ip", source, VERIFY_LIMIT_PER_SOURCE);
        if ((request.otp() == null) == (request.token() == null)) {
            throw ApplicationException.validationFailed("Hãy gửi mã OTP hoặc token trong liên kết xác thực.");
        }
        PasswordPolicy.requireRegistrationPassword(request.password());
        var registration = registrations.lockById(request.registrationId()).orElseThrow(this::invalidProof);
        var now = Instant.now();
        if (registration.getVerifiedAt() != null) throw invalidProof();
        if (!registration.getExpiresAt().isAfter(now)) {
            throw new InvalidProof("Mã hoặc liên kết xác thực đã hết hạn. Vui lòng gửi lại mã.");
        }
        if (registration.getFailedAttempts() >= EmailRegistration.MAX_FAILED_ATTEMPTS) {
            throw new InvalidProof("Bạn đã vượt quá số lần thử. Vui lòng gửi lại mã.");
        }

        boolean valid = request.otp() != null
                ? OtpProofs.matches(registration.getOtpMac(), proofs.otpMac(registration.getId(), request.otp()))
                : OtpProofs.matches(registration.getLinkHash(), OtpProofs.hash(request.token()));
        if (!valid) {
            registration.recordFailedAttempt();
            throw invalidProof();
        }

        rejectExistingAccount(registration.getEmail());
        String userId = UUID.randomUUID().toString();
        accounts.create(userId, registration.getEmail(), request.fullName().strip(),
                passwords.encode(request.password()), UserRole.LEARNER, UserStatus.ACTIVE);
        if (request.username() != null) accounts.initializeUsername(userId, request.username());
        UUID guestTrialId = guestBubble.registerTrial(userId, request.guestTrial());
        registration.markVerified(now);
        audit.log(userId, "learner.register");
        return new Verified(userId, UserRole.LEARNER.value(), guestTrialId);
    }

    private Challenge reissue(EmailRegistration registration, Instant now) {
        rejectExistingAccount(registration.getEmail());
        if (registration.getVerifiedAt() != null) throw invalidProof();
        if (registration.getIssuedAt().plus(RESEND_WAIT).isAfter(now)) {
            throw ApplicationException.rateLimited("Vui lòng đợi 60 giây trước khi yêu cầu mã mới.");
        }
        var issued = proofs.generate(registration.getId(), registration.getOtpMac());
        registration.reissue(issued.otpMac(), issued.linkHash(), now, now.plus(TTL));
        return deliver(registration.getId(), registration.getEmail(), issued, now);
    }

    private Challenge deliver(UUID id, String email, RegistrationProofs.Proofs issued, Instant now) {
        events.publishEvent(new PasswordResetMail.RegistrationDelivery(email, id, issued.otp(), issued.token(), TTL.toMinutes()));
        return new Challenge(id, mask(email), now.plus(TTL), RESEND_WAIT.toSeconds());
    }

    private static String mask(String email) {
        return email.substring(0, 1) + "***" + email.substring(email.lastIndexOf('@'));
    }

    private void rejectExistingAccount(String email) {
        if (accounts.existsByEmail(email)) throw ApplicationException.resourceConflict("Email đã được sử dụng.");
    }

    private void requireEnabled() {
        if (!proofs.enabled() || !mail.registrationEnabled()) {
            throw ApplicationException.serviceUnavailable("Dịch vụ xác thực email chưa sẵn sàng. Vui lòng thử lại sau.");
        }
    }

    private InvalidProof invalidProof() {
        return new InvalidProof("Mã hoặc liên kết xác thực không hợp lệ.");
    }

    private static final class InvalidProof extends ApplicationException {
        InvalidProof(String message) {
            super(ApplicationError.VALIDATION_FAILED, message);
        }
    }

    public record Challenge(UUID registrationId, String maskedEmail, Instant expiresAt, long resendAfterSeconds) {
    }

    public record Verified(String userId, String role, UUID guestBubbleTrialId) {
    }
}
