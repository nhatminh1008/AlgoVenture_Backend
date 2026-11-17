package edu.algoventure.security;

import edu.algoventure.exception.ApplicationException;

import java.nio.charset.StandardCharsets;
import java.util.regex.Pattern;

public final class PasswordPolicy {
    public static final int LEARNER_REGISTRATION_MIN = 6;
    public static final int ACCOUNT_PASSWORD_MIN = 10;
    public static final int BCRYPT_MAX_BYTES = 72;
    private static final int RESET_PASSWORD_MIN = 6;
    private static final Pattern UPPERCASE_LETTER = Pattern.compile("\\p{Lu}");
    private static final Pattern LOWERCASE_LETTER = Pattern.compile("\\p{Ll}");
    private static final Pattern DECIMAL_DIGIT = Pattern.compile("\\p{Nd}");
    private static final Pattern SPECIAL_CHARACTER = Pattern.compile("[\\p{P}\\p{S}]");

    private PasswordPolicy() {
    }

    public static void requireRegistrationPassword(String password) {
        requireBcryptLength(password);
        if (!UPPERCASE_LETTER.matcher(password).find() || !LOWERCASE_LETTER.matcher(password).find()
                || !DECIMAL_DIGIT.matcher(password).find() || !SPECIAL_CHARACTER.matcher(password).find()) {
            throw ApplicationException.validationFailed(
                    "Mật khẩu phải có ít nhất một chữ hoa, một chữ thường, một chữ số và một ký tự đặc biệt.");
        }
    }

    public static void requireResetPassword(String password) {
        if (password.isBlank() || password.codePointCount(0, password.length()) < RESET_PASSWORD_MIN) {
            throw ApplicationException.validationFailed("Mật khẩu phải có ít nhất 6 ký tự.");
        }
        requireBcryptLength(password);
        if (!UPPERCASE_LETTER.matcher(password).find() || !SPECIAL_CHARACTER.matcher(password).find()) {
            throw ApplicationException.validationFailed(
                    "Mật khẩu phải có ít nhất một chữ hoa và một ký tự đặc biệt.");
        }
    }

    public static void requireBcryptLength(String password) {
        if (password.getBytes(StandardCharsets.UTF_8).length > BCRYPT_MAX_BYTES) {
            throw ApplicationException.validationFailed("Mật khẩu tối đa 72 byte UTF-8.");
        }
    }
}
