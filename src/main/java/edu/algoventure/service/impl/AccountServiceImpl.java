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
import java.util.Objects;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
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

    public AccountResponse byEmail(String email) {
        return accounts.findByEmail(email.toLowerCase(Locale.ROOT))
                .map(this::publicAccount)
                .orElseThrow(ResourceNotFoundException::new);
    }

    @Override
    @Transactional(readOnly = true)
    public String idByEmail(String email) {
        return accounts.findIdByEmail(email.toLowerCase(Locale.ROOT)).orElseThrow(ResourceNotFoundException::new);
    }

    public AccountResponse byId(String id) {
        return accounts.findById(id).map(this::publicAccount).orElseThrow(ResourceNotFoundException::new);
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public AccountResponse byIdForUpdate(String id) {
        return accounts.lockById(id).map(this::publicAccount).orElseThrow(ResourceNotFoundException::new);
    }

    public boolean existsByEmail(String email) {
        return accounts.existsByEmail(email.toLowerCase(Locale.ROOT));
    }

    public List<AccountResponse> all() {
        return accounts.findAllByOrderByJoinedDesc().stream().map(this::publicAccount).toList();
    }

    @Override
    @Transactional(readOnly = true)
    public Page<AccountResponse> search(String query, UserRole role, Pageable pageable) {
        return accounts.search(query, role == null ? null : role.code(), pageable).map(this::publicAccount);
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

    @Override
    public AccountResponse changeRole(String id, UserRole role) {
        var account = accounts.lockById(id).orElseThrow(ResourceNotFoundException::new);
        account.changeRole(role);
        accounts.flush();
        return publicAccount(account);
    }

    public AccountResponse updatePersonal(
            String id, String email, String name, LocalDate dateOfBirth, String phone, String address) {
        var account = accounts.lockById(id).orElseThrow(ResourceNotFoundException::new);
        String normalizedEmail = email == null ? account.getEmail() : email.trim().toLowerCase(Locale.ROOT);
        if (!account.getEmail().equalsIgnoreCase(normalizedEmail)) {
            throw ApplicationException.validationFailed("Email không thể thay đổi sau khi tạo tài khoản.");
        }
        accounts.findByEmail(normalizedEmail)
                .filter(other -> !other.getId().equals(id))
                .ifPresent(other -> {
                    throw ApplicationException.resourceConflict("Email đã được sử dụng.");
                });
        account.updatePersonal(
                account.getEmail(),
                name.trim(),
                dateOfBirth,
                phone == null ? null : phone.trim(),
                address == null ? null : address.trim());
        accounts.flush();
        return publicAccount(account);
    }

    @Override
    public AccountResponse changeUsername(String id, String value) {
        var account = accounts.lockById(id).orElseThrow(ResourceNotFoundException::new);
        if (!account.getStatus().allowsAuthentication()) throw new AccountStatusException(account.getStatus());
        if (!Objects.equals(account.getUsername(), UsernamePolicy.normalize(value))) {
            throw ApplicationException.validationFailed("Tên đăng nhập không thể thay đổi sau khi tạo tài khoản.");
        }
        return publicAccount(account);
    }

    @Override
    public AccountResponse initializeUsername(String id, String value) {
        String username = UsernamePolicy.normalize(value);
        var account = accounts.lockById(id).orElseThrow(ResourceNotFoundException::new);
        if (account.getUsername() != null && !account.getUsername().equals(username))
            throw ApplicationException.validationFailed("Tên đăng nhập không thể thay đổi sau khi tạo tài khoản.");
        accounts.findByUsername(username).filter(other -> !other.getId().equals(id)).ifPresent(other -> {
            throw ApplicationException.resourceConflict("Tên đăng nhập đã được sử dụng.");
        });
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
}
