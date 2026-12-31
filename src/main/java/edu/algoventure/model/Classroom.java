package edu.algoventure.model;

import edu.algoventure.enums.ClassroomLevel;

import jakarta.persistence.*;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;

import lombok.Getter;

/**
 * Hibernate mapping for the existing classrooms table.
 */
@Entity
@Table(name = "classrooms")
@Getter
public class Classroom {
    @Id
    @Column(nullable = false, length = 36)
    private String id;
    @Column(name = "instructor_id", nullable = false, length = 36)
    private String instructorId;
    @Column(nullable = false, length = 100)
    private String name;
    @Column(name = "name_key", nullable = false, length = 100)
    private String nameKey;
    @Column(nullable = false, length = 500)
    private String description;
    @Column(nullable = false, length = 20)
    private ClassroomLevel level;
    @Column(name = "created_at", nullable = false)
    private OffsetDateTime createdAt;

    @Column(name = "archived_at")
    private OffsetDateTime archivedAt;

    @Column(name = "locked_at")
    private OffsetDateTime lockedAt;

    @Column(name = "exported_at", insertable = false, updatable = false)
    private OffsetDateTime exportedAt;

    public void setLocked(boolean locked) {
        lockedAt = locked ? OffsetDateTime.now(ZoneOffset.UTC) : null;
    }

    public void archive(OffsetDateTime at) {
        archivedAt = at;
    }

    public void reopen() {
        archivedAt = null;
    }

    protected Classroom() {
    }

    public Classroom(String id, String instructorId, String name, String nameKey, String description,
                     ClassroomLevel level) {
        this.id = id;
        this.instructorId = instructorId;
        this.name = name;
        this.nameKey = nameKey;
        this.description = description;
        this.level = level;
    }

    public void update(String name, String nameKey, String description, ClassroomLevel level) {
        this.name = name;
        this.nameKey = nameKey;
        this.description = description;
        this.level = level;
    }

    public String getId() {
        return id;
    }

    @PrePersist
    void assignCreatedAt() {
        if (createdAt == null) createdAt = OffsetDateTime.now(ZoneOffset.UTC);
    }
}
