package edu.algoventure.repository;

import edu.algoventure.model.AdaptiveRecommendation;

import java.util.Optional;
import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface AdaptiveRecommendationRepository extends JpaRepository<AdaptiveRecommendation, String> {
    Optional<AdaptiveRecommendation> findByUserIdAndClientRequestId(String userId, String clientRequestId);

    Optional<AdaptiveRecommendation> findByIdAndUserId(String id, String userId);

    @Query(value = """
            select * from adaptive_recommendations where user_id = :userId
              and client_request_id not like 'c:%'
            order by created_at desc, id desc limit 5
            """, nativeQuery = true)
    List<AdaptiveRecommendation> findRecentPractice(String userId);
}
