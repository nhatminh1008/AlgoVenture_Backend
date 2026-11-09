package edu.algoventure.persistence.entity;

import jakarta.persistence.*;
import java.time.LocalDate;

@Entity
@Table(name = "assignments")
public class AssignmentEntity {
  @Id @Column(nullable = false, length = 36) private String id;
  @Column(name = "class_id", nullable = false, length = 36) private String classId;
  @Column(nullable = false, length = 100) private String title;
  @Column(nullable = false, length = 1000) private String description;
  @Column(nullable = false, length = 20) private String status;
  @Column private LocalDate due;
  @Column(name = "lesson_ids", nullable = false, columnDefinition = "TEXT") private String lessonIds;
  @Column(name = "lesson_configs", nullable = false, columnDefinition = "TEXT") private String lessonConfigs;
  protected AssignmentEntity() {}
  public AssignmentEntity(String id, String classId, String title, String description, String status, LocalDate due, String lessonIds, String lessonConfigs) {
    this.id=id; this.classId=classId; this.title=title; this.description=description; this.status=status; this.due=due; this.lessonIds=lessonIds; this.lessonConfigs=lessonConfigs;
  }
  public void update(String title, String description, String status, LocalDate due, String lessonIds, String lessonConfigs) {
    this.title=title; this.description=description; this.status=status; this.due=due; this.lessonIds=lessonIds; this.lessonConfigs=lessonConfigs;
  }
}
