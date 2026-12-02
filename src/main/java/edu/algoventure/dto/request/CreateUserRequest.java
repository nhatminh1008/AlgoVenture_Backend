package edu.algoventure.dto.request;

import edu.algoventure.enums.UserStatus;

import edu.algoventure.enums.UserRole;
import edu.algoventure.security.PasswordPolicy;
import edu.algoventure.security.UsernamePolicy;
import jakarta.validation.constraints.Pattern;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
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
public class CreateUserRequest {
    @NotBlank
    @Email
    @Size(max = 254)
    private String email;
    @Pattern(regexp = UsernamePolicy.PATTERN, message = UsernamePolicy.MESSAGE)
    private String username;
    @NotBlank
    @Size(max = 100)
    private String name;
    @NotNull
    private UserRole role;
    private UserStatus status;
    @NotBlank
    @Size(min = PasswordPolicy.ACCOUNT_PASSWORD_MIN, max = PasswordPolicy.BCRYPT_MAX_BYTES)
    private String password;
    @Valid
    private AccountProfileFields profile;

    @NotNull
    @Schema(requiredMode = Schema.RequiredMode.NOT_REQUIRED,
            description = "Required for Admin creation. New Instructor and Learner accounts are always Active.")
    public UserStatus getStatus() {
        return role == UserRole.INSTRUCTOR || role == UserRole.LEARNER ? UserStatus.ACTIVE : status;
    }
}
