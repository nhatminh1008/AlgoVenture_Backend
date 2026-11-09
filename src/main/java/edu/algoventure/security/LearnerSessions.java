package edu.algoventure.security;

import edu.algoventure.exception.ApiException;
import edu.algoventure.model.Account;
import edu.algoventure.model.UserStatus;
import edu.algoventure.repository.SessionRepository;
import edu.algoventure.repository.UserRepository;
import edu.algoventure.service.PortalService;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.*;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Revocable Bearer sessions shared by the game and Classroom. Only hashes are stored. */
@Service
@Transactional
public class LearnerSessions {
  private final SessionRepository repository;
  public static final long LIFETIME_MS = 8 * 60 * 60 * 1000;

  private final PortalService store;

  private final UserRepository users;

  private final SecureRandom random = new SecureRandom();

  public LearnerSessions(PortalService store, UserRepository users, SessionRepository repository) { this.repository = repository;  this.store = store; this.users = users; }

  public static String hash(String token) {
    try { return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.UTF_8))); }
    catch (java.security.NoSuchAlgorithmException ex) { throw new IllegalStateException(ex); }
  }

  public void profile(Account account) {
    repository.findProfile( account.id());
    if (repository.findProfile2( Integer.class, account.id()) == 0)
      repository.updateProfile( account.id(), account.name().substring(0, Math.min(24, account.name().length())));
  }

  public Map<String,Object> account(Account account) {
    profile(account);
    Long id = repository.findAccount( Long.class, account.id());
    return store.map("userId", id, "email", account.email(), "fullName", account.name(), "role", "LEARNER");
  }

  public Map<String,Object> issue(Account account) {
    requireLearner(account);
    byte[] bytes = new byte[32]; random.nextBytes(bytes);
    String token = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    Instant expires = Instant.now().plusMillis(LIFETIME_MS);
    repository.updateIssue();
    repository.updateIssue2( hash(token), account.id(), Timestamp.from(expires));
    var response = account(account);
    response.putAll(store.map("token",token,"tokenType","Bearer","expiresIn",LIFETIME_MS,"expiresAt",expires.toEpochMilli()));
    return response;
  }

  public Account verify(String authorization) {
    if (authorization == null || !authorization.startsWith("Bearer ") || authorization.length() > 512)
      throw new ApiException(HttpStatus.UNAUTHORIZED,"Vui lòng đăng nhập để tiếp tục.");
    var ids = repository.findVerify( (r,n)->r.getString(1), hash(authorization.substring(7)));
    if (ids.isEmpty()) throw new ApiException(HttpStatus.UNAUTHORIZED,"Phiên đăng nhập đã hết hạn. Vui lòng đăng nhập lại.");
    var account = users.byId(ids.getFirst()); requireLearner(account); return account;
  }

  public static void requireLearner(Account account) {
    if (!account.role().equals("learner") || !account.status().equals(UserStatus.ACTIVE.value()))
      throw new ApiException(HttpStatus.FORBIDDEN,"Tài khoản học viên không có quyền truy cập hoặc đã bị khóa.");
  }

  public void revoke(String authorization) { repository.updateRevoke( hash(authorization.substring(7))); }
}
