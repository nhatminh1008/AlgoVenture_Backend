package edu.algoventure.controller;

import edu.algoventure.service.LearnerService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import static edu.algoventure.dto.LearnerDtos.*;

@RestController
@RequestMapping("/api/learner")
@RequiredArgsConstructor
public class LearnerController {

    private final LearnerService learnerService;

    @GetMapping("/classes")
    public ResponseEntity<?> getMyClasses(Authentication authentication) {
        return ResponseEntity.ok(learnerService.classes(authentication));
    }

    @PostMapping("/classes/join")
    public ResponseEntity<?> joinClass(Authentication authentication,
                                       @Valid @RequestBody Join joinRequest) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(learnerService.join(authentication, joinRequest));
    }

    @DeleteMapping("/classes/{classId}")
    public ResponseEntity<Void> leaveClass(Authentication authentication,
                                           @PathVariable String classId) {
        learnerService.leave(authentication, classId);
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/classes/{classId}/assignments")
    public ResponseEntity<?> getClassAssignments(Authentication authentication,
                                                  @PathVariable String classId) {
        return ResponseEntity.ok(learnerService.assignments(authentication, classId));
    }

    @GetMapping("/assignments/{assignmentId}")
    public ResponseEntity<?> getAssignment(Authentication authentication,
                                           @PathVariable String assignmentId) {
        return ResponseEntity.ok(learnerService.assignment(authentication, assignmentId));
    }

    @PostMapping("/assignments/{assignmentId}/attempts")
    @SuppressWarnings("unchecked")
    public ResponseEntity<?> submitQuiz(Authentication authentication,
                                        @PathVariable String assignmentId,
                                        @Valid @RequestBody Submit submitRequest) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(learnerService.submit(authentication, assignmentId, submitRequest));
    }

    @GetMapping("/assignments/{assignmentId}/attempts")
    public ResponseEntity<?> getAttempts(Authentication authentication,
                                         @PathVariable String assignmentId) {
        return ResponseEntity.ok(learnerService.attempts(authentication, assignmentId));
    }
}
