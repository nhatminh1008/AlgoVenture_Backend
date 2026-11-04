package edu.algoventure.dto;

import jakarta.validation.constraints.*;
import java.util.*;
import org.springframework.security.authentication.*;
import org.springframework.web.bind.annotation.*;

public final class GameAuthDtos {
  private GameAuthDtos() {}

  public record Register(@NotBlank @Email @Size(max=254) String email, @NotBlank @Size(min=6,max=72) String password, @NotBlank @Size(max=100) String fullName) {
    public Register { if(email!=null) email=email.trim(); }
  }

  public record Login(@NotBlank @Email @Size(max=254) String email, @NotBlank @Size(max=100) String password) {
    public Login { if(email!=null) email=email.trim(); }
  }
}
