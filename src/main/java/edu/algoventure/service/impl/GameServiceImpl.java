package edu.algoventure.service.impl;

import edu.algoventure.domain.game.SortOrder;
import edu.algoventure.leaderboard.LeaderboardService;
import edu.algoventure.cache.VersionedCache;
import org.springframework.transaction.annotation.Propagation;

import com.fasterxml.jackson.databind.JsonNode;
import edu.algoventure.dto.request.CompleteLessonRequest;
import edu.algoventure.dto.request.UpdateGameProfileRequest;
import edu.algoventure.dto.response.BubbleChallengeResponse;
import edu.algoventure.dto.response.CurriculumLessonResponse;
import edu.algoventure.dto.response.CurriculumResponse;
import edu.algoventure.dto.response.GameStateResponse;
import edu.algoventure.dto.response.AttemptResultResponse;
import edu.algoventure.model.AcceptedAttemptId;
import edu.algoventure.repository.AcceptedAttemptRepository;
import edu.algoventure.service.AchievementService;
import edu.algoventure.dto.response.LeaderboardResponse;
import edu.algoventure.dto.response.LessonRuleResponse;
import edu.algoventure.domain.game.LessonPrerequisites;
import edu.algoventure.domain.game.LessonConfiguration;
import edu.algoventure.enums.AlgorithmStatus;
import edu.algoventure.enums.GameDifficulty;
import edu.algoventure.exception.ApplicationException;
import edu.algoventure.exception.ResourceNotFoundException;
import edu.algoventure.model.GameChallenge;
import edu.algoventure.model.LearningAttemptId;
import edu.algoventure.repository.LearningAttemptRepository;
import edu.algoventure.repository.AlgorithmRepository;
import edu.algoventure.repository.GameChallengeRepository;
import edu.algoventure.service.GameFeatures;
import edu.algoventure.repository.AccountRepository;
import edu.algoventure.service.AccountService;
import edu.algoventure.service.GameService;
import edu.algoventure.service.GameStateService;
import edu.algoventure.service.LearnerProfileService;
import edu.algoventure.service.LessonCompletionService;
import edu.algoventure.service.PortalService;

import java.security.SecureRandom;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import java.util.stream.IntStream;

import lombok.RequiredArgsConstructor;
import org.springframework.security.core.Authentication;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

@Service
@Transactional
@RequiredArgsConstructor
public class GameServiceImpl implements GameService {

    private static final Random challengeRandom = new SecureRandom();

    private final PortalService s;

    private final AccountService users;

    private final LearnerProfileService learnerProfiles;
    private final LessonCompletionService lessonCompletion;
    private final GameStateService gameState;
    private final AcceptedAttemptRepository acceptedAttempts;
    private final AchievementService achievements;

    private final AlgorithmRepository algorithms;
    private final AccountRepository accounts;
    private final GameChallengeRepository challenges;
    private final LearningAttemptRepository learningAttempts;
    private final GameFeatures features;
    private final MapDifficultyAccess difficultyAccess;
    private final LeaderboardService leaderboards;
    private final VersionedCache cache;
    // One immutable public catalog, never player data. V49 increments its revision on any algorithm edit.
    private record RuleSnapshot(long revision, List<LessonRuleResponse> rules) {}
    private volatile RuleSnapshot snapshot;

