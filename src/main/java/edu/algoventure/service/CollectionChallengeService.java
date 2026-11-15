package edu.algoventure.service;

import edu.algoventure.domain.game.CollectionTrace;
import edu.algoventure.dto.request.CompleteLessonRequest;
import edu.algoventure.dto.response.CollectionChallengeResponse;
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
import java.util.Objects;
import java.util.stream.IntStream;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class CollectionChallengeService {
  private static final SecureRandom RANDOM = new SecureRandom();
  private final AccountService accounts;
  private final PortalService portal;
  private final AlgorithmRepository algorithms;
  private final GameChallengeRepository challenges;

  @Transactional
  public CollectionChallengeResponse issue(Authentication auth, String lessonId, String assignmentId) {
    if (!CollectionTrace.supports(lessonId) || algorithms.findByIdAndStatus(lessonId, AlgorithmStatus.PUBLISHED).isEmpty()) {
      throw new ResourceNotFoundException();
    }
    String userId = accounts.byEmail(auth.getName()).id();
    var assignment = assignmentId == null ? null : portal.learnerAssignment(userId, assignmentId, lessonId);
    var config = assignment != null && CollectionTrace.supportsAssignmentConfig(lessonId)
        ? assignment.getLessonConfigs().get(lessonId) : null;
    GameDifficulty difficulty = config == null ? GameDifficulty.HARD
        : GameDifficulty.fromValue(Objects.toString(config.get("difficulty"), "easy"));
    int timeLimit = config != null && config.get("timeLimitSeconds") instanceof Number time ? time.intValue() : 300;
    List<Integer> input = config != null && config.get("input") instanceof List<?> values
        ? values.stream().map(value -> ((Number) value).intValue()).toList() : createInput(difficulty);
    String id = portal.id();
    challenges.save(new GameChallenge(id, userId, lessonId, assignmentId, difficulty.value(), portal.encode(input)));
    return new CollectionChallengeResponse(id, input, difficulty.value(), timeLimit);
  }

  private List<Integer> createInput(GameDifficulty difficulty) {
    int size = switch (difficulty) {
      case EASY -> 4;
      case MEDIUM -> 6;
      case HARD -> 8;
    };
    var pool = new ArrayList<>(IntStream.rangeClosed(1, 19).boxed().toList());
    Collections.shuffle(pool, RANDOM);
    return List.copyOf(pool.subList(0, size));
  }

  public void verify(String userId, CompleteLessonRequest request) {
    var challenge = challenges.findById(request.getClientAttemptId().toString())
        .filter(row -> userId.equals(row.getUserId()) && request.getLessonId().equals(row.getLessonId())
            && Objects.equals(request.getAssignmentId(), row.getAssignmentId()))
        .orElseThrow(() -> ApplicationException.validationFailed("Lượt Stack/Queue không khớp đề máy chủ đã cấp."));
    var actions = request.getActions();
    int size = portal.decode(challenge.getInputJson(), Integer[].class).length;
    if (actions == null || !CollectionTrace.verifies(challenge.getLessonId(), size, actions)) {
      throw ApplicationException.validationFailed("Chuỗi thao tác chưa hoàn thành bài Stack/Queue.");
    }
  }
}
