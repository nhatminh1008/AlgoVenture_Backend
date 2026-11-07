package edu.algoventure.controller;

import edu.algoventure.service.GameService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import static edu.algoventure.dto.GameDtos.*;

@RestController
@RequestMapping("/api/game")
@RequiredArgsConstructor
public class GameController {

    private final GameService gameService;

    @GetMapping("/me/state")
    public ResponseEntity<?> getGameState(Authentication authentication) {
        return ResponseEntity.ok(gameService.state(authentication));
    }

    @PutMapping("/me/profile")
    public ResponseEntity<?> updateProfile(Authentication authentication,
                                           @Valid @RequestBody Profile profile) {
        return ResponseEntity.ok(gameService.profile(authentication, profile));
    }

    @PostMapping("/me/bubble-challenges")
    public ResponseEntity<?> issueBubbleChallenge(Authentication authentication,
                                                   @RequestParam(required = false) String assignmentId) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(gameService.issueBubbleChallenge(authentication, assignmentId));
    }

    @PostMapping("/me/completions")
    public ResponseEntity<?> completeLesson(Authentication authentication,
                                            @Valid @RequestBody Completion completion) {
        return ResponseEntity.ok(gameService.complete(authentication, completion));
    }

    @GetMapping("/curriculum")
    public ResponseEntity<?> getCurriculum() {
        return ResponseEntity.ok(gameService.curriculum());
    }

    @GetMapping("/leaderboard")
    public ResponseEntity<?> getLeaderboard(Authentication authentication,
                                             @RequestParam(defaultValue = "weekly") String period) {
        return ResponseEntity.ok(gameService.leaderboard(authentication, period));
    }
}
