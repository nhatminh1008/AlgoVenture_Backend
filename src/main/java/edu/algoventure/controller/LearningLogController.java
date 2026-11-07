package edu.algoventure.controller;

import edu.algoventure.dto.GameplayLogDtos;
import edu.algoventure.service.LearningLogService;
import jakarta.validation.Valid;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import static edu.algoventure.dto.LearningLogDtos.*;

@RestController
@RequestMapping("/api/game/me/learning-attempts")
@RequiredArgsConstructor
public class LearningLogController {

    private final LearningLogService learningLogService;

    @PutMapping(value = "/{attemptId}", params = "!format")
    public ResponseEntity<?> uploadBubbleAttempt(Authentication authentication,
                                                  @PathVariable UUID attemptId,
                                                  @Valid @RequestBody Upload uploadRequest) {
        return ResponseEntity.ok(learningLogService.upload(authentication, attemptId, uploadRequest));
    }

    @PutMapping(value = "/{attemptId}", params = "format=gameplay-v1")
    public ResponseEntity<?> uploadGameplayAttempt(Authentication authentication,
                                                    @PathVariable UUID attemptId,
                                                    @Valid @RequestBody GameplayLogDtos.Upload uploadRequest) {
        return ResponseEntity.ok(learningLogService.uploadGameplay(authentication, attemptId, uploadRequest));
    }

    @GetMapping("/{attemptId}")
    public ResponseEntity<?> getAttempt(Authentication authentication,
                                        @PathVariable UUID attemptId) {
        return ResponseEntity.ok(learningLogService.get(authentication, attemptId));
    }

    @GetMapping("/{attemptId}/observations")
    public ResponseEntity<?> getObservations(Authentication authentication,
                                             @PathVariable UUID attemptId) {
        return ResponseEntity.ok(learningLogService.observations(authentication, attemptId));
    }
}
