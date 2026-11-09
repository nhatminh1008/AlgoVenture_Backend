package edu.algoventure.security;

import edu.algoventure.model.Account;
import edu.algoventure.model.UserStatus;
import edu.algoventure.repository.UserRepository;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.HashMap;
import java.util.Map;

@Service
public class JwtTokenService {
    private final JwtEncoder encoder;
    private final UserRepository users;

    public static final long TOKEN_LIFETIME_HOURS = 8;

    public JwtTokenService(JwtEncoder encoder, UserRepository users) {
        this.encoder = encoder;
        this.users = users;
    }

    public Map<String, Object> issueToken(Account account) {
        requireLearner(account);
        
        Instant now = Instant.now();
        Instant expiresAt = now.plus(TOKEN_LIFETIME_HOURS, ChronoUnit.HOURS);

        JwtClaimsSet claims = JwtClaimsSet.builder()
                .issuer("algoventure")
                .issuedAt(now)
                .expiresAt(expiresAt)
                .subject(account.email())
                .claim("userId", account.id())
                .claim("role", account.role())
                .claim("status", account.status())
                .build();

        String token = encoder.encode(JwtEncoderParameters.from(claims)).getTokenValue();

        Map<String, Object> response = new HashMap<>();
        response.put("userId", account.id());
        response.put("email", account.email());
        response.put("fullName", account.name());
        response.put("role", "LEARNER");
        response.put("token", token);
        response.put("tokenType", "Bearer");
        response.put("expiresIn", TOKEN_LIFETIME_HOURS * 3600 * 1000L);
        response.put("expiresAt", expiresAt.toEpochMilli());

        return response;
    }

    public static void requireLearner(Account account) {
        if (!account.role().equals("learner") || !account.status().equals(UserStatus.ACTIVE.value())) {
            throw new edu.algoventure.exception.ApiException(
                org.springframework.http.HttpStatus.FORBIDDEN,
                "Tài khoản học viên không có quyền truy cập hoặc đã bị khóa.");
        }
    }
}
