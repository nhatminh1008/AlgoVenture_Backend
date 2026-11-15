package edu.algoventure.enums;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonValue;

public enum ClassroomLevel implements WireValue {
    BASIC("basic"),
    ADVANCED("advanced");

    private final String value;

    ClassroomLevel(String value) {
        this.value = value;
    }

    @Override
    @JsonValue
    public String value() {
        return value;
    }

    @JsonCreator
    public static ClassroomLevel fromValue(String value) {
        return WireValue.parse(ClassroomLevel.class, value);
    }
}
