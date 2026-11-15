package edu.algoventure.model;

import jakarta.persistence.*;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;

import lombok.Getter;

/**
 * Binary material metadata and content mapped to the existing materials table.
 */
@Entity
@Table(name = "materials")
@Getter
public class Material {
    @Id
    @Column(nullable = false, length = 36)
    private String id;
    @Column(name = "class_id", nullable = false, length = 36)
    private String classId;
    @Column(nullable = false, length = 120)
    private String title;
    @Column(nullable = false, length = 500)
    private String description;
    @Column(nullable = false, length = 255)
    private String filename;
    @Column(nullable = false)
    private long size;
    @Column(nullable = false, length = 150)
    private String type;
    @Column(nullable = false)
    private byte[] content;
    @Column(name = "uploaded_at", nullable = false)
    private OffsetDateTime uploadedAt;

    protected Material() {
    }

    public Material(String id, String classId, String title, String description, String filename, long size, String type, byte[] content) {
        this.id = id;
        this.classId = classId;
        this.title = title;
        this.description = description;
        this.filename = filename;
        this.size = size;
        this.type = type;
        this.content = content;
    }

    @PrePersist
    void assignUploadedAt() {
        if (uploadedAt == null) uploadedAt = OffsetDateTime.now(ZoneOffset.UTC);
    }
}
