package edu.algoventure.service;

import edu.algoventure.dto.request.ChangePasswordRequest;
import edu.algoventure.exception.ApplicationException;
import edu.algoventure.repository.AccountRepository;
import edu.algoventure.security.JwtTokenService;
import edu.algoventure.security.PasswordPolicy;
import edu.algoventure.security.PortalSession;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.Authentication;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class PasswordChangeService {
    private final AccountRepository accounts;
    private final PasswordEncoder passwords;
    private final AuditService audit;

    @Transactional
    public void change(Authentication authentication, ChangePasswordRequest request) {
        PasswordPolicy.requireResetPassword(request.newPassword());
        PasswordPolicy.requireBcryptLength(request.currentPassword());

        PortalSession session = identity(authentication);
        var account = accounts.lockById(session.accountId()).orElseThrow(PasswordChangeService::expired);
        // A reset or account change may have committed after the request's security filter ran.
        if (!account.getStatus().allowsAuthentication() || account.getAuthVersion() != session.authVersion()) {
            throw expired();
        }
        if (!passwords.matches(request.currentPassword(), account.getPasswordHash())) {
            throw ApplicationException.validationFailed("Mật khẩu hiện tại không đúng.");
        }
        if (request.currentPassword().equals(request.newPassword())) {
            throw ApplicationException.validationFailed("Mật khẩu mới phải khác mật khẩu hiện tại.");
        }
        account.resetPassword(passwords.encode(request.newPassword()));
        audit.log(account.getId(), "auth.password_change");
    }

    private static PortalSession identity(Authentication authentication) {
        if (authentication.getDetails() instanceof PortalSession portal) return portal;
        if (authentication instanceof JwtAuthenticationToken jwt) {
            var token = jwt.getToken();
            String accountId = token.getClaimAsString("userId");
            String version = token.getClaimAsString(JwtTokenService.AUTH_VERSION_CLAIM);
            if (accountId != null) {
                try {
                    return new PortalSession(accountId, Long.parseLong(version));
                } catch (NumberFormatException ignored) {
                    throw expired();
                }
            }
        }
        throw expired();
    }

    private static ApplicationException expired() {
        return ApplicationException.authenticationFailed("Phiên đăng nhập đã hết hiệu lực. Vui lòng đăng nhập lại.");
    }
}
