package edu.algoventure.service.impl;

import edu.algoventure.domain.game.SortOrder;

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
import edu.algoventure.service.OfficialLessonScores;
import edu.algoventure.dto.response.LeaderboardEntryResponse;
import edu.algoventure.dto.response.LeaderboardResponse;
import edu.algoventure.dto.response.LessonRuleResponse;
import edu.algoventure.domain.game.LessonPrerequisites;
import edu.algoventure.domain.game.LessonConfiguration;
import edu.algoventure.enums.AlgorithmStatus;
import edu.algoventure.enums.GameDifficulty;
import edu.algoventure.enums.UserRole;
import edu.algoventure.enums.UserStatus;
import edu.algoventure.exception.ApplicationException;
import edu.algoventure.exception.ResourceNotFoundException;
import edu.algoventure.model.GameChallenge;
import edu.algoventure.repository.AlgorithmRepository;
import edu.algoventure.repository.GameChallengeRepository;
import edu.algoventure.service.GameFeatures;
import edu.algoventure.repository.AccountRepository;
import edu.algoventure.repository.CompletionRecordRepository;
import edu.algoventure.service.AccountService;
import edu.algoventure.service.GameService;
import edu.algoventure.service.GameStateService;
import edu.algoventure.service.LearnerProfileService;
import edu.algoventure.service.LessonCompletionService;
import edu.algoventure.service.PortalService;

