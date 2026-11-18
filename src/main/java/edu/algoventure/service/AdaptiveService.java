package edu.algoventure.service;

import edu.algoventure.dto.response.PracticeExercisesResponse;
import edu.algoventure.dto.response.PracticeRecommendationResponse;
import edu.algoventure.dto.response.KnowledgeStateResponse;
import edu.algoventure.dto.response.BubbleNextActionResponse;

import edu.algoventure.dto.request.RecommendPracticeRequest;
import edu.algoventure.enums.GameDifficulty;

import java.util.List;
import java.util.UUID;

import org.springframework.security.core.Authentication;

public interface AdaptiveService {
    String owner(Authentication auth);

    List<PracticeCatalogService.Exercise> eligible(String uid, UUID assignmentId, String lessonId);

    default List<PracticeCatalogService.Exercise> eligible(String uid, UUID assignmentId) {
        return eligible(uid, assignmentId, "bubble");
    }

    PracticeExercisesResponse exercises(Authentication auth, UUID assignmentId, String lessonId);

    default PracticeExercisesResponse exercises(Authentication auth, UUID assignmentId) {
        return exercises(auth, assignmentId, "bubble");
    }

    PracticeRecommendationResponse recommend(Authentication auth, RecommendPracticeRequest request);

    BubbleNextActionResponse.Replay recommendBubbleReplay(String uid, UUID attemptId, GameDifficulty maximumDifficulty);

    KnowledgeStateResponse knowledgeState(Authentication auth, UUID assignmentId, String lessonId);
}
