package edu.algoventure.persistence.entity;

import jakarta.persistence.*;

@Entity
@Table(name = "enrollments")
public class EnrollmentEntity {
  @Id @Column(nullable = false, length = 36) private String id;
  @Column(name = "class_id", nullable = false, length = 36) private String classId;
  @Column(name = "user_id", nullable = false, length = 36) private String userId;
  protected EnrollmentEntity() {}
  public EnrollmentEntity(String id, String classId, String userId) { this.id=id; this.classId=classId; this.userId=userId; }
}
