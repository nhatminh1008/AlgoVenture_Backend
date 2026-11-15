package edu.algoventure.dto.request;

import edu.algoventure.security.PasswordPolicy;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record ChangePasswordRequest(
        @NotBlank @Size(max = 100) String currentPassword,
        @NotBlank @Size(max = PasswordPolicy.BCRYPT_MAX_BYTES) String newPassword) {
    @Override
    public String toString() {
        return "Password change submission";
    }
}
