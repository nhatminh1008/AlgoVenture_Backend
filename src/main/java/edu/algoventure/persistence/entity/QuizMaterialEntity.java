package edu.algoventure.persistence.entity;

import jakarta.persistence.*;

@Entity
@IdClass(QuizMaterialId.class)
@Table(name = "quiz_materials")
public class QuizMaterialEntity {
  @Id @Column(name = "quiz_id", nullable = false, length = 36) private String quizId;
  @Id @Column(name = "material_id", nullable = false, length = 36) private String materialId;
  protected QuizMaterialEntity() {}
  public QuizMaterialEntity(String quizId, String materialId) { this.quizId=quizId; this.materialId=materialId; }
}
