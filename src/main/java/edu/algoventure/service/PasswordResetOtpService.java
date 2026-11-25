package edu.algoventure.service;

import edu.algoventure.exception.ApplicationError;
import edu.algoventure.exception.ApplicationException;
import edu.algoventure.integration.PasswordResetMail;
import edu.algoventure.model.Account;
import edu.algoventure.model.PasswordResetOtp;
import edu.algoventure.model.PasswordResetToken;
import edu.algoventure.repository.AccountRepository;
import edu.algoventure.repository.PasswordResetOtpRepository;
import edu.algoventure.repository.PasswordResetTokenRepository;
import edu.algoventure.security.OtpProofs;

import java.time.Duration;
import java.time.Instant;
import java.util.Locale;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class PasswordResetOtpService {
    private static final Duration OTP_TTL = Duration.ofMinutes(10);
    private static final Duration GRANT_TTL = Duration.ofMinutes(5);
    private static final int SEND_LIMIT_PER_SOURCE = 30;
    private static final int VERIFY_LIMIT_PER_SOURCE = 60;

    private final AccountRepository accounts;
    private final PasswordResetOtpRepository codes;
    private final PasswordResetTokenRepository tokens;
    private final AuthRateLimiter rateLimiter;
    private final PasswordResetMail mail;
    private final ApplicationEventPublisher events;
    private final OtpProofs proofs;

    public PasswordResetOtpService(AccountRepository accounts, PasswordResetOtpRepository codes,
                                   PasswordResetTokenRepository tokens, AuthRateLimiter rateLimiter, PasswordResetMail mail,
                                   ApplicationEventPublisher events,
                                   @Value("${app.auth.password-reset.otp-secret:}") String encodedKey) {
        this.accounts = accounts;
        this.codes = codes;
        this.tokens = tokens;
        this.rateLimiter = rateLimiter;
        this.mail = mail;
        this.events = events;
        this.proofs = new OtpProofs(encodedKey, "PASSWORD_RESET_OTP_SECRET");
    }

    @Transactional
    public void request(String email, String source) {
        if (!proofs.enabled() || !mail.enabled()) {
            throw ApplicationException.serviceUnavailable("Dịch vụ gửi mã đặt lại mật khẩu chưa sẵn sàng. Vui lòng thử lại sau.");
        }
        rateLimiter.checkPasswordReset("reset-send-ip", source, SEND_LIMIT_PER_SOURCE);

        var account = lockEligibleAccount(email);
        if (account == null) return;
        var now = Instant.now();
        var code = codes.findById(account.getId()).orElseGet(() -> new PasswordResetOtp(account.getId()));
        if (!code.canIssue(now)) return;

        var issued = proofs.issue(context(account), code.getCodeMac());
        code.issue(issued.mac(), account.getAuthVersion(), now, now.plus(OTP_TTL));
        codes.save(code);
        tokens.invalidateUnusedOtpGrants(account.getId(), now);
        events.publishEvent(new PasswordResetMail.OtpDelivery(account.getEmail(), issued.value(), OTP_TTL.toMinutes()));
    }

    @Transactional(noRollbackFor = InvalidOtp.class)
    public Verified verify(String email, String otp, String source) {
        rateLimiter.checkPasswordReset("reset-verify-ip", source, VERIFY_LIMIT_PER_SOURCE);
        if (!proofs.enabled()) throw new InvalidOtp();

        var account = lockEligibleAccount(email);
        if (account == null) throw new InvalidOtp();
        var code = codes.findById(account.getId()).orElseThrow(InvalidOtp::new);
        var now = Instant.now();
        if (!code.canVerify(account.getAuthVersion(), now)) throw new InvalidOtp();
        if (!OtpProofs.matches(code.getCodeMac(), proofs.mac(context(account), otp))) {
            code.recordFailure();
            throw new InvalidOtp();
        }

        code.markVerified(now);
        String grant = OtpProofs.newToken();
        var expiresAt = now.plus(GRANT_TTL);
        tokens.save(PasswordResetToken.otpGrant(account.getId(), OtpProofs.hash(grant),
                account.getAuthVersion(), now, expiresAt));
        return new Verified(grant, expiresAt);
    }

    private Account lockEligibleAccount(String email) {
        String normalized = email.toLowerCase(Locale.ROOT);
        return accounts.findIdByEmail(normalized).flatMap(accounts::lockById)
                .filter(account -> account.getStatus().allowsAuthentication() && normalized.equals(account.getEmail()))
                .orElse(null);
    }

    private static String context(Account account) {
        return "password-reset:" + account.getId();
    }

    private static final class InvalidOtp extends ApplicationException {
        InvalidOtp() {
            super(ApplicationError.VALIDATION_FAILED,
                    "Mã xác thực không hợp lệ, đã hết hạn hoặc đã vượt quá số lần thử. Vui lòng yêu cầu mã mới.");
        }
    }

    public record Verified(String token, Instant expiresAt) {
        @Override
        public String toString() {
            return "Verified password reset";
        }
    }
}
