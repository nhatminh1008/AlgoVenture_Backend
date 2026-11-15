package edu.algoventure.repository;

import edu.algoventure.model.AdaptiveRecommendation;

import java.util.Optional;
import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;

public interface AdaptiveRecommendationRepository extends JpaRepository<AdaptiveRecommendation, String> {
    Optional<AdaptiveRecommendation> findByUserIdAndClientRequestId(String userId, String clientRequestId);

    Optional<AdaptiveRecommendation> findByIdAndUserId(String id, String userId);

    List<AdaptiveRecommendation> findTop5ByUserIdOrderByCreatedAtDescIdDesc(String userId);
}
