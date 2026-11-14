package edu.algoventure.enums;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonValue;

/**
 * Account lifecycle states. The numeric code is the stable persistence contract.
 */
public enum UserStatus {
    ACTIVE(0, "Active"),
    SUSPENDED(2, "Suspended"),
    DEACTIVATED(3, "Deactive");

    private final int code;
    private final String legacyValue;

    UserStatus(int code, String legacyValue) {
        this.code = code;
        this.legacyValue = legacyValue;
    }

    public int code() {
        return code;
    }

    @JsonValue
    public String value() {
        return legacyValue;
    }

    public boolean allowsAuthentication() {
        return this == ACTIVE;
    }

    public static UserStatus fromCode(int code) {
        for (var status : values()) if (status.code == code) return status;
        throw new IllegalArgumentException("Unknown user status code: " + code);
    }

    @JsonCreator
    public static UserStatus fromValue(String value) {
        for (var status : values()) if (status.legacyValue.equals(value)) return status;
        throw new IllegalArgumentException("Unknown user status: " + value);
    }
}
