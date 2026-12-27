package edu.algoventure.repository;

import java.util.List;

import edu.algoventure.model.FeatureToggle;
import org.springframework.data.jpa.repository.JpaRepository;

public interface FeatureToggleRepository extends JpaRepository<FeatureToggle, String> {
    List<FeatureToggle> findAllByOrderByCategoryAscTitleAsc();

    @org.springframework.data.jpa.repository.Lock(jakarta.persistence.LockModeType.PESSIMISTIC_WRITE)
    java.util.Optional<FeatureToggle> findFirstById(String id);
}
