package edu.algoventure.controller;

import edu.algoventure.dto.response.LearnerClassResponse;
import edu.algoventure.dto.response.LearnerAssignmentResponse;
import edu.algoventure.dto.response.BubbleNextActionResponse;
import edu.algoventure.dto.response.ChallengeSetFeedback;
import edu.algoventure.dto.response.GameNotification;
import edu.algoventure.dto.response.QuizSubmissionResponse;

import java.util.List;

import edu.algoventure.dto.request.JoinClassRequest;
import edu.algoventure.dto.request.SubmitQuizRequest;

import edu.algoventure.service.GameNotificationService;
import edu.algoventure.service.LearnerService;
import edu.algoventure.service.ChallengeSetFeedbackService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/learner")
@RequiredArgsConstructor
public class LearnerController {

    private final LearnerService learnerService;
    private final ChallengeSetFeedbackService challengeFeedback;

    private final GameNotificationService notifications;

    @GetMapping("/game-notifications")
    public List<GameNotification> gameNotifications(Authentication authentication) {
        return notifications.forLearner(authentication);
    }

    // Lấy danh sách lớp mà sinh viên đã tham gia.
    @GetMapping("/classes")
    public ResponseEntity<List<LearnerClassResponse>> getMyClasses(Authentication authentication) {
        return ResponseEntity.ok(learnerService.classes(authentication));
    }

    // Tham gia lớp bằng mã mời.
    @PostMapping("/classes/join")
    public ResponseEntity<LearnerClassResponse> joinClass(Authentication authentication,
                                                          @Valid @RequestBody JoinClassRequest joinRequest) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(learnerService.join(authentication, joinRequest));
    }

    // Rời một lớp đang tham gia.
    @DeleteMapping("/classes/{classId}")
    public ResponseEntity<Void> leaveClass(Authentication authentication,
                                           @PathVariable String classId,
                                           @RequestHeader(value = "X-Classroom-Leave-Work", required = false)
                                           String confirmedWork) {
        learnerService.leave(authentication, classId, confirmedWork);
        return ResponseEntity.noContent().build();
    }

    // Lấy các bài được giao cho sinh viên trong một lớp.
    @GetMapping("/classes/{classId}/assignments")
    public ResponseEntity<List<LearnerAssignmentResponse>> getClassAssignments(Authentication authentication,
                                                                               @PathVariable String classId) {
        return ResponseEntity.ok().cacheControl(org.springframework.http.CacheControl.noStore())
                .body(learnerService.assignments(authentication, classId));
    }

    // Lấy chi tiết một bài được giao.
    @GetMapping("/assignments/{assignmentId}")
    public ResponseEntity<LearnerAssignmentResponse> getAssignment(Authentication authentication,
                                                                   @PathVariable String assignmentId) {
        return ResponseEntity.ok(learnerService.assignment(authentication, assignmentId));
    }

    @GetMapping("/assignments/{assignmentId}/challenge-feedback")
    public ChallengeSetFeedback getChallengeFeedback(Authentication authentication, @PathVariable String assignmentId) {
        return challengeFeedback.feedback(authentication, assignmentId);
    }

    @PostMapping("/assignments/{assignmentId}/challenge-feedback/bubble-replay")
    public ResponseEntity<BubbleNextActionResponse.Replay> recommendChallengeReplay(Authentication authentication,
                                                                                     @PathVariable String assignmentId) {
        var replay = challengeFeedback.bubbleReplay(authentication, assignmentId);
        return replay == null ? ResponseEntity.noContent().build() : ResponseEntity.ok(replay);
    }

    // Nộp câu trả lời trắc nghiệm và nhận kết quả.
    @PostMapping("/assignments/{assignmentId}/attempts")
    public ResponseEntity<QuizSubmissionResponse> submitQuiz(Authentication authentication,
                                                             @PathVariable String assignmentId,
                                                             @Valid @RequestBody SubmitQuizRequest submitRequest) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(learnerService.submit(authentication, assignmentId, submitRequest));
    }

    // Lấy lịch sử nộp bài trắc nghiệm của sinh viên.
    @GetMapping("/assignments/{assignmentId}/attempts")
    public ResponseEntity<List<QuizSubmissionResponse>> getAttempts(Authentication authentication,
                                                                    @PathVariable String assignmentId) {
        return ResponseEntity.ok(learnerService.attempts(authentication, assignmentId));
    }
}
