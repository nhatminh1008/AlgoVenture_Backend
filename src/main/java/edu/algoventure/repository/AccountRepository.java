package edu.algoventure.repository;

import edu.algoventure.enums.UserStatus;

import edu.algoventure.enums.UserRole;
import org.springframework.data.jpa.repository.Query;

import edu.algoventure.model.Account;
import jakarta.persistence.LockModeType;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;

/** Spring Data access to the existing app_users table. */
public interface AccountRepository extends JpaRepository<Account, String> {
  Optional<Account> findByEmail(String email);

  @Query("select account.id from Account account where account.email = :email")
  Optional<String> findIdByEmail(String email);

  boolean existsByEmail(String email);

  List<Account> findAllByOrderByJoinedDesc();

  long countByRoleAndStatus(UserRole role, UserStatus status);

  @Lock(LockModeType.PESSIMISTIC_WRITE)
  List<Account> findAllByRoleOrderById(UserRole role);

  @Lock(LockModeType.PESSIMISTIC_WRITE)
  @Query("select account from Account account where account.id = :id")
  Optional<Account> lockById(String id);

  @Lock(LockModeType.PESSIMISTIC_READ)
  @Query("select account from Account account where account.id = :id and account.role = :role and account.status = :status")
  Optional<Account> lockByIdWithRoleAndStatus(String id, UserRole role, UserStatus status);

  @Query("select account from Account account join Enrollment enrollment on enrollment.userId = account.id where enrollment.classId = :classId order by account.name, account.id")
  List<Account> findClassMembers(String classId);

  @Query("select account.role as role, count(account) as total from Account account group by account.role order by account.role")
  List<RoleCount> countByRole();

  interface RoleCount {
    UserRole getRole();
    long getTotal();
  }
}
