package edu.algoventure.service;

import edu.algoventure.exception.ApiException;
import edu.algoventure.repository.GameAuthRepository;
import edu.algoventure.repository.UserRepository;
import edu.algoventure.security.JwtTokenService;
import edu.algoventure.service.PortalService;
import jakarta.validation.constraints.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.*;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;
import static edu.algoventure.dto.GameAuthDtos.*;

@org.springframework.stereotype.Service
@Transactional
public class GameAuthService {
  private final GameAuthRepository repository;
  private final PortalService store;

  private final UserRepository users;

  private final PasswordEncoder passwords;

  private final AuthenticationManager manager;

  private final JwtTokenService jwtTokenService;

  public GameAuthService(PortalService store, UserRepository users, PasswordEncoder passwords, AuthenticationManager manager, JwtTokenService jwtTokenService, GameAuthRepository repository) {
    this.repository = repository;
    this.store = store;
    this.users = users;
    this.passwords = passwords;
    this.manager = manager;
    this.jwtTokenService = jwtTokenService;
  }

   
  public Object register(Register body) {
    if(body.password().getBytes(StandardCharsets.UTF_8).length>72) throw ApiException.bad("Mật khẩu tối đa 72 byte UTF-8.");
    if (users.existsByEmail(body.email().trim()))
      throw new ApiException(HttpStatus.CONFLICT, "Email đã được sử dụng.");
    String id = store.id();
    users.create(
        id,
        body.email().trim(),
        body.fullName().trim(),
        passwords.encode(body.password()),
        "learner",
        "Active");
    store.audit(id, "learner.register");
    return jwtTokenService.issueToken(users.byId(id));
  }

   public Object login(Login body) {
    try {
      var auth = manager.authenticate(UsernamePasswordAuthenticationToken.unauthenticated(body.email().trim().toLowerCase(Locale.ROOT), body.password()));
      return jwtTokenService.issueToken(users.byEmail(auth.getName()));
    } catch(AuthenticationException ex) { throw new ApiException(HttpStatus.UNAUTHORIZED, "Email hoặc mật khẩu không đúng, hoặc tài khoản đã bị khóa."); }
  }

   @Transactional(readOnly = true)
  public Object me(Authentication auth) {
    var account = users.byEmail(auth.getName());
    JwtTokenService.requireLearner(account);
    Map<String, Object> response = new HashMap<>();
    response.put("userId", account.id());
    response.put("email", account.email());
    response.put("fullName", account.name());
    response.put("role", "LEARNER");
    return response;
  }

   
  public void logout(String authorization) {
    // JWT không cần server-side revoke
    // Client chỉ cần xóa token locally
    // Token sẽ tự hết hạn sau 8 giờ
  }
}
