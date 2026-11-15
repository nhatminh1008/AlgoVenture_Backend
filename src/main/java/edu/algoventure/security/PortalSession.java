package edu.algoventure.security;

import edu.algoventure.dto.response.AccountResponse;
import edu.algoventure.enums.UserRole;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.Serializable;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.security.web.csrf.CookieCsrfTokenRepository;

<<<<<<< Updated upstream
/**
 * Identifies the account and authentication version captured at portal login.
 */
public record PortalSession(String accountId, long authVersion) implements Serializable {
=======
/** Identifies the account and authentication version captured at portal login. */
public record PortalSession(String accountId, long authVersion) implements Serializable {
    public static void establish(AccountResponse account, HttpServletRequest request, HttpServletResponse response) {
        if (request.getSession(false) != null) request.changeSessionId();
        var context = SecurityContextHolder.createEmptyContext();
        var authentication = UsernamePasswordAuthenticationToken.authenticated(
                account.email(), null, AuthorityUtils.createAuthorityList(UserRole.fromValue(account.role()).authority()));
        authentication.setDetails(new PortalSession(account.id(), account.getAuthVersion()));
        context.setAuthentication(authentication);
        SecurityContextHolder.setContext(context);
        new HttpSessionSecurityContextRepository().saveContext(context, request, response);
        CookieCsrfTokenRepository.withHttpOnlyFalse().saveToken(null, request, response);
    }
>>>>>>> Stashed changes
}
