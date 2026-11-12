package edu.algoventure.service.impl;

import edu.algoventure.dto.request.LoginRequest;
import edu.algoventure.dto.request.RegisterLearnerRequest;
import edu.algoventure.dto.response.GameTokenResponse;
import edu.algoventure.enums.UserRole;
import edu.algoventure.enums.UserStatus;
import edu.algoventure.exception.ApplicationException;
import edu.algoventure.security.JwtTokenService;
import edu.algoventure.service.AccountService;
import edu.algoventure.service.AuditService;
import edu.algoventure.service.GameAuthService;
import edu.algoventure.service.PortalService;
import java.nio.charset.StandardCharsets;
import java.util.*;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional
public class GameAuthServiceImpl implements GameAuthService {
  private final PortalService store;
  private final AuditService auditService;

  private final AccountService users;

  private final PasswordEncoder passwords;

  private final JwtTokenService jwtTokenService;

  public GameAuthServiceImpl(PortalService store, AuditService auditService, AccountService users, PasswordEncoder passwords, JwtTokenService jwtTokenService) {
    this.store = store;
    this.auditService = auditService;
    this.users = users;
    this.passwords = passwords;
    this.jwtTokenService = jwtTokenService;
  }


  public GameTokenResponse register(RegisterLearnerRequest body) {
    if(body.getPassword().getBytes(StandardCharsets.UTF_8).length>72) throw ApplicationException.validationFailed("Mật khẩu tối đa 72 byte UTF-8.");
    if (users.existsByEmail(body.getEmail().trim()))
      throw ApplicationException.resourceConflict("Email đã được sử dụng.");
    String id = store.id();
    users.create(
        id,
        body.getEmail().trim(),
        body.getFullName().trim(),
        passwords.encode(body.getPassword()),
        UserRole.LEARNER,
        UserStatus.ACTIVE);
    auditService.log(id, "learner.register");
    return jwtTokenService.issueToken(users.byId(id));
  }

  public GameTokenResponse login(LoginRequest body) {
    return jwtTokenService.issueToken(users.authenticate(body.getEmail(), body.getPassword()));
  }

  public void logout(String authorization) {
    // JWT không cần server-side revoke
    // Client chỉ cần xóa token locally
    // Token sẽ tự hết hạn sau 8 giờ
  }
}
