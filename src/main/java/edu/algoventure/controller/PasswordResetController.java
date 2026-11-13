package edu.algoventure.controller;

import edu.algoventure.dto.request.PasswordResetEmailRequest;
import edu.algoventure.dto.request.PasswordResetRequest;
import edu.algoventure.service.PasswordResetService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/auth")
@RequiredArgsConstructor
public class PasswordResetController {
  private final PasswordResetService passwords;

  @PostMapping("/password-reset-requests")
  public ResponseEntity<Accepted> request(@Valid @RequestBody PasswordResetEmailRequest request) {
    passwords.request(request.email());
    return ResponseEntity.accepted().cacheControl(CacheControl.noStore())
        .body(new Accepted("Nếu tài khoản có thể đặt lại mật khẩu, hướng dẫn sẽ được gửi qua email."));
  }

  @PostMapping("/password-resets")
  public ResponseEntity<Void> reset(@Valid @RequestBody PasswordResetRequest request) {
    passwords.reset(request.token(), request.newPassword());
    return ResponseEntity.noContent().cacheControl(CacheControl.noStore()).build();
  }

  public record Accepted(String message) {}
}
