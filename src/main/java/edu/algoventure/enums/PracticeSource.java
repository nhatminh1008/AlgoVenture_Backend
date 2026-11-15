package edu.algoventure.enums;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonValue;

public enum PracticeSource implements WireValue {
    MAP("map"),
    CLASSROOM("classroom");

    private final String value;

    PracticeSource(String value) {
        this.value = value;
    }

    @Override
    @JsonValue
    public String value() {
        return value;
    }

    @JsonCreator
    public static PracticeSource fromValue(String value) {
        return WireValue.parse(PracticeSource.class, value);
    }
}
