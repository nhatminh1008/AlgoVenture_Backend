package edu.algoventure.dto.request;

import jakarta.validation.constraints.Past;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.time.LocalDate;

public record AccountProfileFields(
        @Past LocalDate dateOfBirth,
        @Pattern(regexp = "^$|^[+]?[0-9 ()-]{7,20}$") String phone,
        @Size(max = 255) String address) {
}
