package edu.algoventure.controller;

import edu.algoventure.dto.response.PracticeExercisesResponse;
import edu.algoventure.dto.response.PracticeRecommendationResponse;

import edu.algoventure.dto.request.RecommendPracticeRequest;

import edu.algoventure.service.AdaptiveService;
import jakarta.validation.Valid;

import java.util.UUID;

import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/game/me/practice")
@RequiredArgsConstructor
public class AdaptiveController {

    private final AdaptiveService adaptiveService;

    // Lấy bài luyện tập phù hợp với bài học hoặc bài được giao.
    @GetMapping("/exercises")
    public ResponseEntity<PracticeExercisesResponse> getEligibleExercises(Authentication authentication,
                                                                          @RequestParam(required = false) UUID assignmentId,
                                                                          @RequestParam(defaultValue = "bubble") String lessonId) {
        return ResponseEntity.ok(adaptiveService.exercises(authentication, assignmentId, lessonId));
    }

    // Đề xuất bài luyện tập cho người chơi.
    @PostMapping("/recommendations")
    public ResponseEntity<PracticeRecommendationResponse> getRecommendation(Authentication authentication,
                                                                            @Valid @RequestBody RecommendPracticeRequest recommendRequest) {
        return ResponseEntity.ok(adaptiveService.recommend(authentication, recommendRequest));
    }
}
