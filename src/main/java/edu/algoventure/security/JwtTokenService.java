package edu.algoventure.security;

import edu.algoventure.dto.response.AccountResponse;
import edu.algoventure.dto.response.GameTokenResponse;
import edu.algoventure.enums.UserRole;
import edu.algoventure.enums.UserStatus;
import edu.algoventure.exception.AccountStatusException;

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
        UserStatus status = UserStatus.fromValue(account.status());
        if (!status.allowsAuthentication()) throw new AccountStatusException(status);
        UserRole role = UserRole.fromValue(account.role());

        Instant now = Instant.now();
        Instant expiresAt = now.plus(TOKEN_LIFETIME_HOURS, ChronoUnit.HOURS);

        JwtClaimsSet claims = JwtClaimsSet.builder()
                .issuer("algoventure")
                .issuedAt(now)
                .expiresAt(expiresAt)
                .subject(account.email())
                .claim("userId", account.id())
                .claim(AUTH_VERSION_CLAIM, Long.toString(account.getAuthVersion()))
                .claim("role", role.value())
                .claim("status", account.status())
                .build();

        String token = encoder.encode(JwtEncoderParameters.from(claims)).getTokenValue();

        return new GameTokenResponse(account.id(), account.email(), account.name(), role.name(),
                token, "Bearer", TOKEN_LIFETIME_HOURS * 3600 * 1000L, expiresAt.toEpochMilli());
    }

}
