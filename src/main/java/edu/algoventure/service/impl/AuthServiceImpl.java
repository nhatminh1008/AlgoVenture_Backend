package edu.algoventure.service.impl;

import edu.algoventure.dto.request.LoginRequest;
import edu.algoventure.dto.request.UpdatePersonalProfileRequest;
import edu.algoventure.repository.AccountRepository;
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
import org.springframework.security.core.Authentication;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
public class AuthServiceImpl implements AuthService {
    private final AccountService users;

    private final AccountRepository accounts;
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
        var account = users.authenticate(body.identifier(), body.getPassword());
        PortalSession.establish(account, request, response);
        return account;
    }

    @Override
    @Transactional(readOnly = true)
    public AccountResponse profile(Authentication auth) {
        var account = me(auth);
        accounts.findGameDisplayName(account.id()).ifPresent(account::setDisplayName);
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
        if (form.getUsername() != null && !form.getUsername().equalsIgnoreCase(before.getUsername())) {
            after = users.changeUsername(before.id(), form.getUsername());
            changed.add("username");
        }
        if (!Objects.equals(before.email(), after.email())) changed.add("email");
        if (!Objects.equals(before.name(), after.name())) changed.add("name");
        if (!Objects.equals(before.getDateOfBirth(), after.getDateOfBirth())) changed.add("dateOfBirth");
        if (!Objects.equals(before.getPhone(), after.getPhone())) changed.add("phone");
        if (!Objects.equals(before.getAddress(), after.getAddress())) changed.add("address");
        if (UserRole.LEARNER.value().equals(before.role())) {
            learnerProfiles.ensureProfile(before.id(), after.name());
            String displayName = accounts.findGameDisplayName(before.id()).orElseThrow();
            if (form.getDisplayName() != null) {
                String name = form.getDisplayName().trim();
                if (name.length() < 2) throw ApplicationException.validationFailed("Tên hiển thị cần ít nhất 2 ký tự.");
                if (!name.equals(displayName)) {
                    changed.add("displayName");
                    accounts.updateGameDisplayName(before.id(), name);
                    displayName = name;
                }
            }
            after.setDisplayName(displayName);
        }
        if (!changed.isEmpty())
            audit.logAccountChange(before.id(), before.role() + ".profile.update", before.id(), changed);
        return after;
    }

    @Override
    public AccountResponse me(Authentication auth) {
        return users.byEmail(auth.getName());
    }
}
