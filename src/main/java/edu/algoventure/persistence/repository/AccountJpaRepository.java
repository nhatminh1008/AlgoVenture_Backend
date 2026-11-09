package edu.algoventure.persistence.repository;

import edu.algoventure.persistence.entity.AccountEntity;
import jakarta.persistence.LockModeType;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;

/** Spring Data access to the existing app_users table. */
public interface AccountJpaRepository extends JpaRepository<AccountEntity, String> {
  Optional<AccountEntity> findByEmail(String email);

  boolean existsByEmail(String email);

  List<AccountEntity> findAllByOrderByJoinedDesc();

  long countByRoleAndStatus(String role, String status);

  @Lock(LockModeType.PESSIMISTIC_WRITE)
  List<AccountEntity> findAllByRoleOrderById(String role);
}
