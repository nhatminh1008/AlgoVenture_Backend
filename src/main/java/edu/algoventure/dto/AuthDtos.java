package edu.algoventure.dto;

import jakarta.servlet.http.*;
import jakarta.validation.constraints.*;
import java.util.*;
import org.springframework.security.authentication.*;
import org.springframework.security.web.csrf.*;
import org.springframework.web.bind.annotation.*;

public final class AuthDtos {
  private AuthDtos() {}

  public record Login(@NotBlank @Email String email, @NotBlank @Size(max = 100) String password) {}
}
