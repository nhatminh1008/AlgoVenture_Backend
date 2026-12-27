package edu.algoventure.service;

import edu.algoventure.service.impl.MapDifficultyAccess;

import com.fasterxml.jackson.databind.JsonNode;
import edu.algoventure.service.impl.MapExerciseCatalog;
import edu.algoventure.domain.game.LessonConfiguration;
import edu.algoventure.domain.game.SearchTrace;
import edu.algoventure.dto.request.CompleteLessonRequest;
import edu.algoventure.dto.response.SearchChallengeResponse;
import edu.algoventure.enums.AlgorithmStatus;
import edu.algoventure.enums.GameDifficulty;
import edu.algoventure.exception.ApplicationException;
import edu.algoventure.exception.ResourceNotFoundException;
import edu.algoventure.model.GameChallenge;
import edu.algoventure.repository.AlgorithmRepository;
import edu.algoventure.repository.GameChallengeRepository;
import jakarta.persistence.EntityManager;

import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import java.util.stream.IntStream;

import lombok.RequiredArgsConstructor;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class SearchChallengeService {
    private static final SecureRandom RANDOM = new SecureRandom();
    private final AccountService accounts;
    private final MapDifficultyAccess difficultyAccess;
    private final PortalService portal;
    private final AlgorithmRepository algorithms;
    private final GameChallengeRepository challenges;
    private final ChallengeIssuance issuance;
    private final MapExerciseCatalog mapExercises;
    private final EntityManager entityManager;

    public boolean supports(String lessonId) {
        return "linear".equals(lessonId) || "binary".equals(lessonId);
    }

    @Transactional
    public SearchChallengeResponse issue(Authentication auth, String lessonId, String assignmentId, GameDifficulty requestedDifficulty,
                                         String exerciseId, UUID clientRequestId, boolean acceptAssignedDifficulty) {
        if (!supports(lessonId)) throw new ResourceNotFoundException();
        var algorithm = algorithms.findByIdAndStatus(lessonId, AlgorithmStatus.PUBLISHED)
                .orElseThrow(ResourceNotFoundException::new);
        String userId = issuingUser(auth);
        var request = issuance.open(userId, lessonId, assignmentId, 1, exerciseId, clientRequestId);
        GameDifficulty difficulty = assignmentId == null ? requestedDifficulty
                : request.difficultyForClient(lessonId, requestedDifficulty, acceptAssignedDifficulty);
        String id = request.id();
        var previous = request.previous();
        if (previous != null) {
            var deck = portal.decode(previous.getInputJson(), SearchDeck.class);
            return new SearchChallengeResponse(id, deck.values(), deck.target(), previous.getTimeLimitSeconds(),
                    previous.getDifficulty(), request.elapsedSinceIssueMs());
        }
        if (assignmentId == null) difficultyAccess.require(userId, algorithm, difficulty);
        var lessonConfig = LessonConfiguration.from(portal.decode(algorithm.getConfig(), JsonNode.class));
        var selected = exerciseId == null ? null :
                mapExercises.require(userId, lessonId, difficulty.ordinal(), assignmentId, exerciseId, lessonConfig);
        SearchDeck deck = selected != null ? portal.decode(selected.toString(), SearchDeck.class)
                : "linear".equals(lessonId) ? linearDeck(difficulty) : binaryDeck(difficulty);
        int limit = LessonConfiguration.assignmentTimeLimit(request.config())
                .orElse(lessonConfig.timeLimitFor(difficulty.value()));
        // New decks use persist so the map path needs no extra lookup.
        entityManager.persist(new GameChallenge(id, userId, lessonId, assignmentId, difficulty.value(), portal.encode(deck), limit, exerciseId));
        return new SearchChallengeResponse(id, deck.values(), deck.target(), limit, difficulty.value(), null);
    }

    private String issuingUser(Authentication auth) {
        // ClassroomSecurity already matched the signed user ID, subject, role and auth version to the live account.
        if (auth instanceof JwtAuthenticationToken jwt && jwt.isAuthenticated()) {
            String userId = jwt.getToken().getClaimAsString("userId");
            if (userId == null || userId.isBlank()) throw new ResourceNotFoundException();
            return userId;
        }
        return accounts.idByEmail(auth.getName());
    }

    public GameDifficulty verify(String userId, CompleteLessonRequest request) {
        var challenge = challenges.findIssued(request.getClientAttemptId().toString(), userId,
                        request.getLessonId(), request.getAssignmentId())
                .orElseThrow(() -> ApplicationException.validationFailed("Lượt tìm kiếm không khớp đề máy chủ đã cấp."));
        var actions = request.getActions();
        if (actions == null || actions.isEmpty()) {
            throw ApplicationException.validationFailed("Thiếu thao tác xác minh kết quả tìm kiếm.");
        }
        var deck = portal.decode(challenge.getInputJson(), SearchDeck.class);
        boolean won = "linear".equals(challenge.getLessonId())
                ? SearchTrace.verifiesLinear(deck.values(), deck.target(), actions)
                : SearchTrace.verifiesBinary(deck.values(), deck.target(), actions);
        if (!won) throw ApplicationException.validationFailed("Chuỗi thao tác chưa hoàn thành bài tìm kiếm.");
        return GameDifficulty.fromValue(challenge.getDifficulty());
    }

    private SearchDeck linearDeck(GameDifficulty difficulty) {
        int count = switch (difficulty) {
            case EASY -> 5;
            case MEDIUM -> 8;
            case HARD -> 10;
        };
        int target = RANDOM.nextInt(1, 20);
        var values = new ArrayList<Integer>(count);
        for (int index = 0; index < count; index++) {
            int value = RANDOM.nextInt(1, 19);
            values.add(value < target ? value : value + 1);
        }
        values.set(RANDOM.nextInt(difficulty == GameDifficulty.HARD ? 5 : 0, count), target);
        return new SearchDeck(values, target);
    }

    private SearchDeck binaryDeck(GameDifficulty difficulty) {
        int count = switch (difficulty) {
            case EASY -> 7;
            case MEDIUM -> 9;
            case HARD -> 11;
        };
        var pool = new ArrayList<>(IntStream.rangeClosed(1, 19).boxed().toList());
        Collections.shuffle(pool, RANDOM);
        var values = pool.stream().limit(count).sorted().toList();
        var eligible = IntStream.range(0, values.size())
                .filter(index -> SearchTrace.minimumComparisons(index, 0, values.size() - 1) >= 3).toArray();
        return new SearchDeck(values, values.get(eligible[RANDOM.nextInt(eligible.length)]));
    }

    public record SearchDeck(List<Integer> values, int target) {
    }
}
