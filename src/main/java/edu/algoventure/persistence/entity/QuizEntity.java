package edu.algoventure.persistence.entity;

import jakarta.persistence.*;
import java.time.LocalDate;
import java.time.OffsetDateTime;

@Entity
@Table(name = "quizzes")
public class QuizEntity {
  @Id @Column(nullable = false, length = 36) private String id;
  @Column(name = "class_id", nullable = false, length = 36) private String classId;
  @Column(nullable = false, length = 100) private String title;
  @Column(nullable = false, length = 1000) private String description;
  @Column(nullable = false, length = 20) private String status;
  @Column private LocalDate due;
  @Column(nullable = false, columnDefinition = "TEXT") private String questions;
  @Column(name = "created_at", nullable = false) private OffsetDateTime createdAt;
  @Column(name = "updated_at", nullable = false) private OffsetDateTime updatedAt;
  protected QuizEntity() {}
  public QuizEntity(String id, String classId, String title, String description, String status, LocalDate due, String questions) {
    this.id=id; this.classId=classId; this.title=title; this.description=description; this.status=status; this.due=due; this.questions=questions;
  }
  public void update(String title, String description, String status, LocalDate due, String questions) { this.title=title; this.description=description; this.status=status; this.due=due; this.questions=questions; }
  @PrePersist void insertTimes() { var now=OffsetDateTime.now(java.time.ZoneOffset.UTC); if(createdAt==null) createdAt=now; if(updatedAt==null) updatedAt=now; }
  @PreUpdate void updateTime() { updatedAt=OffsetDateTime.now(java.time.ZoneOffset.UTC); }
}
