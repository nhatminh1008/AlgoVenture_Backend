package edu.algoventure.service.impl;

import edu.algoventure.dto.request.LoginRequest;
import edu.algoventure.dto.response.AccountResponse;
import edu.algoventure.dto.response.CsrfTokenResponse;
import edu.algoventure.dto.response.HealthResponse;
import edu.algoventure.enums.UserRole;
import edu.algoventure.security.PortalSession;
import edu.algoventure.service.AccountService;
import edu.algoventure.service.AuthService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.security.web.csrf.CookieCsrfTokenRepository;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.stereotype.Service;

@Service
public class AuthServiceImpl implements AuthService {
  private final AccountService users;

  public AuthServiceImpl(AccountService users) {
    this.users = users;
  }

  @Override
  public HealthResponse health() {
    return new HealthResponse("UP");
  }

  @Override
  public CsrfTokenResponse csrf(CsrfToken token) {
    return new CsrfTokenResponse(token.getToken(), token.getHeaderName());
  }

  @Override
  public AccountResponse login(
      LoginRequest body, HttpServletRequest request, HttpServletResponse response) {
    var account = users.authenticate(body.getEmail(), body.getPassword());
    if (request.getSession(false) != null) request.changeSessionId();
    var context = SecurityContextHolder.createEmptyContext();
    var authentication = UsernamePasswordAuthenticationToken.authenticated(
        account.email(), null, AuthorityUtils.createAuthorityList(UserRole.fromValue(account.role()).authority()));
    authentication.setDetails(new PortalSession(account.id(), account.getAuthVersion()));
    context.setAuthentication(authentication);
    SecurityContextHolder.setContext(context);
    new HttpSessionSecurityContextRepository().saveContext(context, request, response);
    CookieCsrfTokenRepository.withHttpOnlyFalse().saveToken(null, request, response);
    return account;
  }
  @Override
  public AccountResponse me(Authentication auth) {
    return users.byEmail(auth.getName());
  }
}
