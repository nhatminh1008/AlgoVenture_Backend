package edu.algoventure.controller;

import edu.algoventure.model.Account;
import edu.algoventure.service.AuthService;
import jakarta.servlet.http.*;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.util.*;
import org.springframework.security.authentication.*;
import org.springframework.security.core.Authentication;
import org.springframework.security.web.csrf.*;
import org.springframework.web.bind.annotation.*;
import static edu.algoventure.dto.AuthDtos.*;

@RestController
@RequestMapping("/api")
public class AuthController {
  private final AuthService service;

  public AuthController(AuthService service) { this.service = service; }

  @GetMapping("/health")
  public Map<String, String> health() {
    return service.health();
  }

  @GetMapping("/auth/csrf")
  public Map<String, String> csrf(@io.swagger.v3.oas.annotations.Parameter(hidden = true) CsrfToken token) {
    return service.csrf(token);
  }

  @PostMapping("/auth/login")
  public Account login(
      @Valid @RequestBody Login body, HttpServletRequest request, HttpServletResponse response) {
    return service.login(body, request, response);
  }

  @GetMapping("/auth/me")
  public Account me(Authentication auth) {
    return service.me(auth);
  }
}
