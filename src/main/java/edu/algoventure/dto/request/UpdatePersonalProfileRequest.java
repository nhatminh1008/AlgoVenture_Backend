package edu.algoventure.dto.request;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Past;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.time.LocalDate;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class UpdatePersonalProfileRequest {
    @NotBlank
    @Email
    @Size(max = 254)
    private String email;
    @NotBlank
    @Size(max = 100)
    private String name;
    @Past
    private LocalDate dateOfBirth;
    @Pattern(regexp = "^$|^[+]?[0-9 ()-]{7,20}$")
    private String phone;
    @Size(max = 255)
    private String address;
    @Size(max = 24)
    private String displayName;
}
