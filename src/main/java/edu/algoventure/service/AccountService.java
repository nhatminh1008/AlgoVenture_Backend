package edu.algoventure.service;

import edu.algoventure.enums.UserRole;
import edu.algoventure.enums.UserStatus;

import edu.algoventure.dto.response.AccountResponse;

import java.time.LocalDate;
import java.util.List;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;

public interface AccountService {
    AccountResponse authenticate(String identifier, String password);

    AccountResponse byEmail(String email);

    String idByEmail(String email);

    AccountResponse byId(String id);

    AccountResponse byIdForUpdate(String id);

    boolean existsByEmail(String email);

    List<AccountResponse> all();
    Page<AccountResponse> search(String query, UserRole role, Pageable pageable);

    void create(String id, String email, String name, String passwordHash, UserRole role, UserStatus status);

    long lockAndCountActiveAdmins();

    void updateStatus(String id, UserStatus status);

    AccountResponse changeRole(String id, UserRole role);

    AccountResponse changeUsername(String id, String username);

    AccountResponse initializeUsername(String id, String username);

    AccountResponse updatePersonal(String id, String email, String name, LocalDate dateOfBirth, String phone, String address);
}
