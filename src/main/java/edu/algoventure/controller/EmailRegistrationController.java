package edu.algoventure.controller;

import edu.algoventure.dto.request.RegistrationRequests;
import edu.algoventure.service.EmailRegistrationService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;

import java.util.UUID;

import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/auth/registrations")
@RequiredArgsConstructor
public class EmailRegistrationController {
    private final EmailRegistrationService registrations;

    // Bắt đầu xác minh email đăng ký bằng mã OTP.
    @PostMapping
    public ResponseEntity<EmailRegistrationService.Challenge> start(
            @Valid @RequestBody RegistrationRequests.Start body, HttpServletRequest request) {
        return ResponseEntity.accepted().cacheControl(CacheControl.noStore())
                .body(registrations.start(body.email(), request.getRemoteAddr()));
    }

    // Gửi lại mã OTP cho yêu cầu đăng ký hiện tại.
    @PostMapping("/{id}/resend")
    public ResponseEntity<EmailRegistrationService.Challenge> resend(@PathVariable UUID id, HttpServletRequest request) {
        return ResponseEntity.accepted().cacheControl(CacheControl.noStore())
                .body(registrations.resend(id, request.getRemoteAddr()));
    }

    // Xác minh mã OTP để tiếp tục đăng ký.
    @PostMapping("/verify")
    public ResponseEntity<EmailRegistrationService.Verified> verify(
            @Valid @RequestBody RegistrationRequests.Verify body, HttpServletRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED).cacheControl(CacheControl.noStore())
                .body(registrations.verify(body, request.getRemoteAddr()));
    }
}
