package edu.algoventure.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.JoinColumns;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.PostLoad;
import jakarta.persistence.PostPersist;
import jakarta.persistence.Table;
import jakarta.persistence.Transient;

import java.time.Instant;

import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.springframework.data.domain.Persistable;

@Entity
@Table(name = "learning_interactions")
@IdClass(LearningInteractionId.class)
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class LearningInteraction implements Persistable<LearningInteractionId> {
    @Transient
    private boolean newEvent = true;
    @Id
    @Column(name = "user_id", nullable = false, length = 36)
    private String userId;

    @Id
    @Column(name = "client_attempt_id", nullable = false, length = 36)
    private String clientAttemptId;

    @Id
    @Column(name = "sequence_no", nullable = false)
    private int sequenceNo;

    @Column(name = "event_id", nullable = false, length = 36)
    private String eventId;

    @Column(name = "kind", nullable = false, length = 20)
    private String kind;

    @Column(name = "occurred_at", nullable = false)
    private Instant occurredAt;

    @Column(name = "raw_event", nullable = false, columnDefinition = "text")
    private String rawEvent;

    @Column(name = "evaluation", nullable = false, columnDefinition = "text")
    private String evaluation;

    @Column(name = "received_at", nullable = false)
    private Instant receivedAt;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumns({
            @JoinColumn(name = "user_id", referencedColumnName = "user_id", insertable = false, updatable = false),
            @JoinColumn(name = "client_attempt_id", referencedColumnName = "client_attempt_id", insertable = false, updatable = false)
    })
    private LearningAttempt attempt;

    public LearningInteraction(String userId, String clientAttemptId, int sequenceNo, String eventId, String kind, Instant occurredAt, String rawEvent, String evaluation, Instant receivedAt) {
        this.userId = userId;
        this.clientAttemptId = clientAttemptId;
        this.sequenceNo = sequenceNo;
        this.eventId = eventId;
        this.kind = kind;
        this.occurredAt = occurredAt;
        this.rawEvent = rawEvent;
        this.evaluation = evaluation;
        this.receivedAt = receivedAt;
    }

    @Override
    public LearningInteractionId getId() {
        return new LearningInteractionId(userId, clientAttemptId, sequenceNo);
    }

    @Override
    public boolean isNew() {
        return newEvent;
    }

    @PostLoad
    @PostPersist
    private void markPersisted() {
        newEvent = false;
    }
}
