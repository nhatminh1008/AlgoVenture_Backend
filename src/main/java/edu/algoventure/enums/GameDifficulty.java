package edu.algoventure.enums;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonValue;

public enum GameDifficulty implements WireValue {
    EASY("easy"),
    MEDIUM("medium"),
    HARD("hard");

    private final String value;

    GameDifficulty(String value) {
        this.value = value;
    }

    @Override
    @JsonValue
    public String value() {
        return value;
    }

    @JsonCreator
    public static GameDifficulty fromValue(String value) {
        return WireValue.parse(GameDifficulty.class, value);
    }
}
