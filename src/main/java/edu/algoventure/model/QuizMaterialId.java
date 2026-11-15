package edu.algoventure.model;

import java.io.Serializable;
import java.util.Objects;

public class QuizMaterialId implements Serializable {
    public String quizId;
    public String materialId;

    public QuizMaterialId() {
    }

    public QuizMaterialId(String quizId, String materialId) {
        this.quizId = quizId;
        this.materialId = materialId;
    }

    @Override
    public boolean equals(Object other) {
        return other instanceof QuizMaterialId id && Objects.equals(quizId, id.quizId) && Objects.equals(materialId, id.materialId);
    }

    @Override
    public int hashCode() {
        return Objects.hash(quizId, materialId);
    }
}
