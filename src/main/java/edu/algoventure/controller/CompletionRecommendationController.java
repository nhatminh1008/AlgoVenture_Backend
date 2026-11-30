package edu.algoventure.controller;

import edu.algoventure.dto.response.CompletionRecommendation;
import edu.algoventure.service.AccountService;
import edu.algoventure.service.impl.CompletionRecommendationService;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/game/me/completion-recommendations")
@RequiredArgsConstructor
public class CompletionRecommendationController {
    private final CompletionRecommendationService recommendations;
    private final AccountService accounts;

    @PostMapping("/{easyAttemptId}")
    public ResponseEntity<CompletionRecommendation> recommend(Authentication auth, @PathVariable UUID easyAttemptId) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(
                recommendations.recommend(accounts.idByEmail(auth.getName()), easyAttemptId));
    }

    @GetMapping("/pending")
    public ResponseEntity<List<CompletionRecommendation>> pending(Authentication auth) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(
                recommendations.pending(accounts.idByEmail(auth.getName())));
    }

    @GetMapping("/latest")
    public ResponseEntity<CompletionRecommendation> latest(Authentication auth, @RequestParam(required = false) String lessonId,
                                                            @RequestParam(required = false) UUID assignmentId) {
        if (assignmentId == null) {
            var latest = recommendations.pending(accounts.idByEmail(auth.getName())).stream()
                    .filter(item -> lessonId == null || lessonId.equals(item.lessonId())).findFirst();
            if (latest.isPresent()) return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(latest.get());
        }
        return ResponseEntity.noContent().cacheControl(CacheControl.noStore()).build();
    }
}
