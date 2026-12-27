package edu.algoventure.service.impl;

import com.fasterxml.jackson.databind.JsonNode;
import edu.algoventure.domain.game.LessonConfiguration;
import edu.algoventure.dto.response.CompletionRecommendation;
import edu.algoventure.enums.PracticeSource;
import edu.algoventure.exception.ApplicationException;
import edu.algoventure.exception.ResourceNotFoundException;
import edu.algoventure.integration.CompletionGateway;
import edu.algoventure.model.GameChallenge;
import edu.algoventure.model.LearningAttempt;
import edu.algoventure.repository.AdaptiveRecommendationRepository;
import edu.algoventure.service.GameFeatures;
import edu.algoventure.service.PortalService;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.Resource;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
public class CompletionRecommendationService {
    private final JdbcClient jdbc;
    private final AdaptiveRecommendationRepository recommendations;
    private final CompletionGateway gateway;
    private final GameFeatures features;
    private final PortalService portal;

    private String historyQuery;

    @Value("classpath:completion-history.sql")
    void loadHistoryQuery(Resource resource) throws IOException {
        historyQuery = resource.getContentAsString(StandardCharsets.UTF_8);
    }

    private record History(String attemptId, boolean map, Instant confirmedAt, CompletionGateway.Observation observation) {}
    private record Offer(String lesson, String playedAttempt, Instant createdAt) {}

    public CompletionRecommendation recommend(String userId, UUID easyAttemptId) {
        features.requireEnabled("adaptive");
        // Practice client request IDs are UUID strings. This namespace fits the existing 36-character column.
        String requestId = "c:" + easyAttemptId.toString().replace("-", "");
        var existing = recommendations.findByUserIdAndClientRequestId(userId, requestId);
        if (existing.isPresent()) return decode(existing.get().getResponseJson());

        var history = jdbc.sql(historyQuery).param("userId", userId).param("attempt", easyAttemptId.toString())
                .param("lessons", LessonConfiguration.DIFFICULTY_PRESETS).query((rs, n) -> new History(rs.getString("client_attempt_id"),
                        "map".equals(rs.getString("source")), rs.getTimestamp("confirmed_at").toInstant(),
                        new CompletionGateway.Observation(rs.getString("lesson_id"), rs.getString("difficulty"),
                                rs.getBoolean("passed"), rs.getInt("mistakes"), rs.getInt("first_correct"),
                                rs.getInt("first_incorrect"), rs.getObject("elapsed_fraction", Double.class)))).list();
        var anchor = history.stream().filter(row -> row.attemptId().equals(easyAttemptId.toString()) && row.map()
                        && "easy".equals(row.observation().difficulty()) && row.observation().verifiedPassed())
                .findFirst().orElseThrow(ResourceNotFoundException::new);
        String lesson = anchor.observation().lessonId();
        // No DB transaction or row lock is held during the outbound HTTP call.
        var decision = gateway.recommend(lesson, history.stream().map(History::observation).toList());
        features.requireEnabled("adaptive");
        String id = UUID.randomUUID().toString();
        var response = new CompletionRecommendation(id, easyAttemptId.toString(), lesson, null,
                decision == null ? "rules" : "ai", decision == null ? null : decision.modelVersion(), "attempt_pass", 0.70,
                decision == null ? "medium" : decision.recommendedDifficulty(), decision == null ? null : decision.mediumProbability(),
                decision == null ? null : decision.hardProbability(), decision == null ? "model_unavailable" : null);
        String context = portal.encode(portal.map("purpose", "attempt_pass", "attemptId", easyAttemptId,
                "lessonId", lesson, "confirmedAt", anchor.confirmedAt()));
        int inserted = jdbc.sql("""
                insert into adaptive_recommendations(id,user_id,client_request_id,context_json,response_json)
                values (:id,:userId,:request,:context,:response) on conflict (user_id,client_request_id) do nothing
                """).param("id", id).param("userId", userId).param("request", requestId).param("context", context)
                .param("response", portal.encode(response)).update();
        if (inserted == 1) return response;
        return decode(recommendations.findByUserIdAndClientRequestId(userId, requestId).orElseThrow().getResponseJson());
    }

