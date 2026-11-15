package edu.algoventure.service;

import edu.algoventure.enums.UserRole;
import edu.algoventure.enums.UserStatus;

import edu.algoventure.dto.response.AccountResponse;

import java.time.LocalDate;
import java.util.List;

public interface AccountService {
<<<<<<< Updated upstream
    AccountResponse authenticate(String email, String password);

    AccountResponse byEmail(String email);

    AccountResponse byId(String id);

    AccountResponse byIdForUpdate(String id);

    String passwordHash(String id);

    boolean existsByEmail(String email);

    List<AccountResponse> all();

    void create(String id, String email, String name, String passwordHash, UserRole role, UserStatus status);

    long lockAndCountActiveAdmins();

    void updateStatus(String id, UserStatus status);

    AccountResponse updatePersonal(String id, String email, String name, LocalDate dateOfBirth, String phone, String address);
=======
  AccountResponse authenticate(String identifier, String password);
  AccountResponse byEmail(String email);
  AccountResponse byId(String id);
  AccountResponse byIdForUpdate(String id);
  String passwordHash(String id);
  boolean existsByEmail(String email);
  List<AccountResponse> all();
  void create(String id, String email, String name, String passwordHash, UserRole role, UserStatus status);
  long lockAndCountActiveAdmins();
  AccountResponse updateProfile(String id, String name, UserRole role, UserStatus status);
  AccountResponse updatePersonal(String id, String email, String name, LocalDate dateOfBirth, String phone, String address);
  AccountResponse changeUsername(String id, String username);
>>>>>>> Stashed changes
}
