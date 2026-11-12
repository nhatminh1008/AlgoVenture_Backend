package edu.algoventure.repository;

import edu.algoventure.enums.UserStatus;

import edu.algoventure.enums.UserRole;

import edu.algoventure.model.LearnerProfile;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface LearnerProfileRepository extends JpaRepository<LearnerProfile, String> {
  @Query("select profile from LearnerProfile profile join profile.account account where account.role = :role and account.status = :status")
  List<LearnerProfile> findActiveProfiles(UserRole role, UserStatus status);
}
