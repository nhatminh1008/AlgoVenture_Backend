package edu.algoventure.security;

import edu.algoventure.dto.response.AccountResponse;
import edu.algoventure.dto.response.GameTokenResponse;
import edu.algoventure.enums.UserRole;
import edu.algoventure.enums.UserStatus;
import edu.algoventure.exception.ApplicationException;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.stereotype.Service;

@Service
public class JwtTokenService {
    private final JwtEncoder encoder;

    public static final long TOKEN_LIFETIME_HOURS = 8;
    public static final String AUTH_VERSION_CLAIM = "authVersion";

    public JwtTokenService(JwtEncoder encoder) {
        this.encoder = encoder;
    }

    public GameTokenResponse issueToken(AccountResponse account) {
        requireLearner(account);
        
        Instant now = Instant.now();
        Instant expiresAt = now.plus(TOKEN_LIFETIME_HOURS, ChronoUnit.HOURS);

        JwtClaimsSet claims = JwtClaimsSet.builder()
                .issuer("algoventure")
                .issuedAt(now)
                .expiresAt(expiresAt)
                .subject(account.email())
                .claim("userId", account.id())
                .claim(AUTH_VERSION_CLAIM, Long.toString(account.getAuthVersion()))
                .claim("role", account.role())
                .claim("status", account.status())
                .build();

        String token = encoder.encode(JwtEncoderParameters.from(claims)).getTokenValue();

        return new GameTokenResponse(account.id(), account.email(), account.name(), UserRole.LEARNER.name(),
                token, "Bearer", TOKEN_LIFETIME_HOURS * 3600 * 1000L, expiresAt.toEpochMilli());
    }

    public static void requireLearner(AccountResponse account) {
        if (!UserRole.LEARNER.value().equals(account.role()) || !account.status().equals(UserStatus.ACTIVE.value())) {
            throw ApplicationException.accessDenied("Tài khoản học viên không có quyền truy cập hoặc đã bị khóa.");
        }
    }
}