import java.security.SecureRandom;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import lombok.RequiredArgsConstructor;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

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
    private final OfficialLessonScores attemptScores;
    private final AchievementService achievements;

    private final AlgorithmRepository algorithms;
    private final AccountRepository accounts;
    private final CompletionRecordRepository lessonCompletions;
    private final GameChallengeRepository challenges;
    private final GameFeatures features;

    public String user(Authentication auth) {
        var account = users.byEmail(auth.getName());
        learnerProfiles.ensureProfile(account.id(), account.name());
        return account.id();
    }

    public GameStateResponse state(Authentication auth) {
        var result = stateWithAchievements(user(auth));
        return new GameStateResponse(result.getProfile(), result.getCompleted(), result.getLinkedLevels(),
                result.getLessonProgress(), lessonRules(), leaderboardEnabled(), result.getBubbleDifficulties(),
                result.getBubbleNextAction(), result.getSelectionStarted(), result.getGuestBubbleTrialId(), null, result.getAchievements(), null);
    }

    @Override
    @Transactional(readOnly = true)
    public List<LessonRuleResponse> lessonRules() {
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
    public void requireAssignmentLessonAccess(Authentication auth, String assignmentId, String lessonId) {
        s.learnerAssignment(users.byEmail(auth.getName()).id(), assignmentId, lessonId);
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
                                                         boolean adaptiveWarmup) {
        String uid = user(auth);
        if (adaptiveWarmup && (assignmentId != null || requestedDifficulty == null))
            throw ApplicationException.validationFailed("Minigame khởi động AI cần độ khó và chỉ dùng cho lượt chơi cá nhân.");
        var algorithm = algorithms.findByIdAndStatus("bubble", AlgorithmStatus.PUBLISHED)
                .orElseThrow(ResourceNotFoundException::new);
        var configuration = LessonConfiguration.from(s.decode(algorithm.getConfig(), JsonNode.class));
        var pool = new ArrayList<>(IntStream.rangeClosed(1, 19).boxed().toList());
        Collections.shuffle(pool, challengeRandom);
        GameDifficulty difficulty = GameDifficulty.HARD;
        if (requestedDifficulty != null) {
            if (assignmentId != null || !Set.of("easy", "medium", "hard").contains(requestedDifficulty))
                throw ApplicationException.validationFailed("Độ khó Bubble Sort không hợp lệ.");
            difficulty = GameDifficulty.fromValue(requestedDifficulty);
        }
        List<Integer> input = new ArrayList<>(pool.subList(0, bubbleSize(difficulty)));
        Map<?, ?> custom = null;
        if (assignmentId != null) {
            var assignment = s.learnerAssignment(uid, assignmentId, "bubble");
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
        int timeLimitSeconds = custom != null && custom.get("timeLimitSeconds") instanceof Number seconds
                ? seconds.intValue() : configuration.timeLimitFor(difficulty.value());
        String sortOrder = adaptiveWarmup ? "ascending" : SortOrder.resolve(configuration.sortOrder(), custom);
        int inversions = 0;
        for (int i = 0; i < input.size(); i++)
            for (int j = i + 1; j < input.size(); j++)
                if ("descending".equals(sortOrder) ? input.get(i) < input.get(j) : input.get(i) > input.get(j)) inversions++;
        if (custom == null && (difficulty == GameDifficulty.HARD ? inversions < 8 : inversions == 0))
            Collections.reverse(input);
        String id = s.id();
        challenges.save(new GameChallenge(id, uid, "bubble", assignmentId, difficulty.value(), s.encode(Map.of("input", input, "sortOrder", sortOrder)), timeLimitSeconds));
        return new BubbleChallengeResponse(id, input, assignmentId == null && requestedDifficulty == null ? null : difficulty.value(),
                assignmentId == null && timeLimitSeconds == LessonConfiguration.DEFAULT_TIME_SECONDS
                        ? null : timeLimitSeconds, sortOrder);
    }

    static int bubbleSize(GameDifficulty difficulty) {
        return switch (difficulty) { case EASY -> 5; case MEDIUM -> 7; case HARD -> 8; };
    }

    @Override
    public GameStateResponse complete(Authentication auth, CompleteLessonRequest request) {
        String userId = user(auth);
        var score = lessonCompletion.complete(userId, request);
        return gameState.state(userId).withAchievements(achievements.forPlayer(userId)).withAttemptScore(score)
                .withNewAchievements(achievements.forAttempt(userId, request.getClientAttemptId().toString()));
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
                attemptScores.find(userId, attemptId).orElse(null), achievements.forAttempt(userId, attemptId));
    }

    @Transactional(readOnly = true)
    public CurriculumResponse curriculum() {
        var lessons = algorithms.findCurrent(AlgorithmStatus.RETIRED).stream()
                .map(algorithm -> new CurriculumLessonResponse(algorithm.getId(), algorithm.getName(),
                        algorithm.getStatus(), algorithm.getDifficulty().value(), s.decode(algorithm.getConfig()))).toList();
        return new CurriculumResponse(s.catalog().topics(), lessons, features.list());
    }

    public LeaderboardResponse leaderboard(Authentication auth, String period) {
        if (!leaderboardEnabled()) throw new ResourceNotFoundException();
        if (!Set.of("weekly", "all-time").contains(period))
            throw ApplicationException.validationFailed("Thời gian xếp hạng không hợp lệ.");
        String uid = user(auth);
        Instant since = period.equals("weekly") ? LocalDate.now(ZoneId.of("Asia/Ho_Chi_Minh")).with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY)).atStartOfDay(ZoneId.of("Asia/Ho_Chi_Minh")).toInstant() : Instant.EPOCH;
        var active = accounts.findActiveGameProfiles(UserRole.LEARNER.code(), UserStatus.ACTIVE.code());
        var userIds = active.stream().map(profile -> profile.getUserId()).toList();
        var scores = lessonCompletions.findLeaderboardCompletions(userIds).stream()
                .filter(completion -> !completion.getCompletedAt().isBefore(since))
                .collect(Collectors.groupingBy(CompletionRecordRepository.LeaderboardCompletion::getUserId, Collectors.counting()));
        var ordered = active.stream()
                .sorted(Comparator.<AccountRepository.GameProfile>comparingLong(profile -> scores.getOrDefault(profile.getUserId(), 0L))
                        .reversed().thenComparing(AccountRepository.GameProfile::getUserId)).toList();
        var entries = IntStream.range(0, ordered.size()).mapToObj(index -> {
            var profile = ordered.get(index);
            String id = profile.getUserId();
            return new LeaderboardEntryResponse(id, profile.getDisplayName(), profile.getAvatar(), profile.getAvatarImage(),
                    "#a6e6d1", 0, uid.equals(id), scores.getOrDefault(id, 0L) * 100, index + 1);
        }).toList();
        var player = entries.stream().filter(LeaderboardEntryResponse::isPlayer).findFirst().orElse(null);
        return new LeaderboardResponse(entries.stream().limit(100).toList(), player, period);
    }

    private boolean leaderboardEnabled() {
        return features.enabled("leaderboard");
    }
}
