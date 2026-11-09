package edu.algoventure.repository;

import edu.algoventure.exception.ApiException;
import edu.algoventure.model.Account;
import edu.algoventure.model.UserStatus;
import edu.algoventure.persistence.entity.AccountEntity;
import edu.algoventure.persistence.repository.AccountJpaRepository;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import java.util.*;
import org.springframework.stereotype.Repository;

@Repository
public class UserRepository {
  private final AccountJpaRepository accounts;

  @PersistenceContext private EntityManager entityManager;

  public UserRepository(AccountJpaRepository accounts) {
    this.accounts = accounts;
  }

  public Account byEmail(String email) {
    entityManager.clear();
    return accounts.findByEmail(email.toLowerCase(Locale.ROOT))
        .map(this::publicAccount)
        .orElseThrow(ApiException::missing);
  }

  public Account byId(String id) {
    return accounts.findById(id).map(this::publicAccount).orElseThrow(ApiException::missing);
  }

  public String passwordHash(String id) {
    return accounts.findById(id).map(AccountEntity::getPasswordHash).orElseThrow(ApiException::missing);
  }

  public boolean existsByEmail(String email) {
    return accounts.existsByEmail(email.toLowerCase(Locale.ROOT));
  }

  public List<Account> all() {
    return accounts.findAllByOrderByJoinedDesc().stream().map(this::publicAccount).toList();
  }

  /** Persists an account without exposing a Hibernate entity outside the persistence boundary. */
  public void create(
      String id, String email, String name, String passwordHash, String role, String status) {
    // Existing seed and reporting paths still query app_users through JDBC in this migration phase.
    // Flush makes the row visible within the same transaction without changing the public API.
    accounts.saveAndFlush(
        new AccountEntity(
            id,
            email.toLowerCase(Locale.ROOT),
            name,
            passwordHash,
            role,
            status));
  }

  /** Locks active admin rows before a role/status change to preserve the last-admin invariant. */
  public long lockAndCountActiveAdmins() {
    accounts.findAllByRoleOrderById("admin");
    return accounts.countByRoleAndStatus("admin", UserStatus.ACTIVE.value());
  }

  public Account updateProfile(String id, String name, String role, String status) {
    var account = accounts.findById(id).orElseThrow(ApiException::missing);
    account.updateProfile(name, role, status);
    accounts.flush();
    return publicAccount(account);
  }

  public Account updatePersonal(String id, String email, String name) {
    var account = accounts.findById(id).orElseThrow(ApiException::missing);
    String normalizedEmail = email.trim().toLowerCase(Locale.ROOT);
    accounts.findByEmail(normalizedEmail)
        .filter(other -> !other.getId().equals(id))
        .ifPresent(other -> { throw new ApiException(org.springframework.http.HttpStatus.CONFLICT, "Email đã được sử dụng."); });
    account.updatePersonal(normalizedEmail, name.trim());
    accounts.flush();
    return publicAccount(account);
  }

  private Account publicAccount(AccountEntity account) {
    return new Account(
        account.getId(),
        account.getEmail(),
        account.getName(),
        account.getRole(),
        account.getStatus(),
        account.getJoined().toInstant().toString());
  }
}
