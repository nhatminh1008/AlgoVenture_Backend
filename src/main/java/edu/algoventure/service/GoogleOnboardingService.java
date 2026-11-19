package edu.algoventure.service;

import edu.algoventure.dto.request.GuestBubbleTrialRequest;
import edu.algoventure.dto.response.AccountResponse;
import edu.algoventure.enums.UserRole;
import edu.algoventure.enums.UserStatus;
import edu.algoventure.exception.ApplicationException;
import edu.algoventure.integration.GoogleOpenId;
import edu.algoventure.integration.GoogleOpenId.Identity;
import edu.algoventure.model.Account;
import edu.algoventure.repository.AccountRepository;
import edu.algoventure.security.PasswordPolicy;
import edu.algoventure.security.RegistrationProofs;
import edu.algoventure.security.UsernamePolicy;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Past;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.io.Serializable;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class GoogleOnboardingService {
    private final JdbcTemplate jdbc;
    private final AccountRepository accounts;
    private final AccountService users;
    private final PasswordEncoder passwords;
    private final AuditService audit;
    private final GuestBubbleTransferService guestBubble;

    @Transactional
    public Grant start(Identity identity, boolean portal) {
        String token = GoogleOpenId.newSecret();
        var now = Instant.now();
        var expires = now.plus(10, ChronoUnit.MINUTES);
        jdbc.update("DELETE FROM google_onboarding_grants WHERE expires_at <= ?", Timestamp.from(now));
        jdbc.update("""
                INSERT INTO google_onboarding_grants(token_hash, google_subject, email, portal, expires_at)
                VALUES (?, ?, ?, ?, ?)
                """, RegistrationProofs.hash(token), identity.subject(), identity.email(), portal, Timestamp.from(expires));
        return new Grant(token, identity.email(), expires);
    }

    @Transactional
    public AccountResponse complete(String token, Form form, boolean portal) {
        String hash = RegistrationProofs.hash(token);
        var identities = jdbc.query("""
                SELECT google_subject, email FROM google_onboarding_grants
                WHERE token_hash = ? AND portal = ? AND expires_at > ? FOR UPDATE
                """, (row, index) -> new Identity(row.getString(1), row.getString(2)),
                hash, portal, Timestamp.from(Instant.now()));
        if (identities.isEmpty()) throw expired();
        var identity = identities.getFirst();
        String username = UsernamePolicy.normalize(form.username());
        PasswordPolicy.requireRegistrationPassword(form.password());
        if (accounts.existsByEmail(identity.email())
                || accounts.existsByGoogleSubjectAndIdNot(identity.subject(), "")) {
            throw ApplicationException.resourceConflict("Email Google đã có tài khoản. Hãy đăng nhập lại.");
        }
        if (accounts.findByUsername(username).isPresent()) throw duplicateUsername();

        String id = UUID.randomUUID().toString();
        var account = new Account(id, identity.email(), form.fullName().strip(),
                passwords.encode(form.password()), UserRole.LEARNER, UserStatus.ACTIVE);
        account.updatePersonal(identity.email(), form.fullName().strip(), form.dateOfBirth(),
                optional(form.phone()), optional(form.address()));
        account.changeUsername(username);
        account.linkGoogle(identity.subject());
        try {
            accounts.saveAndFlush(account);
        } catch (DataIntegrityViolationException e) {
            throw ApplicationException.resourceConflict(
                    "Email hoặc tên đăng nhập đã được sử dụng. Hãy kiểm tra và thử lại.");
        }
        if (!portal) guestBubble.registerTrial(id, form.guestTrial());
        jdbc.update("DELETE FROM google_onboarding_grants WHERE token_hash = ?", hash);
        audit.log(id, "learner.google.register");
        return users.byId(id);
    }

    public static ApplicationException expired() {
        return ApplicationException.validationFailed("Phiên thiết lập tài khoản đã hết hạn. Hãy đăng nhập lại bằng Google.");
    }

    private static ApplicationException duplicateUsername() {
        return ApplicationException.resourceConflict("Tên đăng nhập đã được sử dụng.");
    }

    private static String optional(String value) {
        return value == null || value.isBlank() ? null : value.strip();
    }

    public record Grant(String onboardingToken, String email, Instant expiresAt) implements Serializable {
        @Override public String toString() { return "Google account onboarding grant"; }
    }

    public record Form(
            @NotBlank @Pattern(regexp = UsernamePolicy.PATTERN, message = UsernamePolicy.MESSAGE) String username,
            @NotBlank @Size(max = 100) String fullName,
            @NotBlank @Size(min = PasswordPolicy.ACCOUNT_PASSWORD_MIN, max = PasswordPolicy.BCRYPT_MAX_BYTES) String password,
            @Past LocalDate dateOfBirth,
            @Pattern(regexp = "^$|^[+]?[0-9 ()-]{7,20}$") String phone,
            @Size(max = 255) String address,
            @Valid GuestBubbleTrialRequest guestTrial) {
        @Override public String toString() { return "Google account onboarding form"; }
    }
}
