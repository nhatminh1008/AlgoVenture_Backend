package edu.algoventure.enums;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonValue;

/**
 * Stable numeric role contract used by persistence; API responses keep readable names.
 */
public enum UserRole {
    ADMIN(0, "admin"),
    INSTRUCTOR(1, "instructor"),
    LEARNER(2, "learner");

    private final int code;
    private final String value;

    UserRole(int code, String value) {
        this.code = code;
        this.value = value;
    }

    public int code() {
        return code;
    }

    @JsonValue
    public String value() {
        return value;
    }

    public String authority() {
        return "ROLE_" + name();
    }

    public static UserRole fromCode(int code) {
        for (var role : values()) if (role.code == code) return role;
        throw new IllegalArgumentException("Unknown user role code: " + code);
    }

    @JsonCreator
    public static UserRole fromValue(String value) {
        for (var role : values()) if (role.value.equals(value)) return role;
        throw new IllegalArgumentException("Unknown user role: " + value);
    }
}
