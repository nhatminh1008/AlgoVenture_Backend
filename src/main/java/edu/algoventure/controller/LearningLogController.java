package edu.algoventure.controller;

import edu.algoventure.dto.response.LearningAttemptResponse;
import edu.algoventure.dto.response.LearningObservationsResponse;

import edu.algoventure.dto.response.LearningUploadResponse;

import edu.algoventure.dto.request.UploadBubbleAttemptRequest;
import edu.algoventure.dto.request.UploadGameplayAttemptRequest;

import edu.algoventure.service.LearningLogService;
import edu.algoventure.service.ClassroomGames;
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
    private final ClassroomGames games;

    // Gửi nhật ký chơi bubble sort của guest đồng bộ với log khi đăng ký tài khoản
    @PutMapping(value = "/{attemptId}", params = "!format")
    public ResponseEntity<LearningUploadResponse> uploadBubbleAttempt(Authentication authentication,
                                                                      @PathVariable UUID attemptId,
                                                                      @Valid @RequestBody UploadBubbleAttemptRequest uploadRequest) {
        UUID work = uploadRequest.getAssignmentId();
        return ResponseEntity.ok(games.write(authentication.getName(), work == null ? null : work.toString(),
                uploadRequest.getLessonId(), attemptId, attemptId, uploadRequest.getEvents().size(),
                () -> learningLogService.upload(authentication, attemptId, uploadRequest)));
    }

    // Gửi nhật ký một lượt chơi theo định dạng dùng chung.
    @PutMapping(value = "/{attemptId}", params = "format=gameplay-v1")
    public ResponseEntity<LearningUploadResponse> uploadGameplayAttempt(Authentication authentication,
                                                                        @PathVariable UUID attemptId,
                                                                        @Valid @RequestBody UploadGameplayAttemptRequest uploadRequest) {
        UUID work = uploadRequest.getAssignmentId(), challenge = uploadRequest.getServerChallengeId();
        return ResponseEntity.ok(games.write(authentication.getName(), work == null ? null : work.toString(),
                uploadRequest.getLessonId(), challenge == null ? attemptId : challenge, attemptId,
                uploadRequest.getEvents().size(), () -> learningLogService.uploadGameplay(authentication, attemptId, uploadRequest)));
    }

    // Lấy chi tiết một lượt chơi đã lưu.
    @GetMapping("/{attemptId}")
    public ResponseEntity<LearningAttemptResponse> getAttempt(Authentication authentication,
                                                              @PathVariable UUID attemptId) {
        return ResponseEntity.ok(learningLogService.get(authentication, attemptId));
    }

    // Lấy dữ liệu học tập rút ra từ các lượt chơi.
    @GetMapping("/{attemptId}/observations")
    public ResponseEntity<LearningObservationsResponse> getObservations(Authentication authentication,
                                                                        @PathVariable UUID attemptId) {
        return ResponseEntity.ok(learningLogService.observations(authentication, attemptId));
    }
}
