package edu.algoventure.dto.request;

import edu.algoventure.security.PasswordPolicy;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

public record PasswordResetRequest(
    @NotBlank @Pattern(regexp = "[A-Za-z0-9_-]{43}") String token,
    @NotBlank @Size(min = PasswordPolicy.ACCOUNT_PASSWORD_MIN, max = PasswordPolicy.BCRYPT_MAX_BYTES)
    String newPassword) {
  @Override
  public String toString() {
    return "Password reset submission";
  }
}
