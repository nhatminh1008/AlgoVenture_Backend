package edu.algoventure.security;

import java.util.UUID;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
public class RegistrationProofs {
    private final OtpProofs otpProofs;

    public RegistrationProofs(@Value("${app.auth.registration.otp-secret:}") String encodedKey) {
        otpProofs = new OtpProofs(encodedKey, "REGISTRATION_OTP_SECRET");
    }

    public boolean enabled() {
        return otpProofs.enabled();
    }

    public Proofs generate(UUID registrationId, String previousOtpMac) {
        var code = otpProofs.issue(registrationId.toString(), previousOtpMac);
        String token = OtpProofs.newToken();
        return new Proofs(code.value(), token, code.mac(), OtpProofs.hash(token));
    }

    public String otpMac(UUID registrationId, String otp) {
        return otpProofs.mac(registrationId.toString(), otp);
    }

    public record Proofs(String otp, String token, String otpMac, String linkHash) {
        @Override
        public String toString() {
            return "Registration proofs";
        }
    }
}
