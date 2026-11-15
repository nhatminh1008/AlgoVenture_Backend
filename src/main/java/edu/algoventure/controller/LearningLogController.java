package edu.algoventure.controller;

import edu.algoventure.dto.response.LearningAttemptResponse;
import edu.algoventure.dto.response.LearningObservationsResponse;

import edu.algoventure.dto.response.LearningUploadResponse;

import edu.algoventure.dto.request.UploadBubbleAttemptRequest;
import edu.algoventure.dto.request.UploadGameplayAttemptRequest;

import edu.algoventure.service.LearningLogService;
import jakarta.validation.Valid;

import java.util.UUID;

import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/game/me/learning-attempts")
@RequiredArgsConstructor
public class LearningLogController {

    private final LearningLogService learningLogService;

    @PutMapping(value = "/{attemptId}", params = "!format")
    public ResponseEntity<LearningUploadResponse> uploadBubbleAttempt(Authentication authentication,
                                                                      @PathVariable UUID attemptId,
                                                                      @Valid @RequestBody UploadBubbleAttemptRequest uploadRequest) {
        return ResponseEntity.ok(learningLogService.upload(authentication, attemptId, uploadRequest));
    }

    @PutMapping(value = "/{attemptId}", params = "format=gameplay-v1")
    public ResponseEntity<LearningUploadResponse> uploadGameplayAttempt(Authentication authentication,
                                                                        @PathVariable UUID attemptId,
                                                                        @Valid @RequestBody UploadGameplayAttemptRequest uploadRequest) {
        return ResponseEntity.ok(learningLogService.uploadGameplay(authentication, attemptId, uploadRequest));
    }

    @GetMapping("/{attemptId}")
    public ResponseEntity<LearningAttemptResponse> getAttempt(Authentication authentication,
                                                              @PathVariable UUID attemptId) {
        return ResponseEntity.ok(learningLogService.get(authentication, attemptId));
    }

    @GetMapping("/{attemptId}/observations")
    public ResponseEntity<LearningObservationsResponse> getObservations(Authentication authentication,
                                                                        @PathVariable UUID attemptId) {
        return ResponseEntity.ok(learningLogService.observations(authentication, attemptId));
    }
}
