package edu.algoventure.service;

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
public class SearchChallengeService {
    private static final SecureRandom RANDOM = new SecureRandom();
    private final AccountService accounts;
    private final PortalService portal;
    private final AlgorithmRepository algorithms;
    private final GameChallengeRepository challenges;

    public boolean supports(String lessonId) {
        return "linear".equals(lessonId) || "binary".equals(lessonId);
    }

    @Transactional
    public SearchChallengeResponse issue(Authentication auth, String lessonId, String assignmentId) {
        if (!supports(lessonId) || algorithms.findByIdAndStatus(lessonId, AlgorithmStatus.PUBLISHED).isEmpty()) {
            throw new ResourceNotFoundException();
        }
        String userId = accounts.byEmail(auth.getName()).id();
        if (assignmentId != null) portal.learnerAssignment(userId, assignmentId, lessonId);

        SearchDeck deck = "linear".equals(lessonId) ? linearDeck() : binaryDeck();
        String id = portal.id();
        challenges.save(new GameChallenge(id, userId, lessonId, assignmentId, GameDifficulty.HARD.value(), portal.encode(deck)));
        return new SearchChallengeResponse(id, deck.values(), deck.target());
    }

    public void verify(String userId, CompleteLessonRequest request) {
        var challenge = challenges.findById(request.getClientAttemptId().toString())
                .filter(row -> userId.equals(row.getUserId()) && request.getLessonId().equals(row.getLessonId())
                        && Objects.equals(request.getAssignmentId(), row.getAssignmentId())
                        && GameDifficulty.HARD.value().equals(row.getDifficulty()))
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
    }

    private SearchDeck linearDeck() {
        int target = RANDOM.nextInt(1, 20);
        var values = new ArrayList<Integer>(10);
        for (int index = 0; index < 10; index++) {
            int value = RANDOM.nextInt(1, 19);
            values.add(value < target ? value : value + 1);
        }
        values.set(RANDOM.nextInt(5, values.size()), target);
        return new SearchDeck(values, target);
    }

    private SearchDeck binaryDeck() {
        var pool = new ArrayList<>(IntStream.rangeClosed(1, 19).boxed().toList());
        Collections.shuffle(pool, RANDOM);
        var values = pool.stream().limit(11).sorted().toList();
        var eligible = IntStream.range(0, values.size())
                .filter(index -> SearchTrace.minimumComparisons(index, 0, values.size() - 1) >= 3).toArray();
        return new SearchDeck(values, values.get(eligible[RANDOM.nextInt(eligible.length)]));
    }

    public record SearchDeck(List<Integer> values, int target) {
    }
}
