package edu.algoventure.repository;

import edu.algoventure.model.SystemSetting;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import jakarta.persistence.LockModeType;
import java.util.Optional;

public interface SystemSettingRepository extends JpaRepository<SystemSetting, Integer> {
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select setting from SystemSetting setting where setting.id = :id")
    Optional<SystemSetting> lockById(Integer id);
}
