package edu.algoventure.repository;

import java.util.List;

import edu.algoventure.model.FeatureToggle;
import org.springframework.data.jpa.repository.JpaRepository;

public interface FeatureToggleRepository extends JpaRepository<FeatureToggle, String> {
    List<FeatureToggle> findAllByOrderByCategoryAscTitleAsc();
}
