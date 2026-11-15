package edu.algoventure.dto.request;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import edu.algoventure.security.UsernamePolicy;
import com.fasterxml.jackson.annotation.JsonIgnore;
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
public class LoginRequest {
<<<<<<< Updated upstream
    @NotBlank
    @Email
    @Size(max = 254)
    private String email;
    @NotBlank
    @Size(max = 100)
    private String password;

    public void setEmail(String email) {
        this.email = email == null ? null : email.trim();
    }
=======
  @Email @Size(max=254) private String email;
  @Pattern(regexp = UsernamePolicy.PATTERN, message = UsernamePolicy.MESSAGE) private String username;
  @NotBlank @Size(max=100) private String password;

  public void setEmail(String email) {
    this.email = email == null ? null : email.trim();
  }

  public void setUsername(String username) {
    this.username = username == null ? null : username.strip();
  }

  @AssertTrue(message = "Hãy nhập một email hoặc tên đăng nhập.")
  @JsonIgnore
  public boolean isIdentifierProvided() {
    return (email != null && !email.isBlank()) != (username != null && !username.isBlank());
  }

  public String identifier() {
    return username != null && !username.isBlank() ? username : email;
  }
>>>>>>> Stashed changes
}
