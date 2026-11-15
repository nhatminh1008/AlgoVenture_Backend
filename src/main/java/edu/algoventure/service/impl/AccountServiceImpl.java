package edu.algoventure.service.impl;

import edu.algoventure.dto.response.AccountResponse;
import edu.algoventure.enums.UserRole;
import edu.algoventure.enums.UserStatus;
import edu.algoventure.exception.AccountStatusException;
import edu.algoventure.exception.ApplicationException;
import edu.algoventure.exception.ResourceNotFoundException;
import edu.algoventure.model.Account;
import edu.algoventure.repository.AccountRepository;
import edu.algoventure.security.UsernamePolicy;
import edu.algoventure.service.AccountService;

import java.time.LocalDate;
import java.util.List;
import java.util.Locale;
<<<<<<< Updated upstream

=======
import org.springframework.dao.DataIntegrityViolationException;
>>>>>>> Stashed changes
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional
public class AccountServiceImpl implements AccountService {
    private final AccountRepository accounts;

    private final PasswordEncoder passwords;

    public AccountServiceImpl(AccountRepository accounts, PasswordEncoder passwords) {
        this.accounts = accounts;
        this.passwords = passwords;
    }

<<<<<<< Updated upstream
    @Override
    @Transactional(readOnly = true)
    public AccountResponse authenticate(String email, String password) {
        var account = accounts.findByEmail(email.trim().toLowerCase(Locale.ROOT))
                .orElseThrow(() -> ApplicationException.authenticationFailed("Email chưa được đăng ký."));
        if (!passwords.matches(password, account.getPasswordHash()))
            throw ApplicationException.authenticationFailed("Mật khẩu không đúng.");
        if (!account.getStatus().allowsAuthentication())
            throw new AccountStatusException(account.getStatus());
        return publicAccount(account);
    }
=======
  @Override
  @Transactional(readOnly = true)
  public AccountResponse authenticate(String identifier, String password) {
    String normalized = identifier.strip().toLowerCase(Locale.ROOT);
    boolean emailLogin = normalized.contains("@");
    String invalidUsername = "Tên đăng nhập hoặc mật khẩu không đúng.";
    var result = emailLogin ? accounts.findByEmail(normalized) : accounts.findByUsername(normalized);
    var account = result.orElseThrow(() -> ApplicationException.authenticationFailed(
        emailLogin ? "Email chưa được đăng ký." : invalidUsername));
    if (!passwords.matches(password, account.getPasswordHash()))
      throw ApplicationException.authenticationFailed(emailLogin ? "Mật khẩu không đúng." : invalidUsername);
    if (!account.getStatus().allowsAuthentication())
      throw new AccountStatusException(account.getStatus());
    return publicAccount(account);
  }
>>>>>>> Stashed changes

    public AccountResponse byEmail(String email) {
        return accounts.findByEmail(email.toLowerCase(Locale.ROOT))
                .map(this::publicAccount)
                .orElseThrow(ResourceNotFoundException::new);
    }

    public AccountResponse byId(String id) {
        return accounts.findById(id).map(this::publicAccount).orElseThrow(ResourceNotFoundException::new);
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public AccountResponse byIdForUpdate(String id) {
        return accounts.lockById(id).map(this::publicAccount).orElseThrow(ResourceNotFoundException::new);
    }

    public String passwordHash(String id) {
        return accounts.findById(id).map(Account::getPasswordHash).orElseThrow(ResourceNotFoundException::new);
    }

    public boolean existsByEmail(String email) {
        return accounts.existsByEmail(email.toLowerCase(Locale.ROOT));
    }

    public List<AccountResponse> all() {
        return accounts.findAllByOrderByJoinedDesc().stream().map(this::publicAccount).toList();
    }

    /**
     * Persists an account without exposing a Hibernate entity outside the persistence boundary.
     */
    public void create(
            String id, String email, String name, String passwordHash, UserRole role, UserStatus status) {
        accounts.saveAndFlush(
                new Account(
                        id,
                        email.toLowerCase(Locale.ROOT),
                        name,
                        passwordHash,
                        role,
                        status));
    }

    /**
     * Locks active admin rows before a role/status change to preserve the last-admin invariant.
     */
    public long lockAndCountActiveAdmins() {
        accounts.findAllByRoleOrderById(UserRole.ADMIN);
        return accounts.countByRoleAndStatus(UserRole.ADMIN, UserStatus.ACTIVE);
    }

    public void updateStatus(String id, UserStatus status) {
        var account = accounts.lockById(id).orElseThrow(ResourceNotFoundException::new);
        account.updateStatus(status);
        accounts.flush();
    }

    public AccountResponse updatePersonal(
            String id, String email, String name, LocalDate dateOfBirth, String phone, String address) {
        var account = accounts.lockById(id).orElseThrow(ResourceNotFoundException::new);
        String normalizedEmail = email == null ? account.getEmail() : email.trim().toLowerCase(Locale.ROOT);
        if (account.getRole() == UserRole.ADMIN && !account.getEmail().equals(normalizedEmail)) {
            throw ApplicationException.validationFailed("Không thể thay đổi email quản trị viên.");
        }
        accounts.findByEmail(normalizedEmail)
                .filter(other -> !other.getId().equals(id))
                .ifPresent(other -> {
                    throw ApplicationException.resourceConflict("Email đã được sử dụng.");
                });
        account.updatePersonal(
                normalizedEmail,
                name.trim(),
                dateOfBirth,
                phone == null ? null : phone.trim(),
                address == null ? null : address.trim());
        accounts.flush();
        return publicAccount(account);
    }

<<<<<<< Updated upstream
    private AccountResponse publicAccount(Account account) {
        return AccountResponse.builder()
                .id(account.getId())
                .email(account.getEmail())
                .name(account.getName())
                .role(account.getRole().value())
                .status(account.getStatus().value())
                .authVersion(account.getAuthVersion())
                .joined(account.getJoined().toInstant().toString())
                .dateOfBirth(account.getDateOfBirth())
                .phone(account.getPhone())
                .address(account.getAddress())
                .build();
    }
=======
  @Override
  public AccountResponse changeUsername(String id, String value) {
    String username = UsernamePolicy.normalize(value);
    var account = accounts.lockById(id).orElseThrow(ResourceNotFoundException::new);
    if (!account.getStatus().allowsAuthentication()) throw new AccountStatusException(account.getStatus());
    account.changeUsername(username);
    try {
      accounts.flush();
    } catch (DataIntegrityViolationException e) {
      throw ApplicationException.resourceConflict("Tên đăng nhập đã được sử dụng.");
    }
    return publicAccount(account);
  }

  private AccountResponse publicAccount(Account account) {
    return AccountResponse.builder()
        .id(account.getId())
        .email(account.getEmail())
        .username(account.getUsername())
        .name(account.getName())
        .role(account.getRole().value())
        .status(account.getStatus().value())
        .authVersion(account.getAuthVersion())
        .joined(account.getJoined().toInstant().toString())
        .dateOfBirth(account.getDateOfBirth())
        .phone(account.getPhone())
        .address(account.getAddress())
        .build();
  }
>>>>>>> Stashed changes
}
