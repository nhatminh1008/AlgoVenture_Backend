package edu.algoventure.dto.request;

import edu.algoventure.security.PasswordPolicy;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Getter
@Setter
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class RegisterLearnerRequest {
    @NotBlank
    @Email
    @Size(max = 254)
    private String email;
    @NotBlank
    @Size(min = PasswordPolicy.LEARNER_REGISTRATION_MIN, max = PasswordPolicy.BCRYPT_MAX_BYTES)
    private String password;
    @NotBlank
    @Size(max = 100)
    private String fullName;
    @Valid
    private GuestBubbleTrialRequest guestTrial;

    public void setEmail(String email) {
        this.email = email == null ? null : email.trim();
    }
}
