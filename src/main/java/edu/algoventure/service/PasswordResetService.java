package edu.algoventure.service;

import edu.algoventure.config.PasswordResetProperties;
import edu.algoventure.exception.ApplicationException;
import edu.algoventure.integration.PasswordResetMail;
import edu.algoventure.model.PasswordResetToken;
import edu.algoventure.repository.AccountRepository;
import edu.algoventure.repository.PasswordResetTokenRepository;
import edu.algoventure.security.PasswordPolicy;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Locale;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class PasswordResetService {
  private static final SecureRandom RANDOM = new SecureRandom();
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
    if (tokens.countByUserIdAndCreatedAtAfter(account.getId(), cutoff) >= REQUEST_LIMIT) return;
    tokens.deleteExpiredForUser(account.getId(), cutoff);
    tokens.invalidateUnusedForUser(account.getId(), now);
    var bytes = new byte[32];
    RANDOM.nextBytes(bytes);
    String raw = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    tokens.save(new PasswordResetToken(account.getId(), hash(raw), account.getAuthVersion(),
        now, now.plus(properties.ttl())));
    events.publishEvent(new PasswordResetMail.Delivery(account.getEmail(), raw));
  }

  @Transactional
  public void reset(String raw, String newPassword) {
    PasswordPolicy.requireBcryptLength(newPassword);
    String hash = hash(raw);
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
    return ApplicationException.validationFailed("Liên kết đặt lại mật khẩu không hợp lệ hoặc đã hết hạn.");
  }

  private static String hash(String token) {
    try {
      return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
          .digest(token.getBytes(StandardCharsets.US_ASCII)));
    } catch (NoSuchAlgorithmException e) {
      throw new IllegalStateException("SHA-256 is unavailable.", e);
    }
  }
}
