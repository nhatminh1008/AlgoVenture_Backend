package edu.algoventure.enums;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonValue;

public enum AlgorithmDifficulty implements WireValue {
    EASY("Easy"),
    MEDIUM("Medium"),
    HARD("Hard");

    private final String value;

    AlgorithmDifficulty(String value) {
        this.value = value;
    }

    @Override
    @JsonValue
    public String value() {
        return value;
    }

    @JsonCreator
    public static AlgorithmDifficulty fromValue(String value) {
        return WireValue.parse(AlgorithmDifficulty.class, value);
    }
}
