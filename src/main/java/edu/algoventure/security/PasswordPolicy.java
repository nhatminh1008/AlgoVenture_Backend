package edu.algoventure.security;

import edu.algoventure.exception.ApplicationException;
import java.nio.charset.StandardCharsets;

public final class PasswordPolicy {
  public static final int LEARNER_REGISTRATION_MIN = 6;
  public static final int ACCOUNT_PASSWORD_MIN = 10;
  public static final int BCRYPT_MAX_BYTES = 72;

  private PasswordPolicy() {}

  public static void requireBcryptLength(String password) {
    if (password.getBytes(StandardCharsets.UTF_8).length > BCRYPT_MAX_BYTES) {
      throw ApplicationException.validationFailed("Mật khẩu tối đa 72 byte UTF-8.");
    }
  }
}
