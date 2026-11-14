package edu.algoventure.service.impl;

import edu.algoventure.dto.request.LoginRequest;
import edu.algoventure.dto.request.UpdatePersonalProfileRequest;
import edu.algoventure.repository.LearnerProfileRepository;
import edu.algoventure.service.LearnerProfileService;
import edu.algoventure.service.AuditService;
import edu.algoventure.exception.ApplicationException;
import lombok.RequiredArgsConstructor;
import org.springframework.transaction.annotation.Transactional;
import java.util.ArrayList;
import java.util.Objects;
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
@RequiredArgsConstructor
public class AuthServiceImpl implements AuthService {
    private final AccountService users;

    private final LearnerProfileRepository profiles;
    private final LearnerProfileService learnerProfiles;
    private final AuditService audit;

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
    @Transactional(readOnly = true)
    public AccountResponse profile(Authentication auth) {
        var account = me(auth);
        profiles.findById(account.id()).ifPresent(profile -> account.setDisplayName(profile.getDisplayName()));
        return account;
    }

    @Override
    @Transactional
    public AccountResponse updateProfile(Authentication auth, UpdatePersonalProfileRequest form) {
        var current = me(auth);
        var before = users.byIdForUpdate(current.id());
        var after = users.updatePersonal(before.id(), form.getEmail(), form.getName(), form.getDateOfBirth(),
                form.getPhone(), form.getAddress());
        var changed = new ArrayList<String>();
        if (!Objects.equals(before.email(), after.email())) changed.add("email");
        if (!Objects.equals(before.name(), after.name())) changed.add("name");
        if (!Objects.equals(before.getDateOfBirth(), after.getDateOfBirth())) changed.add("dateOfBirth");
        if (!Objects.equals(before.getPhone(), after.getPhone())) changed.add("phone");
        if (!Objects.equals(before.getAddress(), after.getAddress())) changed.add("address");
        if (UserRole.LEARNER.value().equals(before.role())) {
            learnerProfiles.ensureProfile(before.id(), after.name());
            profiles.findById(before.id()).ifPresent(profile -> {
                if (form.getDisplayName() != null) {
                    String name = form.getDisplayName().trim();
                    if (name.length() < 2) throw ApplicationException.validationFailed("Tên hiển thị cần ít nhất 2 ký tự.");
                    if (!name.equals(profile.getDisplayName())) {
                        changed.add("displayName");
                        profile.update(name, profile.getAvatar(), profile.getAvatarImage());
                    }
                }
                after.setDisplayName(profile.getDisplayName());
            });
        }
        if (!changed.isEmpty()) audit.logAccountChange(before.id(), before.role() + ".profile.update", before.id(), changed);
        return after;
    }

    @Override
    public AccountResponse me(Authentication auth) {
        return users.byEmail(auth.getName());
    }
}
