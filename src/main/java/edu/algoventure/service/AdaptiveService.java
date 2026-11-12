package edu.algoventure.service;

import edu.algoventure.dto.response.PracticeExercisesResponse;
import edu.algoventure.dto.response.PracticeRecommendationResponse;

import edu.algoventure.dto.request.RecommendPracticeRequest;

import java.util.List;
import java.util.UUID;
import org.springframework.security.core.Authentication;

public interface AdaptiveService {
    String owner(Authentication auth);
    List<PracticeCatalogService.Exercise> eligible(String uid, UUID assignmentId);
    PracticeExercisesResponse exercises(Authentication auth, UUID assignmentId);
    PracticeRecommendationResponse recommend(Authentication auth, RecommendPracticeRequest request);
}
