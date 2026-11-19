package edu.algoventure.dto.request;

import edu.algoventure.security.PasswordPolicy;
import edu.algoventure.security.UsernamePolicy;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.util.UUID;

public final class RegistrationRequests {
    private RegistrationRequests() {
    }

    public record Start(@NotBlank @Email @Size(max = 254) String email) {
        public Start {
            if (email != null) email = email.trim();
        }
    }

    public record Verify(
            @NotNull UUID registrationId,
            @Pattern(regexp = "[0-9]{6}") String otp,
            @Pattern(regexp = "[A-Za-z0-9_-]{43}") String token,
            @NotBlank @Size(max = 100) String fullName,
            @Pattern(regexp = UsernamePolicy.PATTERN, message = UsernamePolicy.MESSAGE) String username,
            @NotBlank @Size(min = PasswordPolicy.ACCOUNT_PASSWORD_MIN, max = PasswordPolicy.BCRYPT_MAX_BYTES) String password,
            @Valid GuestBubbleTrialRequest guestTrial) {
        @Override
        public String toString() {
            return "Registration verification submission";
        }
    }
}
