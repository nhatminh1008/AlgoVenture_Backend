package edu.algoventure.controller;

import edu.algoventure.dto.response.KnowledgeStateResponse;
import edu.algoventure.service.AdaptiveService;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequiredArgsConstructor
public class KnowledgeStateController {
    private final AdaptiveService adaptiveService;

    @GetMapping("/api/game/me/knowledge-state")
    public KnowledgeStateResponse knowledgeState(Authentication authentication,
            @RequestParam(defaultValue = "bubble") String lessonId,
            @RequestParam(required = false) UUID assignmentId) {
        return adaptiveService.knowledgeState(authentication, assignmentId, lessonId);
    }
}
