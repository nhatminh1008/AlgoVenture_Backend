package edu.algoventure.model;

import edu.algoventure.enums.UserStatus;

import edu.algoventure.enums.UserRole;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.DynamicUpdate;

/**
 * Hibernate mapping for the existing app_users table.
 *
 * <p>This is intentionally not exposed from controllers. The public API continues to use
 * account response DTOs, so persistence concerns cannot accidentally change their JSON contract.
 */
@Entity
@Table(name = "app_users")
@DynamicUpdate
@Getter
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class Account {
    @Id
    @Column(name = "id", nullable = false, length = 36)
    private String id;

    @Column(name = "email", nullable = false, unique = true, length = 254)
    private String email;

    @Column(name = "name", nullable = false, length = 100)
    private String name;

    @Column(name = "password_hash", nullable = false, length = 100)
    private String passwordHash;

<<<<<<< Updated upstream
    @Column(name = "role", nullable = false)
    private UserRole role;
=======
  @Column(name = "google_subject", length = 255)
  private String googleSubject;

  @Column(name = "username", length = 30)
  private String username;

  @Column(name = "role", nullable = false)
  private UserRole role;
>>>>>>> Stashed changes

    @Column(name = "status", nullable = false)
    private UserStatus status;

    @Column(name = "auth_version", nullable = false)
    private long authVersion;

    @Column(name = "joined", nullable = false)
    private OffsetDateTime joined;

    @Column(name = "date_of_birth")
    private LocalDate dateOfBirth;

    @Column(name = "phone", length = 20)
    private String phone;

    @Column(name = "address", length = 255)
    private String address;

    // A null game ID means the user has never initialized a game profile. Profile writes use
    // guarded repository updates so ordinary account edits cannot overwrite these fields.
    @Column(name = "game_id", unique = true, insertable = false, updatable = false)
    private Long gameId;

    @Column(name = "display_name", length = 24, insertable = false, updatable = false)
    private String displayName;

    @Column(name = "avatar", length = 10, insertable = false, updatable = false)
    private String avatar;

    // avatar_image deliberately has no entity property: authentication and account lists
    // must not fetch the potentially large image. Game profile projections fetch it explicitly.

    public Account(
            String id,
            String email,
            String name,
            String passwordHash,
            UserRole role,
            UserStatus status) {
        this.id = id;
        this.email = email;
        this.name = name;
        this.passwordHash = passwordHash;
        this.role = role;
        this.status = status;
    }

    public void updateStatus(UserStatus status) {
        if (this.status != status) authVersion++;
        this.status = status;
    }

    public void resetPassword(String newHash) {
        passwordHash = newHash;
        authVersion++;
    }

<<<<<<< Updated upstream
    public void updatePersonal(String email, String name, LocalDate dateOfBirth, String phone, String address) {
        if (!this.email.equals(email)) authVersion++;
        this.email = email;
        this.name = name;
        this.dateOfBirth = dateOfBirth;
        this.phone = phone;
        this.address = address;
    }

    @PrePersist
    void assignJoinedAt() {
        if (joined == null) joined = OffsetDateTime.now(ZoneOffset.UTC);
    }
=======
  public void updatePersonal(String email, String name, LocalDate dateOfBirth, String phone, String address) {
    if (!this.email.equals(email)) {
      authVersion++;
      googleSubject = null;
    }
    this.email = email;
    this.name = name;
    this.dateOfBirth = dateOfBirth;
    this.phone = phone;
    this.address = address;
  }

  public void linkGoogle(String subject) {
    googleSubject = subject;
  }

  public void changeUsername(String username) {
    this.username = username;
  }

  @PrePersist
  void assignJoinedAt() {
    if (joined == null) joined = OffsetDateTime.now(java.time.ZoneOffset.UTC);
  }
>>>>>>> Stashed changes
}
