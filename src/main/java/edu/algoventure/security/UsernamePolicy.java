package edu.algoventure.security;

import edu.algoventure.exception.ApplicationException;
import java.util.Locale;

public final class UsernamePolicy {
    public static final String PATTERN = "[A-Za-z0-9][A-Za-z0-9_.-]{2,29}";
    public static final String MESSAGE = "Tên đăng nhập cần 3–30 ký tự, dùng chữ cái, số, dấu chấm, gạch dưới hoặc gạch ngang.";

    private UsernamePolicy() {}

    public static String normalize(String value) {
        String username = value == null ? "" : value.strip();
        if (!username.matches(PATTERN)) throw ApplicationException.validationFailed(MESSAGE);
        return username.toLowerCase(Locale.ROOT);
    }
}
