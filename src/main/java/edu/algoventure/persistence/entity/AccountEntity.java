package edu.algoventure.persistence.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;
import java.time.OffsetDateTime;

/**
 * Hibernate mapping for the existing app_users table.
 *
 * <p>This is intentionally not exposed from controllers. The public API continues to use
 * {@code model.Account}, so persistence concerns cannot accidentally change its JSON contract.
 */
@Entity
@Table(name = "app_users")
public class AccountEntity {
  @Id
  @Column(name = "id", nullable = false, length = 36)
  private String id;

  @Column(name = "email", nullable = false, unique = true, length = 254)
  private String email;

  @Column(name = "name", nullable = false, length = 100)
  private String name;

  @Column(name = "password_hash", nullable = false, length = 100)
  private String passwordHash;

  @Column(name = "role", nullable = false, length = 20)
  private String role;

  @Column(name = "status", nullable = false, length = 20)
  private String status;

  @Column(name = "joined", nullable = false)
  private OffsetDateTime joined;

  protected AccountEntity() {}

  public AccountEntity(
      String id,
      String email,
      String name,
      String passwordHash,
      String role,
      String status) {
    this.id = id;
    this.email = email;
    this.name = name;
    this.passwordHash = passwordHash;
    this.role = role;
    this.status = status;
  }

  public String getId() { return id; }
  public String getEmail() { return email; }
  public String getName() { return name; }
  public String getPasswordHash() { return passwordHash; }
  public String getRole() { return role; }
  public String getStatus() { return status; }
  public OffsetDateTime getJoined() { return joined; }

  public void updateProfile(String name, String role, String status) {
    this.name = name;
    this.role = role;
    this.status = status;
  }

  public void updatePersonal(String email, String name) {
    this.email = email;
    this.name = name;
  }

  @PrePersist
  void assignJoinedAt() {
    if (joined == null) joined = OffsetDateTime.now(java.time.ZoneOffset.UTC);
  }
}
