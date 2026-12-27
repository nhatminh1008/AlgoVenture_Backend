package edu.algoventure.service;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.JsonNode;
import edu.algoventure.domain.game.LessonConfiguration;
import edu.algoventure.domain.game.TreeWorkTrace;
import edu.algoventure.dto.request.CompleteLessonRequest;
import edu.algoventure.enums.AlgorithmStatus;
import edu.algoventure.exception.ApplicationException;
import edu.algoventure.exception.ResourceNotFoundException;
import edu.algoventure.model.GameChallenge;
import edu.algoventure.repository.AlgorithmRepository;
import edu.algoventure.repository.GameChallengeRepository;

import java.util.List;
import java.util.UUID;

import lombok.RequiredArgsConstructor;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class TreeWorkChallengeService {
    private final AccountService accounts;
    private final ChallengeIssuance issuance;
    private final PortalService portal;
    private final AlgorithmRepository algorithms;
    private final GameChallengeRepository challenges;

    public record IssuedTreeWork(String clientAttemptId, List<TreeWorkTrace.Round> rounds, int timeLimitSeconds,
                                 @JsonInclude(JsonInclude.Include.NON_NULL) List<Integer> stageTimeLimits,
                                  @JsonInclude(JsonInclude.Include.NON_NULL) Long elapsedSinceIssueMs) {
    }

    public record TreeWorkDeck(List<TreeWorkTrace.Round> rounds,
                               @JsonInclude(JsonInclude.Include.NON_NULL) List<Integer> stageTimeLimits) {
    }

    @Transactional
    public IssuedTreeWork issue(Authentication auth, String lessonId, String assignmentId, boolean stageTimers, UUID clientRequestId) {
        if (!TreeWorkTrace.supports(lessonId)) throw new ResourceNotFoundException();
        var algorithm = algorithms.findByIdAndStatus(lessonId, AlgorithmStatus.PUBLISHED)
                .orElseThrow(ResourceNotFoundException::new);
        String userId = accounts.idByEmail(auth.getName());
        var request = issuance.open(userId, lessonId, assignmentId, 1, null, clientRequestId);
        String id = request.id();
        var previous = request.previous();
        if (previous != null) {
            var deck = portal.decode(previous.getInputJson(), TreeWorkDeck.class);
            return new IssuedTreeWork(id, deck.rounds(), previous.getTimeLimitSeconds(),
                    deck.stageTimeLimits(), request.elapsedSinceIssueMs());
        }
        var rounds = TreeWorkTrace.issue(lessonId);
        var lessonConfig = LessonConfiguration.from(portal.decode(algorithm.getConfig(), JsonNode.class));
        int limit = LessonConfiguration.assignmentTimeLimit(request.config()).orElse(lessonConfig.timeLimit());
        var stageTimeLimits = lessonConfig.mapStageTimeLimits(stageTimers, assignmentId);
        challenges.save(new GameChallenge(id, userId, lessonId, assignmentId, "hard",
                portal.encode(new TreeWorkDeck(rounds, stageTimeLimits)), limit));
        return new IssuedTreeWork(id, rounds, limit, stageTimeLimits, null);
    }

    public void verify(String userId, CompleteLessonRequest request) {
        var row = challenges.findIssued(request.getClientAttemptId().toString(), userId,
                        request.getLessonId(), request.getAssignmentId())
                .orElseThrow(() -> ApplicationException.validationFailed("Lượt cây không khớp đề máy chủ đã cấp."));
        var deck = portal.decode(row.getInputJson(), TreeWorkDeck.class);
        if (!TreeWorkTrace.verifies(row.getLessonId(), deck.rounds(), request.getActions())) {
            throw ApplicationException.validationFailed("Chuỗi thao tác chưa hoàn thành các vòng của bài cây.");
        }
    }
}
