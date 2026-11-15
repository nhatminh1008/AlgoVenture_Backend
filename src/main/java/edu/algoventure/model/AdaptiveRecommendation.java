package edu.algoventure.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.Instant;

import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

@Entity
@Table(name = "adaptive_recommendations")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class AdaptiveRecommendation {
    @Id
    @Column(name = "id", nullable = false, length = 36)
    private String id;

    @Column(name = "user_id", nullable = false, length = 36)
    private String userId;

    @Column(name = "client_request_id", nullable = false, length = 36)
    private String clientRequestId;

    @Column(name = "context_json", nullable = false, columnDefinition = "text")
    private String contextJson;

    @Column(name = "response_json", nullable = false, columnDefinition = "text")
    private String responseJson;

    @Column(name = "created_at", nullable = false)
    private Instant createdAt;

    public AdaptiveRecommendation(String id, String userId, String clientRequestId, String contextJson, String responseJson, Instant createdAt) {
        this.id = id;
        this.userId = userId;
        this.clientRequestId = clientRequestId;
        this.contextJson = contextJson;
        this.responseJson = responseJson;
        this.createdAt = createdAt;
    }
}
