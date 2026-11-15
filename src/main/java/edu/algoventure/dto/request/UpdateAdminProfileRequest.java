package edu.algoventure.dto.request;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Past;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.time.LocalDate;

public record UpdateAdminProfileRequest(
        @NotBlank @Size(max = 100) String name,
        @Past LocalDate dateOfBirth,
        @Pattern(regexp = "^$|^[+]?[0-9 ()-]{7,20}$") String phone,
        @Size(max = 255) String address,
        @Email @Size(max = 254) String email) {
}
