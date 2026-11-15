package edu.algoventure.dto.request;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

public record PasswordResetOtpRequest(
        @NotBlank @Email @Size(max = 254) String email,
        @NotBlank @Pattern(regexp = "[0-9]{6}") String otp) {

    public PasswordResetOtpRequest {
        if (email != null) email = email.trim();
    }

    @Override
    public String toString() {
        return "Password reset OTP submission";
    }
}
