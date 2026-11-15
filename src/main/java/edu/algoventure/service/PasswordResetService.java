package edu.algoventure.service;

import edu.algoventure.config.PasswordResetProperties;
import edu.algoventure.exception.ApplicationException;
import edu.algoventure.integration.PasswordResetMail;
import edu.algoventure.model.PasswordResetToken;
import edu.algoventure.repository.AccountRepository;
import edu.algoventure.repository.PasswordResetTokenRepository;
import edu.algoventure.security.OtpProofs;
import edu.algoventure.security.PasswordPolicy;

import java.time.Duration;
import java.time.Instant;
import java.util.Locale;

import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class PasswordResetService {
    private static final Duration REQUEST_WINDOW = Duration.ofMinutes(30);
    private static final int REQUEST_LIMIT = 5;
    private final AccountRepository accounts;
    private final PasswordResetTokenRepository tokens;
    private final PasswordEncoder passwords;
    private final PasswordResetProperties properties;
    private final PasswordResetMail mail;
    private final AuditService audit;
    private final ApplicationEventPublisher events;

    @Transactional
    public void request(String email) {
        if (!mail.enabled()) return;

        var normalizedEmail = email.toLowerCase(Locale.ROOT);
        var account = accounts.findIdByEmail(normalizedEmail).flatMap(accounts::lockById).orElse(null);
        if (account == null || !account.getStatus().allowsAuthentication()
                || !normalizedEmail.equals(account.getEmail())) return;

        var now = Instant.now();
        var cutoff = now.minus(REQUEST_WINDOW);
        if (tokens.countByUserIdAndOtpGrantFalseAndCreatedAtAfter(account.getId(), cutoff) >= REQUEST_LIMIT) return;
        tokens.deleteExpiredForUser(account.getId(), cutoff);
        tokens.invalidateUnusedLinks(account.getId(), now);
        String raw = OtpProofs.newToken();
        tokens.save(new PasswordResetToken(account.getId(), OtpProofs.hash(raw), account.getAuthVersion(),
                now, now.plus(properties.ttl())));
        events.publishEvent(new PasswordResetMail.Delivery(account.getEmail(), raw));
    }

    @Transactional
    public void reset(String raw, String newPassword) {
        PasswordPolicy.requireResetPassword(newPassword);
        String hash = OtpProofs.hash(raw);
        // Lock in the same order as issuance. Read the token after taking the account lock.
        var account = tokens.findUserIdByHash(hash).flatMap(accounts::lockById).orElseThrow(this::invalidToken);
        var token = tokens.findByTokenHash(hash).orElseThrow(this::invalidToken);
        var now = Instant.now();
        if (token.getUsedAt() != null || !token.getExpiresAt().isAfter(now)
                || !account.getStatus().allowsAuthentication() || token.getAccountVersion() != account.getAuthVersion()) {
            throw invalidToken();
        }

        account.resetPassword(passwords.encode(newPassword));
        token.markUsed(now);
        audit.log(account.getId(), "auth.password_reset");
    }

    private ApplicationException invalidToken() {
        return ApplicationException.validationFailed("Mã đặt lại mật khẩu hoặc liên kết không hợp lệ hoặc đã hết hạn.");
    }

}
