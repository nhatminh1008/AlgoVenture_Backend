package edu.algoventure.repository;

import edu.algoventure.model.LearnerActivityDay;
import edu.algoventure.model.LearnerActivityDayId;

import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;

public interface LearnerActivityDayRepository extends JpaRepository<LearnerActivityDay, LearnerActivityDayId> {
    List<LearnerActivityDay> findAllByUserIdOrderByActivityDate(String userId);
}
