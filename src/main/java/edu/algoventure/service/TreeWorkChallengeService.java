package edu.algoventure.service;

import com.fasterxml.jackson.annotation.JsonInclude;
import edu.algoventure.domain.game.TreeWorkTrace;
import edu.algoventure.dto.request.CompleteLessonRequest;
import edu.algoventure.exception.ApplicationException;
import edu.algoventure.exception.ResourceNotFoundException;
import edu.algoventure.model.GameChallenge;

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

    public record IssuedTreeWork(String clientAttemptId, List<TreeWorkTrace.Round> rounds, int timeLimitSeconds,
                                 @JsonInclude(JsonInclude.Include.NON_NULL) List<Integer> stageTimeLimits,
                                 @JsonInclude(JsonInclude.Include.NON_NULL) Integer classroomStage,
                                  @JsonInclude(JsonInclude.Include.NON_NULL) Long elapsedSinceIssueMs) {
    }

    public record TreeWorkDeck(List<TreeWorkTrace.Round> rounds,
                               @JsonInclude(JsonInclude.Include.NON_NULL) Integer classroomStage,
                               @JsonInclude(JsonInclude.Include.NON_NULL) List<Integer> stageTimeLimits) {
    }

    @Transactional
    public IssuedTreeWork issue(Authentication auth, String lessonId, String assignmentId, boolean stageTimers, UUID clientRequestId) {
        if (!TreeWorkTrace.supports(lessonId)) throw new ResourceNotFoundException();
        var algorithm = issuance.publishedLesson(lessonId, assignmentId);
        String userId = accounts.idByEmail(auth.getName());
        var request = issuance.open(userId, lessonId, assignmentId, 1, null, clientRequestId);
        String id = request.id();
        var previous = request.previous();
        if (previous != null) {
            var deck = portal.decode(previous.getInputJson(), TreeWorkDeck.class);
            return new IssuedTreeWork(id, deck.rounds(), previous.getTimeLimitSeconds(),
                    deck.stageTimeLimits(), deck.classroomStage(), request.elapsedSinceIssueMs());
        }
        Integer stage = request.courseStage();
        var rounds = stage == null ? TreeWorkTrace.issue(lessonId) : List.of(TreeWorkTrace.issueStage(lessonId, stage));
        var lessonConfig = issuance.configuration(algorithm);
        int limit = request.timeLimitOr(lessonConfig.timeLimit());
        var stageTimeLimits = lessonConfig.mapStageTimeLimits(stageTimers, assignmentId);
        issuance.persist(new GameChallenge(id, userId, lessonId, assignmentId, "hard",
                portal.encode(new TreeWorkDeck(rounds, stage, stageTimeLimits)), limit));
        return new IssuedTreeWork(id, rounds, limit, stageTimeLimits, stage, null);
    }

    public void verify(String userId, CompleteLessonRequest request) {
        var row = issuance.requireIssued(userId, request, "Lượt cây không khớp đề máy chủ đã cấp.");
        var deck = portal.decode(row.getInputJson(), TreeWorkDeck.class);
        if (deck.classroomStage() != null) {
            var actions = request.getActions();
            int stage = deck.classroomStage();
            if (request.getStage() != stage || actions == null || actions.isEmpty()
                    || !"round".equals(actions.getFirst().action())
                    || !TreeWorkTrace.verifiesRound(row.getLessonId(), stage - 1, deck.rounds().getFirst(), actions))
                throw ApplicationException.validationFailed("Hãy hoàn thành đúng chặng cây đã được giao.");
        } else if (!TreeWorkTrace.verifies(row.getLessonId(), deck.rounds(), request.getActions())) {
            throw ApplicationException.validationFailed("Chuỗi thao tác chưa hoàn thành các vòng của bài cây.");
        }
    }
}
