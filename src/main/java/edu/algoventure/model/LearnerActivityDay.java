package edu.algoventure.model;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import jakarta.persistence.Table;

import java.time.Instant;
import java.time.LocalDate;

import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

@Entity
@Table(name = "learner_activity_days")
@IdClass(LearnerActivityDayId.class)
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class LearnerActivityDay {
    @Id
    @Column(name = "user_id", nullable = false, length = 36)
    private String userId;

    @Id
    @Column(name = "activity_date", nullable = false)
    private LocalDate activityDate;

    @Column(name = "first_activity_at", nullable = false)
    private Instant firstActivityAt;

    @Column(name = "last_activity_at", nullable = false)
    private Instant lastActivityAt;

    public LearnerActivityDay(String userId, LocalDate activityDate, Instant firstActivityAt, Instant lastActivityAt) {
        this.userId = userId;
        this.activityDate = activityDate;
        this.firstActivityAt = firstActivityAt;
        this.lastActivityAt = lastActivityAt;
    }
}
