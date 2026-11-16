package edu.algoventure.controller;

import edu.algoventure.dto.request.PasswordResetEmailRequest;
import edu.algoventure.dto.request.PasswordResetOtpRequest;
import edu.algoventure.dto.request.PasswordResetRequest;
import edu.algoventure.service.PasswordResetOtpService;
import edu.algoventure.service.PasswordResetService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/auth")
@ConditionalOnProperty(name = "app.auth.password-reset.enabled", havingValue = "true")
@RequiredArgsConstructor
public class PasswordResetController {
    private final PasswordResetService passwords;
    private final PasswordResetOtpService otps;

    // Yêu cầu gửi liên kết đặt lại mật khẩu qua email.
    @PostMapping("/password-reset-requests")
    public ResponseEntity<Accepted> request(@Valid @RequestBody PasswordResetEmailRequest request) {
        passwords.request(request.email());
        return ResponseEntity.accepted().cacheControl(CacheControl.noStore())
                .body(new Accepted("Nếu tài khoản có thể đặt lại mật khẩu, hướng dẫn sẽ được gửi qua email."));
    }

    // Yêu cầu gửi hoặc gửi lại mã OTP đặt lại mật khẩu.
    @PostMapping({"/password-reset-otp-requests", "/password-reset-otp-resends"})
    public ResponseEntity<Accepted> requestOtp(@Valid @RequestBody PasswordResetEmailRequest body,
                                               HttpServletRequest request) {
        otps.request(body.email(), request.getRemoteAddr());
        return ResponseEntity.accepted().cacheControl(CacheControl.noStore())
                .body(new Accepted("Nếu tài khoản có thể đặt lại mật khẩu, mã xác thực sẽ được gửi qua email."));
    }

    // Xác minh OTP và nhận token đặt lại mật khẩu.
    @PostMapping("/password-reset-otp-verifications")
    public ResponseEntity<PasswordResetOtpService.Verified> verifyOtp(@Valid @RequestBody PasswordResetOtpRequest body,
                                                                      HttpServletRequest request) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(otps.verify(body.email(), body.otp(), request.getRemoteAddr()));
    }

    // Đặt mật khẩu mới bằng token hợp lệ.
    @PostMapping("/password-resets")
    public ResponseEntity<Void> reset(@Valid @RequestBody PasswordResetRequest request) {
        passwords.reset(request.token(), request.newPassword());
        return ResponseEntity.noContent().cacheControl(CacheControl.noStore()).build();
    }

    public record Accepted(String message) {
    }
}
