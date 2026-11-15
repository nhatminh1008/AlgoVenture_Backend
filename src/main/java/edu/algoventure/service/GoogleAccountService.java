package edu.algoventure.service;

import edu.algoventure.dto.response.AccountResponse;
import edu.algoventure.enums.UserRole;
import edu.algoventure.exception.AccountStatusException;
import edu.algoventure.exception.ApplicationException;
import edu.algoventure.integration.GoogleOpenId.Identity;
import edu.algoventure.repository.AccountRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class GoogleAccountService {
    private final AccountRepository accounts;
    private final AccountService users;
    private final AuditService audit;

    @Transactional
    public AccountResponse signIn(Identity identity, boolean portal) {
        var account = accounts.findIdByEmail(identity.email()).flatMap(accounts::lockById)
                .filter(user -> identity.email().equals(user.getEmail())).orElse(null);
        if (account == null) {
            if (accounts.existsByGoogleSubjectAndIdNot(identity.subject(), "")) throw wrongAccount();
            return null;
        }
        if (!account.getStatus().allowsAuthentication()) throw new AccountStatusException(account.getStatus());
        if (portal && account.getRole() == UserRole.LEARNER) {
            throw ApplicationException.accessDenied("Portal dành cho Admin và Instructor. Hãy đăng nhập trong game.");
        }

        String subject = account.getGoogleSubject();
        if (subject == null) {
            if (accounts.existsByGoogleSubjectAndIdNot(identity.subject(), account.getId())) throw wrongAccount();
            account.linkGoogle(identity.subject());
            try {
                accounts.flush();
            } catch (DataIntegrityViolationException e) {
                throw wrongAccount();
            }
            audit.log(account.getId(), "account.google.link");
        } else if (!subject.equals(identity.subject())) {
            throw wrongAccount();
        }
        return users.byId(account.getId());
    }

    private static ApplicationException wrongAccount() {
        return ApplicationException.authenticationFailed("Tài khoản Google không khớp với tài khoản AlgoVenture đã liên kết.");
    }
}
