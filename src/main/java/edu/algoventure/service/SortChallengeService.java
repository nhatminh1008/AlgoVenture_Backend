package edu.algoventure.service;

import edu.algoventure.service.impl.MapDifficultyAccess;

import edu.algoventure.domain.game.SortOrder;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.JsonNode;
import edu.algoventure.service.impl.MapExerciseCatalog;
import edu.algoventure.domain.game.LessonConfiguration;
import edu.algoventure.domain.game.SortTrace;
import edu.algoventure.dto.request.CompleteLessonRequest;
import edu.algoventure.dto.response.InsertionScoringVersion;
import edu.algoventure.enums.AlgorithmStatus;
import edu.algoventure.enums.GameDifficulty;
import edu.algoventure.exception.ApplicationException;
import edu.algoventure.exception.ResourceNotFoundException;
import edu.algoventure.model.GameChallenge;
import edu.algoventure.repository.AlgorithmRepository;
import edu.algoventure.repository.GameChallengeRepository;

import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import java.util.stream.IntStream;

import lombok.RequiredArgsConstructor;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class SortChallengeService {
    private static final SecureRandom RANDOM = new SecureRandom();
    private final AccountService accounts;
    private final ChallengeIssuance issuance;
    private final MapDifficultyAccess difficultyAccess;
    private final PortalService portal;
    private final AlgorithmRepository algorithms;
    private final GameChallengeRepository challenges;
    private final MapExerciseCatalog mapExercises;
    private final InsertionScoringConfigurations scoring;

    public record IssuedSortChallenge(String clientAttemptId, List<Integer> input, String difficulty,
                                      int timeLimitSeconds, @JsonInclude(JsonInclude.Include.NON_NULL)
                                      InsertionScoringVersion.Snapshot scoring, String sortOrder,
                                      @JsonInclude(JsonInclude.Include.NON_NULL) Long elapsedSinceIssueMs) {
    }

    public record SortDeck(List<Integer> input, @JsonInclude(JsonInclude.Include.NON_NULL)
                           InsertionScoringVersion.Snapshot scoring, String sortOrder) {
    }

    @Transactional
    public IssuedSortChallenge issue(Authentication auth, String lessonId, String assignmentId, GameDifficulty requestedDifficulty) {
        return issue(auth, lessonId, assignmentId, requestedDifficulty, null, null);
    }

    @Transactional
    public IssuedSortChallenge issue(Authentication auth, String lessonId, String assignmentId, GameDifficulty requestedDifficulty,
                                     String exerciseId, UUID clientRequestId) {
        if (!SortTrace.supports(lessonId)) throw new ResourceNotFoundException();
        String userId = accounts.idByEmail(auth.getName());
        // Delivery locks the classroom before the algorithm. Take these locks in the same order.
        var request = issuance.open(userId, lessonId, assignmentId, 1, exerciseId, clientRequestId);
        boolean insertion = InsertionScoringConfigurations.LESSON.equals(lessonId);
        // Share the algorithm lock with admin updates so time and scoring represent one committed configuration.
        var algorithm = (insertion
                ? algorithms.lockById(lessonId).filter(row -> row.getStatus() == AlgorithmStatus.PUBLISHED)
                : algorithms.findByIdAndStatus(lessonId, AlgorithmStatus.PUBLISHED))
                .orElseThrow(ResourceNotFoundException::new);
        var config = request.config();
        String id = request.id();
        var previous = request.previous();
        if (previous != null) {
            var deck = portal.decode(previous.getInputJson(), SortDeck.class);
            return new IssuedSortChallenge(id, deck.input(), previous.getDifficulty(), previous.getTimeLimitSeconds(),
                    deck.scoring(), deck.sortOrder(), request.elapsedSinceIssueMs());
        }
        GameDifficulty difficulty = assignmentId == null ? requestedDifficulty
                : request.difficultyOr(config == null ? GameDifficulty.HARD : GameDifficulty.EASY);
        if (assignmentId == null) difficultyAccess.require(userId, algorithm, difficulty);
        var lessonConfig = LessonConfiguration.from(portal.decode(algorithm.getConfig(), JsonNode.class));
        int limit = LessonConfiguration.assignmentTimeLimit(config).orElse(lessonConfig.timeLimitFor(difficulty.value()));
        var selected = exerciseId == null ? null :
                mapExercises.require(userId, lessonId, difficulty.ordinal(), assignmentId, exerciseId, lessonConfig);
        List<Integer> input = selected != null ? SortOrder.values(selected) : config != null && config.get("input") instanceof List<?> values
                ? values.stream().map(value -> ((Number) value).intValue()).toList() : createInput(lessonId, difficulty);
        String sortOrder = selected != null ? SortOrder.issued(selected) : SortOrder.resolve(lessonConfig.sortOrder(), config);
        var version = insertion ? scoring.forIssue(List.of(100, 200, 300)) : null;
        challenges.saveAndFlush(new GameChallenge(id, userId, lessonId, assignmentId, difficulty.value(),
                portal.encode(new SortDeck(input, version, sortOrder)), limit, exerciseId));
        return new IssuedSortChallenge(id, input, difficulty.value(), limit, version, sortOrder, null);
    }

    public GameDifficulty verify(String userId, CompleteLessonRequest request) {
        var challenge = challenges.findIssued(request.getClientAttemptId().toString(), userId,
                        request.getLessonId(), request.getAssignmentId())
                .orElseThrow(() -> ApplicationException.validationFailed("Lượt sắp xếp không khớp đề máy chủ đã cấp."));
        var deck = portal.decode(challenge.getInputJson(), SortDeck.class);
        if (!SortTrace.verifies(challenge.getLessonId(), deck.input(), request.getActions(), deck.sortOrder())) {
            throw ApplicationException.validationFailed("Chuỗi thao tác chưa hoàn thành bài sắp xếp.");
        }
        return GameDifficulty.fromValue(challenge.getDifficulty());
    }

    static List<Integer> createInput(String lessonId, GameDifficulty difficulty) {
        int count = switch (difficulty) {
            case EASY -> "merge".equals(lessonId) ? 7 : 5;
            case MEDIUM -> "merge".equals(lessonId) ? 8 : "insertion".equals(lessonId) ? 6 : 7;
            case HARD -> "merge".equals(lessonId) ? 10 : 8;
        };
        var pool = new ArrayList<>(IntStream.rangeClosed(1, 19).boxed().toList());
        Collections.shuffle(pool, RANDOM);
        var input = pool.subList(0, count);
        var ascending = input.stream().sorted().toList();
        if (input.equals(ascending) || input.equals(ascending.reversed())) Collections.swap(input, 0, 1);
        return List.copyOf(input);
    }
}
