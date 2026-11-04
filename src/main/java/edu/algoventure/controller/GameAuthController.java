package edu.algoventure.controller;

import edu.algoventure.service.GameAuthService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.util.*;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.*;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import static edu.algoventure.dto.GameAuthDtos.*;

@RestController
@RequestMapping("/api/game/auth")
public class GameAuthController {
  private final GameAuthService service;

  public GameAuthController(GameAuthService service) { this.service = service; }

  @PostMapping("/register") @ResponseStatus(HttpStatus.CREATED)
  public Object register(@Valid @RequestBody Register body) {
    return service.register(body);
  }

  @PostMapping("/login") public Object login(@Valid @RequestBody Login body) {
    return service.login(body);
  }

  @GetMapping("/me") public Object me(Authentication auth) {
    return service.me(auth);
  }

  @PostMapping("/logout") @ResponseStatus(HttpStatus.NO_CONTENT)
  public void logout(@RequestHeader("Authorization") String authorization) {
    service.logout(authorization);
  }
}
