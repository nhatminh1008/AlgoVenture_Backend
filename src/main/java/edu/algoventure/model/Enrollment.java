package edu.algoventure.model;

import jakarta.persistence.*;
import lombok.Getter;

@Entity
@Table(name = "enrollments")
@Getter
public class Enrollment {
    @Id
    @Column(nullable = false, length = 36)
    private String id;
    @Column(name = "class_id", nullable = false, length = 36)
    private String classId;
    @Column(name = "user_id", nullable = false, length = 36)
    private String userId;

    @Column(name = "joined_at", insertable = false, updatable = false)
    private java.time.OffsetDateTime joinedAt;

    protected Enrollment() {
    }

    public Enrollment(String id, String classId, String userId) {
        this.id = id;
        this.classId = classId;
        this.userId = userId;
    }
}
