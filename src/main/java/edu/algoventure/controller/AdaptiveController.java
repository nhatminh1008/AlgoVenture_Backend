package edu.algoventure.controller;

import edu.algoventure.service.AdaptiveService;
import jakarta.validation.Valid;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import static edu.algoventure.dto.AdaptiveDtos.*;

@RestController
@RequestMapping("/api/game/me/practice")
@RequiredArgsConstructor
public class AdaptiveController {

    private final AdaptiveService adaptiveService;

    @GetMapping("/exercises")
    public ResponseEntity<?> getEligibleExercises(Authentication authentication,
                                                   @RequestParam(required = false) UUID assignmentId) {
        return ResponseEntity.ok(adaptiveService.exercises(authentication, assignmentId));
    }

    @PostMapping("/recommendations")
    public ResponseEntity<?> getRecommendation(Authentication authentication,
                                                @Valid @RequestBody Recommend recommendRequest) {
        return ResponseEntity.ok(adaptiveService.recommend(authentication, recommendRequest));
    }
}
