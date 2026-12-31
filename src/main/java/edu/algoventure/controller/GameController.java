package edu.algoventure.controller;

import edu.algoventure.dto.response.GameStateResponse;
import edu.algoventure.dto.response.AttemptResultResponse;
import edu.algoventure.dto.response.LessonRuleResponse;
import edu.algoventure.dto.response.BubbleChallengeResponse;
import edu.algoventure.dto.response.BubbleNextActionResponse;
import edu.algoventure.service.impl.BubbleNextActionService;
import edu.algoventure.service.impl.NextPlayService;
import edu.algoventure.dto.response.CurriculumResponse;
import edu.algoventure.dto.response.LeaderboardResponse;
import edu.algoventure.dto.response.SearchChallengeResponse;
import edu.algoventure.dto.response.CollectionChallengeResponse;

import edu.algoventure.dto.request.CompleteLessonRequest;
import edu.algoventure.dto.request.UpdateGameProfileRequest;
import edu.algoventure.enums.GameDifficulty;
import edu.algoventure.exception.ApplicationException;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Schema;

import edu.algoventure.service.GameService;
import edu.algoventure.service.GameFeatures;
import edu.algoventure.service.AdminService;
import edu.algoventure.dto.response.GameSettingsResponse;
import edu.algoventure.service.AchievementService;
import edu.algoventure.dto.response.FeatureFlagResponse;

import java.util.List;

