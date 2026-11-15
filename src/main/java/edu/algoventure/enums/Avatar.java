package edu.algoventure.enums;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonValue;

public enum Avatar implements WireValue {
    FOX("fox"),
    BUTA("buta");

    private final String value;

    Avatar(String value) {
        this.value = value;
    }

    @Override
    @JsonValue
    public String value() {
        return value;
    }

    @JsonCreator
    public static Avatar fromValue(String value) {
        return WireValue.parse(Avatar.class, value);
    }
}
