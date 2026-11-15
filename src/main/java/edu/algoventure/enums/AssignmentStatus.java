package edu.algoventure.enums;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonValue;

public enum AssignmentStatus implements WireValue {
    DRAFT("Draft"),
    ACTIVE("Active"),
    CLOSED("Closed");

    private final String value;

    AssignmentStatus(String value) {
        this.value = value;
    }

    @Override
    @JsonValue
    public String value() {
        return value;
    }

    @JsonCreator
    public static AssignmentStatus fromValue(String value) {
        return WireValue.parse(AssignmentStatus.class, value);
    }
}