import org.springframework.http.CacheControl;
import edu.algoventure.service.SearchChallengeService;
import edu.algoventure.service.CollectionChallengeService;
import edu.algoventure.service.GraphChallengeService;
import edu.algoventure.service.SortChallengeService;
import edu.algoventure.service.LinkedRouteChallengeService;
import edu.algoventure.service.TreeTraversalChallengeService;
import edu.algoventure.service.TreeWorkChallengeService;
import edu.algoventure.service.MatrixChallengeService;
import edu.algoventure.service.MapCourseService;
import jakarta.validation.Valid;
import java.util.UUID;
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
    private final edu.algoventure.service.ClassroomGames classroomGames;
    private final edu.algoventure.service.AccountService classroomAccounts;

    @org.springframework.web.bind.annotation.ModelAttribute
    public void checkDevice(jakarta.servlet.http.HttpServletRequest request, Authentication auth) {
        String work=request.getParameter("assignmentId");
        if(work==null || work.isBlank() || auth==null) return;
        boolean issuing="POST".equals(request.getMethod()) && request.getRequestURI().endsWith("-challenges");
        if(!issuing && !"true".equalsIgnoreCase(request.getHeader("X-Classroom-Playing"))) return;
        String uid=classroomAccounts.idByEmail(auth.getName());
        String key=request.getParameter(issuing ? "clientRequestId" : "clientAttemptId");
        String board=null;
        if(key!=null && !key.isBlank()) {
            String lesson=request.getRequestURI().endsWith("/bubble-challenges") ? "bubble" : request.getParameter("lessonId");
            try {
                UUID id=UUID.fromString(key);
                board=issuing ? edu.algoventure.service.ChallengeIssuance.requestBoardId(uid,lesson==null?"":lesson,id)
                        : id.toString();
            } catch(IllegalArgumentException invalid) {
                throw ApplicationException.validationFailed("Mã yêu cầu không hợp lệ.");
            }
        }
        if(classroomGames.switchDevice(uid,work,board))
            throw edu.algoventure.exception.ApplicationException.resourceConflict("Đã tự nộp do đổi thiết bị.");
    }
    private final BubbleNextActionService bubbleNextActions;
    private final NextPlayService nextPlay;
    private final GameFeatures gameFeatures;
    private final AdminService adminService;
    private final AchievementService achievements;
    private final SearchChallengeService searchChallenges;
    private final CollectionChallengeService collectionChallenges;
    private final GraphChallengeService graphChallenges;
    private final SortChallengeService sortChallenges;
    private final LinkedRouteChallengeService linkedRoutes;
    private final TreeTraversalChallengeService treeTraversals;
    private final TreeWorkChallengeService treeWork;
    private final MatrixChallengeService matrixChallenges;
    private final MapCourseService mapCourses;

    // Lấy trạng thái bật hoặc tắt của các tính năng trong game.
    @GetMapping("/features")
    public ResponseEntity<List<FeatureFlagResponse>> getFeatures() {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(gameFeatures.list());
    }

    // Lấy cấu hình hệ thống mà game sử dụng.
    @GetMapping("/settings")
    public ResponseEntity<GameSettingsResponse> getGameSettings() {
        var settings = adminService.settings();
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(
                new GameSettingsResponse(settings.getPlatformName(), settings.isMaintenance(), settings.getTopicNames(),
                        achievements.availability(), settings.getMaintenanceState()));
    }

    // Lấy quy tắc áp dụng cho các bài học trong game.
    @GetMapping("/lesson-rules")
    public ResponseEntity<List<LessonRuleResponse>> getLessonRules() {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(gameService.lessonRules());
    }

    // Kiểm tra người chơi có quyền mở bài học trong bài được giao hay không.
    @GetMapping("/me/assignment-lesson-access")
    public ResponseEntity<GameService.AssignmentTiming> checkAssignmentLessonAccess(Authentication authentication,
                                                            @RequestParam String assignmentId, @RequestParam String lessonId,
                                                            @RequestParam(required = false) Integer stage,
                                                            @RequestParam(defaultValue = "false") boolean starting,
                                                            @RequestParam(defaultValue = "false") boolean timing,
                                                            @RequestParam(required = false) UUID clientAttemptId) {
        var schedule = gameService.requireAssignmentLessonAccess(authentication, assignmentId, lessonId, stage,
                starting, timing, clientAttemptId);
        if (timing) return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(schedule);
        return ResponseEntity.noContent().cacheControl(CacheControl.noStore()).build();
    }

    // Lấy trạng thái và tiến độ hiện tại của người chơi.
    @GetMapping("/me/state")
    public ResponseEntity<GameStateResponse> getGameState(Authentication authentication) {
        return ResponseEntity.ok(gameService.state(authentication));
    }

    @PostMapping("/me/map-course-challenges")
    public ResponseEntity<MapCourseService.Issued> issueMapCourse(Authentication authentication, @RequestParam String lessonId,
                                                                 @RequestParam(required = false) Integer stage,
            @RequestParam(required = false) String exerciseId) {
        return ResponseEntity.status(HttpStatus.CREATED).cacheControl(CacheControl.noStore())
                .body(mapCourses.issue(gameService.user(authentication), lessonId, stage, exerciseId));
    }

    // Cập nhật hồ sơ trong game của người chơi.
    @PutMapping("/me/profile")
    public ResponseEntity<GameStateResponse> updateProfile(Authentication authentication,
                                                           @Valid @RequestBody UpdateGameProfileRequest profile) {
        return ResponseEntity.ok(gameService.profile(authentication, profile));
    }

    // Cấp đề thử thách Bubble Sort cho người chơi.
    @PostMapping("/me/bubble-challenges")
    public ResponseEntity<BubbleChallengeResponse> issueBubbleChallenge(Authentication authentication,
                                                                        @RequestParam(required = false) String assignmentId,
                                                                        @RequestParam(required = false) String difficulty,
                                                                        @RequestParam(defaultValue = "false") boolean adaptiveWarmup,
                                                                        @RequestParam(required = false) UUID clientRequestId) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(gameService.issueBubbleChallenge(authentication, assignmentId, difficulty, adaptiveWarmup, clientRequestId));
    }

    // Gửi kết quả hoàn thành bài học và lấy tiến độ mới.
    @PostMapping("/me/completions")
    public ResponseEntity<GameStateResponse> completeLesson(Authentication authentication,
                                                            @Valid @RequestBody CompleteLessonRequest completion) {
        return ResponseEntity.ok(classroomGames.write(authentication.getName(), completion.getAssignmentId(),
                completion.getLessonId(), completion.getClientAttemptId(), completion.getClientAttemptId(), null,
                () -> gameService.complete(authentication, completion)));
    }

    @GetMapping("/me/completions/{attemptId}")
    public AttemptResultResponse getAttemptResult(Authentication authentication, @PathVariable UUID attemptId) {
        return gameService.attemptResult(authentication, attemptId.toString());
    }

    @PostMapping("/me/bubble-next-actions/{attemptId}")
    public ResponseEntity<BubbleNextActionResponse> recordBubbleNextAction(Authentication authentication,
            @PathVariable java.util.UUID attemptId) {
        String user = gameService.user(authentication);
        bubbleNextActions.record(user, attemptId.toString());
        return ResponseEntity.ok(bubbleNextActions.latest(user));
    }

    // Validate once using the wire enum. MVC enum conversion can also accept Java names
    // such as EASY, which are not part of this API's case-sensitive contract.
    private static GameDifficulty parseDifficulty(String difficulty) {
        try {
            return GameDifficulty.fromValue(difficulty);
        } catch (IllegalArgumentException invalid) {
            throw ApplicationException.validationFailed("Dữ liệu yêu cầu không hợp lệ.");
        }
    }

    // Cấp đề thử thách tìm kiếm cho người chơi.
    @PostMapping("/me/search-challenges")
    public ResponseEntity<SearchChallengeResponse> issueSearchChallenge(Authentication authentication,
            @RequestParam String lessonId, @RequestParam(required = false) String assignmentId,
            @Parameter(schema = @Schema(implementation = GameDifficulty.class))
            @RequestParam(defaultValue = "hard") String difficulty,
            @RequestParam(required = false) String exerciseId,
            @RequestParam(defaultValue = "false") boolean acceptAssignedDifficulty,
            @RequestParam(required = false) UUID clientRequestId) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(searchChallenges.issue(authentication, lessonId, assignmentId, parseDifficulty(difficulty),
                        exerciseId, clientRequestId, acceptAssignedDifficulty));
    }

    @GetMapping("/me/next-play")
    public ResponseEntity<NextPlayService.Suggestion> nextPlay(Authentication authentication) {
        var suggestion = nextPlay.recommend(authentication);
        return suggestion == null ? ResponseEntity.noContent().build()
                : ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(suggestion);
    }

    // Cấp đề thử thách về cấu trúc dữ liệu tuyến tính.
    @PostMapping("/me/collection-challenges")
    public ResponseEntity<CollectionChallengeResponse> issueCollectionChallenge(Authentication authentication,
            @RequestParam String lessonId, @RequestParam(required = false) String assignmentId,
            @RequestParam(required = false) String difficulty, @RequestParam(defaultValue = "false") boolean positioning,
            @RequestParam(defaultValue = "false") boolean ordering,
            @RequestParam(defaultValue = "1") int collectionRulesVersion, @RequestParam(required = false) String exerciseId,
            @RequestParam(required = false) UUID clientRequestId) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(collectionChallenges.issue(authentication, lessonId, assignmentId, difficulty, positioning, ordering, collectionRulesVersion, exerciseId, clientRequestId));
    }

    // Cấp đề thử thách đồ thị cho người chơi.
    @PostMapping("/me/graph-challenges")
    public ResponseEntity<GraphChallengeService.IssuedGraphChallenge> issueGraphChallenge(Authentication authentication,
                                                                                          @RequestParam String lessonId, @RequestParam(required = false) String assignmentId,
                                                                                          @RequestParam String client, @RequestParam int level,
                                                                                          @RequestParam(defaultValue = "false") boolean randomInput,
                                                                                          @RequestParam(defaultValue = "false") boolean manualDiscovery,
                                                                                          @RequestParam(defaultValue = "false") boolean dfsStack,
                                                                                          @RequestParam(defaultValue = "1") int dfsStackVersion,
                                                                                          @RequestParam(defaultValue = "false") boolean dijkstraNumberLine,
                                                                                          @RequestParam(defaultValue = "true") boolean dijkstraTraceBack,
            @RequestParam(required = false) String exerciseId,
            @RequestParam(defaultValue = "false") boolean acceptAssignedDifficulty,
            @RequestParam(required = false) UUID clientRequestId) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(graphChallenges.issue(authentication, lessonId, assignmentId, client, level, randomInput,
                        manualDiscovery, dfsStack, dfsStackVersion, dijkstraNumberLine, dijkstraTraceBack,
                        exerciseId, clientRequestId, acceptAssignedDifficulty));
    }

    // Cấp đề thử thách sắp xếp cho người chơi.
    @PostMapping("/me/sort-challenges")
    public ResponseEntity<SortChallengeService.IssuedSortChallenge> issueSortChallenge(Authentication authentication,
            @RequestParam String lessonId, @RequestParam(required = false) String assignmentId,
            @Parameter(schema = @Schema(implementation = GameDifficulty.class))
            @RequestParam(defaultValue = "hard") String difficulty,
            @RequestParam(required = false) String exerciseId,
            @RequestParam(required = false) UUID clientRequestId) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(sortChallenges.issue(authentication, lessonId, assignmentId, parseDifficulty(difficulty), exerciseId, clientRequestId));
    }

    // Cấp đề thử thách tuyến đường trên danh sách liên kết.
    @PostMapping("/me/linked-route-challenges")
    public ResponseEntity<LinkedRouteChallengeService.IssuedLinkedRoute> issueLinkedRoute(Authentication authentication,
                                                                                          @RequestParam String lessonId, @RequestParam int stage, @RequestParam(required = false) String assignmentId,
                                                                                          @RequestParam(defaultValue = "false") boolean randomInput,
            @RequestParam(required = false) String exerciseId,
            @RequestParam(required = false) UUID clientRequestId) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(linkedRoutes.issue(authentication, lessonId, stage, assignmentId, randomInput, exerciseId, clientRequestId));
    }

    // Cấp đề thử thách duyệt cây cho người chơi.
    @PostMapping("/me/tree-traversal-challenges")
    public ResponseEntity<TreeTraversalChallengeService.IssuedTreeTraversal> issueTreeTraversal(Authentication authentication,
            @RequestParam String lessonId, @RequestParam String client, @RequestParam(required = false) String assignmentId,
            @RequestParam(defaultValue = "false") boolean includeNodes,
            @RequestParam(defaultValue = "false") boolean randomRules,
            @RequestParam(defaultValue = "false") boolean stageTimers,
            @RequestParam(defaultValue = "0") int treeActionVersion,
            @RequestParam(required = false) UUID clientRequestId) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(treeTraversals.issue(authentication, lessonId, client, assignmentId, includeNodes, randomRules,
                        stageTimers, treeActionVersion, clientRequestId));
    }

    // Cấp đề thử thách thao tác trên cây.
    @PostMapping("/me/tree-work-challenges")
    public ResponseEntity<TreeWorkChallengeService.IssuedTreeWork> issueTreeWork(Authentication authentication,
            @RequestParam String lessonId, @RequestParam(required = false) String assignmentId,
            @RequestParam(defaultValue = "false") boolean stageTimers,
            @RequestParam(required = false) UUID clientRequestId) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(treeWork.issue(authentication, lessonId, assignmentId, stageTimers, clientRequestId));
    }

    // Cấp đề thử thách ma trận cho người chơi.
    @PostMapping("/me/matrix-challenges")
    public ResponseEntity<MatrixChallengeService.IssuedMatrixChallenge> issueMatrixChallenge(
            Authentication authentication, @RequestParam String lessonId,
            @RequestParam(required = false) String assignmentId,
            @RequestParam(defaultValue = "false") boolean stageTimers,
            @RequestParam(required = false) UUID clientRequestId) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(matrixChallenges.issue(authentication, lessonId, assignmentId, stageTimers, clientRequestId));
    }

    // Lấy chương trình học hiển thị trong game.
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
