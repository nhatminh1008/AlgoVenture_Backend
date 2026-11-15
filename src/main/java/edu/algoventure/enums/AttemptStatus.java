package edu.algoventure.enums;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonValue;

public enum AttemptStatus implements WireValue {
    IN_PROGRESS("in_progress"),
    COMPLETED("completed"),
    ABANDONED("abandoned"),
    TIMED_OUT("timed_out");

    private final String value;

    AttemptStatus(String value) {
        this.value = value;
    }

    @Override
    @JsonValue
    public String value() {
        return value;
    }

    @JsonCreator
    public static AttemptStatus fromValue(String value) {
        return WireValue.parse(AttemptStatus.class, value);
    }
}
