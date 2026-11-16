package edu.algoventure.service;

import com.fasterxml.jackson.databind.JsonNode;
import edu.algoventure.domain.game.LessonConfiguration;
import edu.algoventure.domain.game.SortTrace;
import edu.algoventure.dto.request.CompleteLessonRequest;
import edu.algoventure.enums.AlgorithmStatus;
import edu.algoventure.enums.GameDifficulty;
import edu.algoventure.exception.ApplicationException;
import edu.algoventure.exception.ResourceNotFoundException;
import edu.algoventure.model.GameChallenge;
import edu.algoventure.repository.AlgorithmRepository;
import edu.algoventure.repository.GameChallengeRepository;

import java.security.SecureRandom;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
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
    private final PortalService portal;
    private final AlgorithmRepository algorithms;
    private final GameChallengeRepository challenges;

    public record IssuedSortChallenge(String clientAttemptId, List<Integer> input, String difficulty,
                                      int timeLimitSeconds) {
    }

    public record SortDeck(List<Integer> input) {
    }

    @Transactional
    public IssuedSortChallenge issue(Authentication auth, String lessonId, String assignmentId) {
        if (!SortTrace.supports(lessonId)) throw new ResourceNotFoundException();
        var algorithm = algorithms.findByIdAndStatus(lessonId, AlgorithmStatus.PUBLISHED)
                .orElseThrow(ResourceNotFoundException::new);
        String userId = accounts.byEmail(auth.getName()).id();
        var config = assignmentId == null ? null : portal.learnerAssignment(userId, assignmentId, lessonId)
                .getLessonConfigs().get(lessonId);
        GameDifficulty difficulty = config == null ? GameDifficulty.HARD
                : GameDifficulty.fromValue(Objects.toString(config.get("difficulty"), "easy"));
        int limit = config != null && config.get("timeLimitSeconds") instanceof Number time ? time.intValue()
                : LessonConfiguration.from(portal.decode(algorithm.getConfig(), JsonNode.class)).timeLimit();
        List<Integer> input = config != null && config.get("input") instanceof List<?> values
                ? values.stream().map(value -> ((Number) value).intValue()).toList() : createInput(lessonId, difficulty);
        String id = portal.id();
        challenges.saveAndFlush(new GameChallenge(id, userId, lessonId, assignmentId, difficulty.value(),
                portal.encode(new SortDeck(input)), limit));
        return new IssuedSortChallenge(id, input, difficulty.value(), limit);
    }

    public void verify(String userId, CompleteLessonRequest request, Instant submittedAt) {
        var challenge = challenges.findById(request.getClientAttemptId().toString())
                .filter(row -> userId.equals(row.getUserId()) && request.getLessonId().equals(row.getLessonId())
                        && Objects.equals(request.getAssignmentId(), row.getAssignmentId()))
                .orElseThrow(() -> ApplicationException.validationFailed("Lượt sắp xếp không khớp đề máy chủ đã cấp."));
        if (!challenge.acceptsSubmissionAt(submittedAt))
            throw ApplicationException.validationFailed("Lượt sắp xếp đã hết hạn hoặc thiếu thời hạn đã cấp. Hãy bắt đầu lượt mới.");
        var deck = portal.decode(challenge.getInputJson(), SortDeck.class);
        if (!SortTrace.verifies(challenge.getLessonId(), deck.input(), request.getActions())) {
            throw ApplicationException.validationFailed("Chuỗi thao tác chưa hoàn thành bài sắp xếp.");
        }
    }

    private List<Integer> createInput(String lessonId, GameDifficulty difficulty) {
        int count = switch (difficulty) {
            case EASY -> "merge".equals(lessonId) ? 7 : 5;
            case MEDIUM -> "merge".equals(lessonId) ? 8 : "insertion".equals(lessonId) ? 6 : 7;
            case HARD -> "merge".equals(lessonId) ? 10 : 8;
        };
        var pool = new ArrayList<>(IntStream.rangeClosed(1, 19).boxed().toList());
        Collections.shuffle(pool, RANDOM);
        var input = pool.subList(0, count);
        if (input.stream().sorted().toList().equals(input)) Collections.swap(input, 0, 1);
        return List.copyOf(input);
    }
}
