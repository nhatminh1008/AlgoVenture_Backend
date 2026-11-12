package edu.algoventure.controller;

import edu.algoventure.dto.response.GameStateResponse;
import edu.algoventure.dto.response.BubbleChallengeResponse;
import edu.algoventure.dto.response.CurriculumResponse;
import edu.algoventure.dto.response.LeaderboardResponse;

import edu.algoventure.dto.request.CompleteLessonRequest;
import edu.algoventure.dto.request.UpdateGameProfileRequest;

import edu.algoventure.service.GameService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/game")
@RequiredArgsConstructor
public class GameController {

    private final GameService gameService;

    @GetMapping("/me/state")
    public ResponseEntity<GameStateResponse> getGameState(Authentication authentication) {
        return ResponseEntity.ok(gameService.state(authentication));
    }

    @PutMapping("/me/profile")
    public ResponseEntity<GameStateResponse> updateProfile(Authentication authentication,
                                           @Valid @RequestBody UpdateGameProfileRequest profile) {
        return ResponseEntity.ok(gameService.profile(authentication, profile));
    }

    @PostMapping("/me/bubble-challenges")
    public ResponseEntity<BubbleChallengeResponse> issueBubbleChallenge(Authentication authentication,
                                                   @RequestParam(required = false) String assignmentId) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(gameService.issueBubbleChallenge(authentication, assignmentId));
    }

    @PostMapping("/me/completions")
    public ResponseEntity<GameStateResponse> completeLesson(Authentication authentication,
                                            @Valid @RequestBody CompleteLessonRequest completion) {
        return ResponseEntity.ok(gameService.complete(authentication, completion));
    }

    @GetMapping("/curriculum")
    public ResponseEntity<CurriculumResponse> getCurriculum() {
        return ResponseEntity.ok(gameService.curriculum());
    }

    @GetMapping("/leaderboard")
    public ResponseEntity<LeaderboardResponse> getLeaderboard(Authentication authentication,
                                             @RequestParam(defaultValue = "weekly") String period) {
        return ResponseEntity.ok(gameService.leaderboard(authentication, period));
    }
}
