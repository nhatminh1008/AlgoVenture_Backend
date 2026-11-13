package edu.algoventure.dto.request;

import edu.algoventure.enums.UserStatus;

import edu.algoventure.enums.UserRole;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.AllArgsConstructor;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
public class UpdateUserRequest {
    @NotBlank
    @Size(max = 100)
    private String name;
    @NotNull
private UserRole role;
    @NotNull
private UserStatus status;
    @Valid
    private AccountProfileFields profile;
}
