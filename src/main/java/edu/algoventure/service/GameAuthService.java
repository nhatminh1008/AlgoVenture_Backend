package edu.algoventure.service;

import edu.algoventure.exception.ApiException;
import edu.algoventure.repository.GameAuthRepository;
import edu.algoventure.repository.UserRepository;
import edu.algoventure.security.LearnerSessions;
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

  private final LearnerSessions sessions;

  public GameAuthService(PortalService store, UserRepository users, PasswordEncoder passwords, AuthenticationManager manager, LearnerSessions sessions, GameAuthRepository repository) { this.repository = repository; 
    this.store=store; this.users=users; this.passwords=passwords; this.manager=manager; this.sessions=sessions;
  }

   
  public Object register(  Register body) {
    if(body.password().getBytes(StandardCharsets.UTF_8).length>72) throw ApiException.bad("Mật khẩu tối đa 72 byte UTF-8.");
    String id=store.id();
    repository.updateRegister(id,body.email().trim().toLowerCase(Locale.ROOT),body.fullName().trim(),passwords.encode(body.password()));
    store.audit(id,"learner.register");
    return sessions.issue(users.byId(id));
  }

   public Object login(  Login body) {
    try {
      var auth=manager.authenticate(UsernamePasswordAuthenticationToken.unauthenticated(body.email().trim().toLowerCase(Locale.ROOT),body.password()));
      return sessions.issue(users.byEmail(auth.getName()));
    } catch(AuthenticationException ex) { throw new ApiException(HttpStatus.UNAUTHORIZED,"Email hoặc mật khẩu không đúng, hoặc tài khoản đã bị khóa."); }
  }

   public Object me(Authentication auth) { return sessions.account(users.byEmail(auth.getName())); }

   
  public void logout( String authorization) { sessions.revoke(authorization); }
}
