package edu.algoventure.controller;

import edu.algoventure.dto.response.GameStateResponse;
import edu.algoventure.dto.response.LessonRuleResponse;
import edu.algoventure.dto.response.BubbleChallengeResponse;
import edu.algoventure.dto.response.CurriculumResponse;
import edu.algoventure.dto.response.LeaderboardResponse;
import edu.algoventure.dto.response.SearchChallengeResponse;
import edu.algoventure.dto.response.CollectionChallengeResponse;

import edu.algoventure.domain.game.SandboxCollectionTrace;
import edu.algoventure.dto.request.CompleteLessonRequest;
import edu.algoventure.dto.request.SandboxCollectionCheckRequest;
import edu.algoventure.exception.ApplicationException;
import edu.algoventure.dto.request.UpdateGameProfileRequest;

import edu.algoventure.service.GameService;
import edu.algoventure.service.GameFeatures;
import edu.algoventure.service.AdminService;
import edu.algoventure.dto.response.SystemSettingsResponse;
import edu.algoventure.dto.response.FeatureFlagResponse;

import java.util.List;
import java.util.Map;

import org.springframework.http.CacheControl;
import edu.algoventure.service.SearchChallengeService;
import edu.algoventure.service.CollectionChallengeService;
import edu.algoventure.service.GraphChallengeService;
import edu.algoventure.service.SortChallengeService;
import edu.algoventure.service.LinkedRouteChallengeService;
import edu.algoventure.service.TreeTraversalChallengeService;
import edu.algoventure.service.TreeWorkChallengeService;
import edu.algoventure.service.MatrixChallengeService;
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
    private final GameFeatures gameFeatures;
    private final AdminService adminService;
    private final SearchChallengeService searchChallenges;
    private final CollectionChallengeService collectionChallenges;
    private final GraphChallengeService graphChallenges;
    private final SortChallengeService sortChallenges;
    private final LinkedRouteChallengeService linkedRoutes;
    private final TreeTraversalChallengeService treeTraversals;
    private final TreeWorkChallengeService treeWork;
    private final MatrixChallengeService matrixChallenges;

    @GetMapping("/features")
    public ResponseEntity<List<FeatureFlagResponse>> getFeatures() {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(gameFeatures.list());
    }

    @GetMapping("/settings")
    public ResponseEntity<SystemSettingsResponse> getGameSettings() {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(adminService.settings());
    }

    @GetMapping("/lesson-rules")
    public ResponseEntity<List<LessonRuleResponse>> getLessonRules() {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(gameService.lessonRules());
    }

    @GetMapping("/me/assignment-lesson-access")
    public ResponseEntity<Void> checkAssignmentLessonAccess(Authentication authentication,
                                                            @RequestParam String assignmentId, @RequestParam String lessonId) {
        gameService.requireAssignmentLessonAccess(authentication, assignmentId, lessonId);
        return ResponseEntity.noContent().cacheControl(CacheControl.noStore()).build();
    }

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

    @PostMapping("/me/search-challenges")
    public ResponseEntity<SearchChallengeResponse> issueSearchChallenge(Authentication authentication,
                                                                        @RequestParam String lessonId, @RequestParam(required = false) String assignmentId) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(searchChallenges.issue(authentication, lessonId, assignmentId));
    }

    @PostMapping("/me/collection-challenges")
    public ResponseEntity<CollectionChallengeResponse> issueCollectionChallenge(Authentication authentication,
                                                                                @RequestParam String lessonId, @RequestParam(required = false) String assignmentId) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(collectionChallenges.issue(authentication, lessonId, assignmentId));
    }

    @PostMapping("/me/sandbox/collection/check")
    public Map<String, Boolean> checkSandboxCollection(@Valid @RequestBody SandboxCollectionCheckRequest request) {
        gameFeatures.requireEnabled("sandbox");
        if (adminService.settings().isMaintenance()) {
            throw ApplicationException.serviceUnavailable("Sandbox tạm dừng trong thời gian bảo trì.");
        }
        return Map.of("correct", SandboxCollectionTrace.grade(
                request.type(), request.commands(), request.question(), request.answer()));
    }

    @PostMapping("/me/graph-challenges")
    public ResponseEntity<GraphChallengeService.IssuedGraphChallenge> issueGraphChallenge(Authentication authentication,
                                                                                          @RequestParam String lessonId, @RequestParam(required = false) String assignmentId,
                                                                                          @RequestParam String client, @RequestParam int level) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(graphChallenges.issue(authentication, lessonId, assignmentId, client, level));
    }

    @PostMapping("/me/sort-challenges")
    public ResponseEntity<SortChallengeService.IssuedSortChallenge> issueSortChallenge(Authentication authentication,
                                                                                       @RequestParam String lessonId, @RequestParam(required = false) String assignmentId) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(sortChallenges.issue(authentication, lessonId, assignmentId));
    }

    @PostMapping("/me/linked-route-challenges")
    public ResponseEntity<LinkedRouteChallengeService.IssuedLinkedRoute> issueLinkedRoute(Authentication authentication,
                                                                                          @RequestParam String lessonId, @RequestParam int stage, @RequestParam(required = false) String assignmentId) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(linkedRoutes.issue(authentication, lessonId, stage, assignmentId));
    }

    @PostMapping("/me/tree-traversal-challenges")
    public ResponseEntity<TreeTraversalChallengeService.IssuedTreeTraversal> issueTreeTraversal(Authentication authentication,
                                                                                                @RequestParam String lessonId, @RequestParam String client, @RequestParam(required = false) String assignmentId) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(treeTraversals.issue(authentication, lessonId, client, assignmentId));
    }

    @PostMapping("/me/tree-work-challenges")
    public ResponseEntity<TreeWorkChallengeService.IssuedTreeWork> issueTreeWork(Authentication authentication,
                                                                                 @RequestParam String lessonId, @RequestParam(required = false) String assignmentId) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(treeWork.issue(authentication, lessonId, assignmentId));
    }

    @PostMapping("/me/matrix-challenges")
    public ResponseEntity<MatrixChallengeService.IssuedMatrixChallenge> issueMatrixChallenge(
            Authentication authentication, @RequestParam String lessonId,
            @RequestParam(required = false) String assignmentId) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(matrixChallenges.issue(authentication, lessonId, assignmentId));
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