    public String user(Authentication auth) {
        var account = users.byEmail(auth.getName());
        learnerProfiles.ensureProfile(account.id(), account.name());
        return account.id();
    }
    @Override
    public GameStateResponse state(Authentication auth) {
        var reader = accounts.lockInitializedGameReader(auth.getName().toLowerCase(Locale.ROOT)).orElse(null);
        var uid = reader == null ? user(auth) : reader.getId();
        var result = stateWithAchievements(uid);
        return new GameStateResponse(result.getProfile(), result.getCompleted(), result.getLinkedLevels(),
                result.getLessonProgress(), stateRules(reader == null ? algorithms.currentRevision() : reader.getRulesRevision()),
                reader == null ? leaderboardEnabled() : reader.isLeaderboard(), result.getBubbleDifficulties(),
                result.getBubbleNextAction(), result.getSelectionStarted(), result.getGuestBubbleTrialId(), null,
                result.getAchievements(), null, result.getMixedDifficulties(), result.getMapCourseStages(),
                result.getMapEasyPassedLessonIds(), result.getMapPassedDifficulties(), result.getMapBestStars(), result.getUnlockedLessonIds(),
                result.getUnlockedTopicIds(), null, null);
    }

    @EventListener(ApplicationReadyEvent.class)
    @Transactional(readOnly = true)
    public void prepareStateRules() {
        // SeedData has finished. Read public data only, before the first class joins the game.
        stateRules(algorithms.currentRevision());
    }

