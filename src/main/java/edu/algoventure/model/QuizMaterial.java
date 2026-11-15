package edu.algoventure.model;

import jakarta.persistence.*;

@Entity
@IdClass(QuizMaterialId.class)
@Table(name = "quiz_materials")
public class QuizMaterial {
    @Id
    @Column(name = "quiz_id", nullable = false, length = 36)
    private String quizId;
    @Id
    @Column(name = "material_id", nullable = false, length = 36)
    private String materialId;

    protected QuizMaterial() {
    }

    public QuizMaterial(String quizId, String materialId) {
        this.quizId = quizId;
        this.materialId = materialId;
    }

    public String getMaterialId() {
        return materialId;
    }

    public String getQuizId() {
        return quizId;
    }
}
