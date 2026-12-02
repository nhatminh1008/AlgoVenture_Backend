package edu.algoventure.service;

import edu.algoventure.enums.UserRole;
import edu.algoventure.exception.ApplicationError;
import edu.algoventure.exception.ApplicationException;
import edu.algoventure.integration.PasswordResetMail;
import edu.algoventure.model.Account;
import edu.algoventure.repository.AccountRepository;
import edu.algoventure.security.JwtTokenService;
import edu.algoventure.security.OtpProofs;
import edu.algoventure.security.PasswordPolicy;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class GameCredentialService {
    private static final Duration CODE_TTL = Duration.ofMinutes(10);
    private static final Duration GRANT_TTL = Duration.ofMinutes(5);
    private static final Duration RESEND_WAIT = Duration.ofSeconds(60);
    private static final int MAX_FAILURES = 5;
    private static final String EMAIL = "email";
    private static final String PASSWORD = "password";

    private final AccountRepository accounts;
    private final JdbcTemplate jdbc;
    private final AuthRateLimiter rateLimiter;
    private final PasswordEncoder passwords;
    private final PasswordResetMail mail;
    private final ApplicationEventPublisher events;
    private final AuditService audit;
    private final OtpProofs proofs;

    public GameCredentialService(AccountRepository accounts, JdbcTemplate jdbc, AuthRateLimiter rateLimiter,
            PasswordEncoder passwords, PasswordResetMail mail, ApplicationEventPublisher events, AuditService audit,
            @Value("${app.auth.password-reset.otp-secret:}") String encodedKey) {
        this.accounts = accounts;
        this.jdbc = jdbc;
        this.rateLimiter = rateLimiter;
        this.passwords = passwords;
        this.mail = mail;
        this.events = events;
        this.audit = audit;
        this.proofs = new OtpProofs(encodedKey, "PASSWORD_RESET_OTP_SECRET");
    }

    @Transactional
    public Challenge requestCurrentEmail(JwtAuthenticationToken auth, String currentEmail, String source) {
        var account = lockAccount(auth);
        requireEmailChangeAllowed(account);
        if (!account.getEmail().equals(normalizeEmail(currentEmail))) {
            throw ApplicationException.validationFailed("Email không khớp với email hiện tại của tài khoản.");
        }
        return issueCurrentCode(auth, account, EMAIL, source);
    }

    @Transactional
    public Challenge requestPassword(JwtAuthenticationToken auth, String source) {
        return issueCurrentCode(auth, lockAccount(auth), PASSWORD, source);
    }

    private Challenge issueCurrentCode(JwtAuthenticationToken auth, Account account, String purpose, String source) {
        requireCodeDelivery();
        var now = Instant.now();
        var previous = find(account.getId(), purpose);
        if (previous != null) requireResendAvailable(previous.issuedAt(), now);
        checkSendLimit(account, source);

        var id = UUID.randomUUID();
        var expiresAt = now.plus(CODE_TTL);
        var currentCode = proofs.issue(context(id, "current"), null);
        jdbc.update("""
                INSERT INTO game_credential_challenges
                    (user_id, purpose, challenge_id, session_hash, account_version, current_code_mac, issued_at, expires_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                ON CONFLICT (user_id, purpose) DO UPDATE SET
                    challenge_id = EXCLUDED.challenge_id, session_hash = EXCLUDED.session_hash,
                    account_version = EXCLUDED.account_version, current_code_mac = EXCLUDED.current_code_mac,
                    new_email = NULL, new_code_mac = NULL, current_verified_at = NULL,
                    issued_at = EXCLUDED.issued_at, expires_at = EXCLUDED.expires_at,
                    password_grant_hash = NULL, failed_attempts = 0
                """, account.getId(), purpose, id, sessionHash(auth), account.getAuthVersion(),
                currentCode.mac(), Timestamp.from(now), Timestamp.from(expiresAt));
        events.publishEvent(new PasswordResetMail.OtpDelivery(account.getEmail(), currentCode.value(),
                CODE_TTL.toMinutes(), EMAIL.equals(purpose) ? "xác nhận email hiện tại" : "đổi mật khẩu"));
        return new Challenge(id, expiresAt, RESEND_WAIT.toSeconds());
    }

    @Transactional(noRollbackFor = InvalidProof.class)
    public void verifyCurrentEmail(JwtAuthenticationToken auth, UUID id, String otp) {
        var account = lockAccount(auth);
        var challenge = requireChallenge(auth, account, EMAIL, id);
        if (challenge.currentVerified() || challenge.newMac() != null) throw new InvalidProof();
        verifyCode(account, EMAIL, challenge, challenge.currentMac(), "current", otp);
        var now = Instant.now();
        jdbc.update("""
                UPDATE game_credential_challenges SET current_verified_at = ?, expires_at = ?
                WHERE user_id = ? AND purpose = ?
                """, Timestamp.from(now), Timestamp.from(now.plus(CODE_TTL)), account.getId(), EMAIL);
    }

    @Transactional
    public Challenge requestNewEmail(JwtAuthenticationToken auth, UUID id, String newEmail, String source) {
        var account = lockAccount(auth);
        var challenge = requireChallenge(auth, account, EMAIL, id);
        if (!challenge.currentVerified()) throw new InvalidProof();
        requireCodeDelivery();
        String normalizedEmail = normalizeEmail(newEmail);
        validateNewEmail(account, normalizedEmail);

        var now = Instant.now();
        if (challenge.newMac() != null) requireResendAvailable(challenge.issuedAt(), now);
        checkSendLimit(account, source);
        rateLimiter.checkGameCredentials("send-email", normalizedEmail, 5);
        OtpProofs.Code code;
        do {
            code = proofs.issue(context(id, "new"), challenge.newMac());
        } while (OtpProofs.matches(challenge.currentMac(), proofs.mac(context(id, "current"), code.value())));
        var expiresAt = now.plus(CODE_TTL);
        jdbc.update("""
                UPDATE game_credential_challenges SET new_email = ?, new_code_mac = ?, failed_attempts = 0,
                    issued_at = ?, expires_at = ?
                WHERE user_id = ? AND purpose = ?
                """, normalizedEmail, code.mac(), Timestamp.from(now), Timestamp.from(expiresAt), account.getId(), EMAIL);
        events.publishEvent(new PasswordResetMail.OtpDelivery(normalizedEmail, code.value(),
                CODE_TTL.toMinutes(), "xác thực email mới"));
        return new Challenge(id, expiresAt, RESEND_WAIT.toSeconds());
    }

    @Transactional(noRollbackFor = InvalidProof.class)
    public void changeEmail(JwtAuthenticationToken auth, UUID id, String otp) {
        var account = lockAccount(auth);
        var challenge = requireChallenge(auth, account, EMAIL, id);
        if (!challenge.currentVerified() || challenge.newMac() == null) throw new InvalidProof();
        verifyCode(account, EMAIL, challenge, challenge.newMac(), "new", otp);

        validateNewEmail(account, challenge.newEmail());
        account.changeEmail(challenge.newEmail());
        try {
            accounts.flush();
        } catch (DataIntegrityViolationException conflict) {
            throw ApplicationException.resourceConflict("Email đã được sử dụng.");
        }
        remove(account, EMAIL);
        audit.logAccountChange(account.getId(), "auth.email_change", account.getId(), List.of("email"));
    }

    @Transactional(noRollbackFor = InvalidProof.class)
    public Grant verifyPassword(JwtAuthenticationToken auth, UUID id, String otp) {
        var account = lockAccount(auth);
        var challenge = requireChallenge(auth, account, PASSWORD, id);
        verifyCode(account, PASSWORD, challenge, challenge.currentMac(), "current", otp);

        String token = OtpProofs.newToken();
        var expiresAt = Instant.now().plus(GRANT_TTL);
        jdbc.update("""
                UPDATE game_credential_challenges SET password_grant_hash = ?, expires_at = ?
                WHERE user_id = ? AND purpose = ?
                """, OtpProofs.hash(token), Timestamp.from(expiresAt), account.getId(), PASSWORD);
        return new Grant(token, expiresAt);
    }

    @Transactional
    public void changePassword(JwtAuthenticationToken auth, String token, String password, String confirmation) {
        var account = lockAccount(auth);
        var challenge = requireChallenge(auth, account, PASSWORD, null);
        if (challenge.grantHash() == null || !OtpProofs.matches(challenge.grantHash(), OtpProofs.hash(token))) {
            throw new InvalidProof();
        }
        PasswordPolicy.requireResetPassword(password);
        if (!password.equals(confirmation)) throw ApplicationException.validationFailed("Mật khẩu xác nhận chưa khớp.");
        if (passwords.matches(password, account.getPasswordHash())) {
            throw ApplicationException.validationFailed("Mật khẩu mới phải khác mật khẩu hiện tại.");
        }
        account.resetPassword(passwords.encode(password));
        remove(account, PASSWORD);
        audit.log(account.getId(), "auth.password_change");
    }

    private void verifyCode(Account account, String purpose, Pending challenge, String expected, String address, String otp) {
        if (!proofs.enabled() || challenge.grantHash() != null || challenge.failedAttempts() >= MAX_FAILURES) {
            throw new InvalidProof();
        }
        if (!OtpProofs.matches(expected, proofs.mac(context(challenge.id(), address), otp))) {
            jdbc.update("""
                    UPDATE game_credential_challenges SET failed_attempts = failed_attempts + 1
                    WHERE user_id = ? AND purpose = ?
                    """, account.getId(), purpose);
            throw new InvalidProof();
        }
    }

    private Pending requireChallenge(JwtAuthenticationToken auth, Account account, String purpose, UUID id) {
        var challenge = find(account.getId(), purpose);
        if (challenge == null || (id != null && !challenge.id().equals(id))
                || challenge.version() != account.getAuthVersion() || !challenge.expiresAt().isAfter(Instant.now())
                || !OtpProofs.matches(challenge.sessionHash(), sessionHash(auth))) {
            throw new InvalidProof();
        }
        return challenge;
    }

    private Pending find(String userId, String purpose) {
        return jdbc.query("""
                SELECT challenge_id, session_hash, account_version, new_email, current_code_mac, new_code_mac,
                       password_grant_hash, issued_at, expires_at, failed_attempts, current_verified_at IS NOT NULL AS current_verified
                FROM game_credential_challenges WHERE user_id = ? AND purpose = ?
                """, (row, rowNumber) -> new Pending(row.getObject("challenge_id", UUID.class), row.getString("session_hash"),
                row.getLong("account_version"), row.getString("new_email"), row.getString("current_code_mac"),
                row.getString("new_code_mac"), row.getString("password_grant_hash"), row.getTimestamp("issued_at").toInstant(),
                row.getTimestamp("expires_at").toInstant(), row.getInt("failed_attempts"),
                row.getBoolean("current_verified")), userId, purpose)
                .stream().findFirst().orElse(null);
    }

    private void remove(Account account, String purpose) {
        jdbc.update("DELETE FROM game_credential_challenges WHERE user_id = ? AND purpose = ?", account.getId(), purpose);
    }

    private Account lockAccount(JwtAuthenticationToken auth) {
        var jwt = auth.getToken();
        var account = accounts.lockById(jwt.getClaimAsString("userId")).orElseThrow(GameCredentialService::expired);
        if (!account.getStatus().allowsAuthentication() || !account.getEmail().equals(jwt.getSubject())
                || !Long.toString(account.getAuthVersion()).equals(jwt.getClaimAsString(JwtTokenService.AUTH_VERSION_CLAIM))) {
            throw expired();
        }
        return account;
    }

    private void validateNewEmail(Account account, String newEmail) {
        requireEmailChangeAllowed(account);
        if (account.getEmail().equals(newEmail)) throw ApplicationException.validationFailed("Email mới phải khác email hiện tại.");
        if (accounts.existsByEmail(newEmail)) throw ApplicationException.resourceConflict("Email đã được sử dụng.");
    }

    private static void requireEmailChangeAllowed(Account account) {
        if (account.getRole() == UserRole.ADMIN) throw ApplicationException.validationFailed("Không thể thay đổi email quản trị viên.");
    }

    private void requireCodeDelivery() {
        if (!proofs.enabled() || !mail.enabled()) {
            throw ApplicationException.serviceUnavailable("Dịch vụ gửi mã xác thực chưa sẵn sàng. Vui lòng thử lại sau.");
        }
    }

    private void checkSendLimit(Account account, String source) {
        rateLimiter.checkGameCredentials("send-ip", source, 30);
        rateLimiter.checkGameCredentials("send-account", account.getId(), 5);
    }

    private static void requireResendAvailable(Instant issuedAt, Instant now) {
        if (issuedAt.plus(RESEND_WAIT).isAfter(now)) {
            throw ApplicationException.rateLimited("Vui lòng chờ 60 giây trước khi gửi lại mã.");
        }
    }

    private static String normalizeEmail(String email) { return email.strip().toLowerCase(Locale.ROOT); }

    private static String context(UUID id, String address) { return "game-credential:" + id + ":" + address; }

    private static String sessionHash(JwtAuthenticationToken auth) { return OtpProofs.hash(auth.getToken().getTokenValue()); }

    private static ApplicationException expired() {
        return ApplicationException.authenticationFailed("Phiên đăng nhập đã hết hiệu lực. Vui lòng đăng nhập lại.");
    }

    private static final class InvalidProof extends ApplicationException {
        private InvalidProof() {
            super(ApplicationError.VALIDATION_FAILED, "Mã xác thực không hợp lệ hoặc đã hết hạn. Vui lòng kiểm tra mã hoặc yêu cầu mã mới.");
        }
    }

    private record Pending(UUID id, String sessionHash, long version, String newEmail, String currentMac, String newMac,
                           String grantHash, Instant issuedAt, Instant expiresAt, int failedAttempts, boolean currentVerified) {}
    public record Challenge(UUID challengeId, Instant expiresAt, long resendAfterSeconds) {}
    public record Grant(String token, Instant expiresAt) {
        @Override public String toString() { return "Verified game password change"; }
    }
}