    private List<LessonRuleResponse> stateRules(Long revision) {
        if (revision == null || !TransactionSynchronizationManager.isSynchronizationActive()) return loadRules();
        var current = snapshot;
        if (current != null && current.revision() == revision) return current.rules();
        // State reads can award badges and join write transactions. Never publish a rolled-back
        // catalog edit, or a newer catalog under the revision sampled before a concurrent edit.
        var rules = loadRules();
        if (revision == algorithms.currentRevision()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override public void afterCommit() { snapshot = new RuleSnapshot(revision, rules); }
            });
        }
        return rules;
    }

    @Override
    @Transactional(readOnly = true)
    public List<LessonRuleResponse> lessonRules() {
        return cache.list("algorithms", "lesson-rules", LessonRuleResponse.class, this::loadRules);
    }

    private List<LessonRuleResponse> loadRules() {
        return algorithms.findCurrent(AlgorithmStatus.RETIRED).stream().map(algorithm -> {
            var required = new LinkedHashSet<>(LessonPrerequisites.requiredBefore(algorithm.getId()));
            var config = LessonConfiguration.from(s.decode(algorithm.getConfig(), JsonNode.class));
            required.addAll(config.prerequisites());
            return new LessonRuleResponse(algorithm.getId(), algorithm.getStatus() == AlgorithmStatus.PUBLISHED,
                    List.copyOf(required), algorithm.getName(), algorithm.getDifficulty().value(),
                    config.timeLimit(), config.timeLimitsByDifficulty(), config.starThresholds(), config.hintsAllowed(),
                    SortOrder.supports(algorithm.getId()) ? config.sortOrder() : null);
        }).toList();
    }

    @Override
    public void requireAssignmentLessonAccess(Authentication auth, String assignmentId, String lessonId, Integer stage, boolean starting) {
        String userId = users.idByEmail(auth.getName());
        if (stage != null && (stage < 1 || stage > 3 || stage != 1 && !lessonId.startsWith("linked-")))
            throw ApplicationException.validationFailed("Chặng của bài giao không hợp lệ.");
        if (starting) s.learnerAssignmentForAttempt(userId, assignmentId, lessonId, stage == null ? 1 : stage);
        else s.learnerAssignment(userId, assignmentId, lessonId);
        if (algorithms.findByIdAndStatus(lessonId, AlgorithmStatus.PUBLISHED).isEmpty())
            throw new ResourceNotFoundException();
    }

    public GameStateResponse profile(Authentication auth, UpdateGameProfileRequest v) {
        String uid = user(auth);
        if (accounts.updateGameProfile(uid, v.getName().trim(), v.getAvatar().value(), v.getAvatarImage()) != 1)
            throw new ResourceNotFoundException();
        return gameState.state(uid);
    }


    public BubbleChallengeResponse issueBubbleChallenge(Authentication auth, String assignmentId, String requestedDifficulty,
                                                        boolean adaptiveWarmup, UUID clientRequestId) {
        String uid = user(auth);
        if (adaptiveWarmup && (assignmentId != null || requestedDifficulty == null))
            throw ApplicationException.validationFailed("Minigame khởi động AI cần độ khó và chỉ dùng cho lượt chơi cá nhân.");
        var algorithm = algorithms.findByIdAndStatus("bubble", AlgorithmStatus.PUBLISHED)
                .orElseThrow(ResourceNotFoundException::new);
        if (clientRequestId != null && (assignmentId == null || requestedDifficulty != null))
            throw ApplicationException.validationFailed("Mã yêu cầu này chỉ dùng để nhận đề Bubble của lớp.");
        // user(auth) holds the account lock through commit, including concurrent retries and log uploads.
        String id = clientRequestId == null ? s.id() : UUID.nameUUIDFromBytes(
                ("assigned-bubble:" + uid + ":" + clientRequestId).getBytes(StandardCharsets.UTF_8)).toString();
        if (clientRequestId != null) {
            var previous = challenges.findById(id);
            if (previous.isPresent()) {
                var challenge = previous.get();
                var assignment = s.learnerAssignment(uid, assignmentId, "bubble");
                if (!assignmentId.equals(challenge.getAssignmentId()) || !uid.equals(challenge.getUserId())
                        || !"bubble".equals(challenge.getLessonId()))
                    throw ApplicationException.resourceConflict("Mã yêu cầu đã dùng cho đề khác.");
                s.requireAssignmentAttemptUncompleted(assignment, uid, "bubble", 1);
                var now = Instant.now();
                if (!challenge.acceptsSubmissionAt(now) || learningAttempts.existsById(new LearningAttemptId(uid, id)))
                    throw ApplicationException.resourceConflict("Lượt chơi đã bắt đầu hoặc đã hết thời gian.");
                var deck = s.decode(challenge.getInputJson(), JsonNode.class);
                return new BubbleChallengeResponse(id, SortOrder.values(deck), challenge.getDifficulty(), challenge.getTimeLimitSeconds(),
                        SortOrder.issued(deck), Duration.between(challenge.getIssuedAt(), now).toMillis());
            }
        }
        var configuration = LessonConfiguration.from(s.decode(algorithm.getConfig(), JsonNode.class));
        var pool = new ArrayList<>(IntStream.rangeClosed(1, 19).boxed().toList());
        Collections.shuffle(pool, challengeRandom);
        GameDifficulty difficulty = GameDifficulty.HARD;
        if (requestedDifficulty != null) {
            if (assignmentId != null || !Set.of("easy", "medium", "hard").contains(requestedDifficulty))
                throw ApplicationException.validationFailed("Độ khó Bubble Sort không hợp lệ.");
            difficulty = GameDifficulty.fromValue(requestedDifficulty);
        }
        if (assignmentId == null) difficultyAccess.require(uid, algorithm, difficulty);
        List<Integer> input = new ArrayList<>(pool.subList(0, bubbleSize(difficulty)));
        Map<?, ?> custom = null;
        if (assignmentId != null) {
            var assignment = s.learnerAssignmentForAttempt(uid, assignmentId, "bubble", 1);
            custom = assignment.getLessonConfigs().get("bubble");
            if (custom != null) {
                if (custom.get("input") instanceof List<?> values)
                    input = values.stream().map(n -> ((Number) n).intValue()).toList();
                if (custom.get("difficulty") instanceof String value) difficulty = GameDifficulty.fromValue(value);
                else difficulty = GameDifficulty.EASY;
                if (custom.get("input") == null)
                    input = new ArrayList<>(pool.subList(0, bubbleSize(difficulty)));
            }
        }
        int timeLimitSeconds = LessonConfiguration.assignmentTimeLimit(custom)
                .orElse(configuration.timeLimitFor(difficulty.value()));
        String sortOrder = adaptiveWarmup ? "ascending" : SortOrder.resolve(configuration.sortOrder(), custom);
        int inversions = 0;
        for (int i = 0; i < input.size(); i++)
            for (int j = i + 1; j < input.size(); j++)
                if ("descending".equals(sortOrder) ? input.get(i) < input.get(j) : input.get(i) > input.get(j)) inversions++;
        if (custom == null && (difficulty == GameDifficulty.HARD ? inversions < 8 : inversions == 0))
            Collections.reverse(input);
        if (custom == null || custom.get("input") == null)
            input = SortOrder.ensureUnsortedGeneratedInput(input, sortOrder);
        challenges.save(new GameChallenge(id, uid, "bubble", assignmentId, difficulty.value(), s.encode(Map.of("input", input, "sortOrder", sortOrder)), timeLimitSeconds));
        return new BubbleChallengeResponse(id, input, assignmentId == null && requestedDifficulty == null ? null : difficulty.value(),
                assignmentId == null && timeLimitSeconds == LessonConfiguration.DEFAULT_TIME_SECONDS
                        ? null : timeLimitSeconds, sortOrder, null);
    }

    static int bubbleSize(GameDifficulty difficulty) {
        return switch (difficulty) { case EASY -> 5; case MEDIUM -> 7; case HARD -> 8; };
    }

    @Override
    public GameStateResponse complete(Authentication auth, CompleteLessonRequest request) {
        var submission = lessonCompletion.completeForPlayer(auth.getName(), request);
        String userId = submission.userId();
        var result = submission.result();
        String attemptId = request.getClientAttemptId().toString();
        var state = gameState.state(userId, request.getAssignmentId() == null ? attemptId : null, request.getLessonId());
        if (result.checkAchievements()) achievements.award(userId, state, attemptId);
        var awards = achievements.forCompletion(userId, attemptId);
        return state.withAttemptScore(result.score()).withAchievements(awards.all())
                .withNewAchievements(awards.forAttempt());
    }

    private GameStateResponse stateWithAchievements(String userId) {
        var state = gameState.state(userId);
        achievements.award(userId, state, null);
        return state.withAchievements(achievements.forPlayer(userId));
    }

    @Override
    public AttemptResultResponse attemptResult(Authentication auth, String attemptId) {
        String userId = user(auth);
        var receipt = acceptedAttempts.findById(new AcceptedAttemptId(userId, attemptId))
                .filter(row -> row.isReceiptRecorded()).orElseThrow(ResourceNotFoundException::new);
        return new AttemptResultResponse(attemptId, receipt.getLessonId(), "CONFIRMED",
                receipt.attemptScore(), achievements.forAttempt(userId, attemptId));
    }

    @Transactional(readOnly = true)
    public CurriculumResponse curriculum() {
        var lessons = cache.list("algorithms","curriculum-lessons",CurriculumLessonResponse.class, () -> algorithms.findCurrent(AlgorithmStatus.RETIRED).stream()
                .map(algorithm -> new CurriculumLessonResponse(algorithm.getId(), algorithm.getName(),
                        algorithm.getStatus(), algorithm.getDifficulty().value(), s.decode(algorithm.getConfig()))).toList());
        return new CurriculumResponse(s.catalog().topics(), lessons, features.list());
    }

    @Transactional(propagation = Propagation.SUPPORTS)
    public LeaderboardResponse leaderboard(Authentication auth, String period) {
        if (!leaderboardEnabled()) throw new ResourceNotFoundException();
        if (!Set.of("weekly", "all-time").contains(period))
            throw ApplicationException.validationFailed("Thời gian xếp hạng không hợp lệ.");
        var account = users.byEmail(auth.getName());
        // Avoid the initialization lock only for this read path; gameplay retains its existing locks.
        if (!accounts.existsByIdAndGameIdIsNotNull(account.id()))
            learnerProfiles.ensureProfile(account.id(), account.name());
        return leaderboards.get(account.id(), period);
    }

    private boolean leaderboardEnabled() {
        return features.enabled("leaderboard");
    }
}