    public List<CompletionRecommendation> pending(String userId) {
        if (!features.enabled("adaptive")) return List.of();
        return jdbc.sql("""
                with latest as (
                    select distinct on (context_json::jsonb->>'lessonId') response_json, context_json,
                           (context_json::jsonb->>'confirmedAt')::timestamptz as confirmed_at, client_request_id
                    from adaptive_recommendations where user_id=:userId and client_request_id like 'c:%'
                    order by context_json::jsonb->>'lessonId', confirmed_at desc, client_request_id desc)
                select response_json from latest where context_json::jsonb->>'playedAttemptId' is null
                order by confirmed_at desc, client_request_id desc
                """).param("userId", userId).query(String.class).list().stream().map(this::decode).toList();
    }

    // The upload handler already holds this account's lock and verifies the issued board, its level and ownership.
    UUID attributionId(String userId, String playedAttempt, UUID recommendationId, LearningAttempt previous,
                       GameChallenge challenge, PracticeSource source, String activity, String mode) {
        if (recommendationId == null) return null;
        // The ordinary immutable metadata check verifies the same ID on a retried upload.
        if (previous != null && portal.decode(previous.getMetadata(), JsonNode.class).hasNonNull("difficultyRecommendationId"))
            return recommendationId;
        var offer = jdbc.sql("""
                select context_json::jsonb->>'lessonId', context_json::jsonb->>'playedAttemptId', created_at
                from adaptive_recommendations where id=:id and user_id=:userId and client_request_id like 'c:%'
                """).param("id", recommendationId.toString()).param("userId", userId)
                .query((rs,n) -> new Offer(rs.getString(1),rs.getString(2),rs.getTimestamp(3).toInstant()))
                .optional().orElseThrow(ResourceNotFoundException::new);
        if (challenge == null || source != PracticeSource.MAP || activity != null || !"play".equals(mode)
                || challenge.getAssignmentId() != null || !challenge.getUserId().equals(userId)
                || !challenge.getLessonId().equals(offer.lesson()) || !Set.of("medium", "hard").contains(challenge.getDifficulty())
                || challenge.getIssuedAt() == null || challenge.getIssuedAt().isBefore(offer.createdAt()))
            throw ApplicationException.validationFailed("Lượt chơi không khớp ngữ cảnh của gợi ý độ khó.");
        return offer.playedAttempt() == null || playedAttempt.equals(offer.playedAttempt()) ? recommendationId : null;
    }

    void recordChoice(String userId, String playedAttempt, UUID explicitId, GameChallenge challenge, PracticeSource source, String activity) {
        if (challenge == null || challenge.getIssuedAt() == null || source != PracticeSource.MAP || activity != null
                || challenge.getAssignmentId() != null || !LessonConfiguration.hasDifficultyPresets(challenge.getLessonId())
                || !Set.of("medium", "hard").contains(challenge.getDifficulty())) return;
        // A manual selection can differ from the offer. Only attribute an issued board to an offer that already existed.
        jdbc.sql("""
                with offer as (
                   select id from adaptive_recommendations where user_id=:userId and client_request_id like 'c:%'
                     and context_json::jsonb->>'lessonId'=:lesson and created_at<=:issued
                     and (cast(:explicitId as varchar) is null or id=:explicitId)
                   order by (context_json::jsonb->>'confirmedAt')::timestamptz desc, client_request_id desc limit 1)
                update adaptive_recommendations r set context_json=(r.context_json::jsonb || jsonb_build_object(
                     'playedAttemptId',cast(:attempt as text),'playedDifficulty',cast(:difficulty as text),
                     'choiceSource',cast(:source as text),'followedRecommendation',r.response_json::jsonb->>'recommendedDifficulty'=:difficulty))::text
                from offer where r.id=offer.id and r.context_json::jsonb->>'playedAttemptId' is null
                """).param("userId", userId).param("lesson", challenge.getLessonId())
                .param("issued", java.sql.Timestamp.from(challenge.getIssuedAt()))
                .param("explicitId", explicitId == null ? null : explicitId.toString()).param("attempt", playedAttempt)
                .param("difficulty", challenge.getDifficulty()).param("source", explicitId == null ? "manual" : "explicit").update();
    }

    private CompletionRecommendation decode(String json) {
        return portal.decode(json, CompletionRecommendation.class);
    }
}
