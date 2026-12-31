package edu.algoventure.controller;

import edu.algoventure.dto.request.SubmitQuizRequest;
import edu.algoventure.dto.response.QuizResponse;
import edu.algoventure.dto.response.QuizSessionResponse;
import edu.algoventure.service.AccountService;
import edu.algoventure.service.QuizService;
import edu.algoventure.service.QuizSessions;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

@RestController
@RequiredArgsConstructor
public class QuizSessionController {
    private final AccountService accounts;
    private final QuizSessions sessions;
    private final QuizService quizzes;

    public record Start(@NotBlank @Size(max = 200) String deviceId) {}
    public record AnswerRelease(@NotNull Boolean published) {}

    @PostMapping("/api/learner/assignments/{id}/start")
    public QuizSessionResponse start(Authentication auth, @PathVariable String id, @Valid @RequestBody Start request) {
        return sessions.start(accounts.idByEmail(auth.getName()), id, request.deviceId());
    }

    @PutMapping("/api/learner/assignments/{id}/draft")
    public QuizSessionResponse draft(Authentication auth, @PathVariable String id,
            @Valid @RequestBody SubmitQuizRequest request) {
        return sessions.saveDraft(accounts.idByEmail(auth.getName()), id, request);
    }

    @PutMapping("/api/instructor/quizzes/{id}/answers")
    public QuizResponse publish(Authentication auth, @PathVariable String id,
            @Valid @RequestBody AnswerRelease request) {
        return quizzes.publishAnswers(accounts.idByEmail(auth.getName()), id, request.published());
    }
}
