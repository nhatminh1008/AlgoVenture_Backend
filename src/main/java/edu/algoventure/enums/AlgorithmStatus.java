package edu.algoventure.enums;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonValue;

public enum AlgorithmStatus implements WireValue {
    DRAFT("Unpublished", "Draft"),
    PUBLISHED("Publish", "Published"),
    RETIRED("Retired", "Retired");

    private final String value;

    private final String storedValue;

    AlgorithmStatus(String value, String storedValue) {
        this.value = value;
        this.storedValue = storedValue;
    }

    public String storedValue() {
        return storedValue;
    }

    @Override
    @JsonValue
    public String value() {
        return value;
    }

    @JsonCreator
    public static AlgorithmStatus fromValue(String value) {
        for (var status : values()) if (status.storedValue.equals(value)) return status;
        return WireValue.parse(AlgorithmStatus.class, value);
    }
}
