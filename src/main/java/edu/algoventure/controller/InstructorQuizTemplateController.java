package edu.algoventure.controller;

import edu.algoventure.dto.request.DeliverQuizTemplateRequest;
import edu.algoventure.dto.request.SaveQuizTemplateRequest;
import edu.algoventure.dto.response.QuizResponse;
import edu.algoventure.dto.response.QuizTemplateResponse;
import edu.algoventure.service.AccountService;
import edu.algoventure.service.QuizService;
import jakarta.validation.Valid;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/instructor")
@RequiredArgsConstructor
public class InstructorQuizTemplateController {
    private final QuizService quizzes;
    private final AccountService accounts;

    @GetMapping("/quiz-templates")
    public List<QuizTemplateResponse> templates(Authentication authentication) {
        return quizzes.templates(owner(authentication));
    }

    @PostMapping("/quiz-templates")
    @ResponseStatus(HttpStatus.CREATED)
    public QuizTemplateResponse create(Authentication authentication, @Valid @RequestBody SaveQuizTemplateRequest request) {
        return quizzes.saveTemplate(owner(authentication), null, request);
    }

    @PutMapping("/quiz-templates/{id}")
    public QuizTemplateResponse update(Authentication authentication, @PathVariable String id,
            @Valid @RequestBody SaveQuizTemplateRequest request) {
        return quizzes.saveTemplate(owner(authentication), id, request);
    }

    @PostMapping("/quiz-templates/{id}/duplicate")
    @ResponseStatus(HttpStatus.CREATED)
    public QuizTemplateResponse duplicate(Authentication authentication, @PathVariable String id) {
        return quizzes.duplicateTemplate(owner(authentication), id);
    }

    @DeleteMapping("/quiz-templates/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void archive(Authentication authentication, @PathVariable String id) {
        quizzes.archiveTemplate(owner(authentication), id);
    }

    @PostMapping("/classes/{classId}/quiz-deliveries")
    @ResponseStatus(HttpStatus.CREATED)
    public QuizResponse deliver(Authentication authentication, @PathVariable String classId,
            @Valid @RequestBody DeliverQuizTemplateRequest request) {
        return quizzes.deliverTemplate(owner(authentication), classId, request);
    }

    @PostMapping("/classes/{classId}/quizzes/{quizId}/copy-to-library")
    @ResponseStatus(HttpStatus.CREATED)
    public QuizTemplateResponse copy(Authentication authentication, @PathVariable String classId, @PathVariable String quizId) {
        return quizzes.copyToLibrary(owner(authentication), classId, quizId);
    }

    private String owner(Authentication authentication) {
        return accounts.idByEmail(authentication.getName());
    }
}
