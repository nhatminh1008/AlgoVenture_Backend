package edu.algoventure.account;

import edu.algoventure.security.JwtTokenService;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequiredArgsConstructor
public class AccountStreamController {
    private final JdbcTemplate jdbc;

    public record Ticket(UUID ticket) {
        @Override public String toString() { return "Single-use game ticket"; }
    }

    // ClassroomSecurity already checks the bearer, role, status and authVersion.
    @PostMapping("/api/game/me/account-ticket")
    public ResponseEntity<Ticket> ticket(JwtAuthenticationToken auth) {
        var jwt = auth.getToken();
        var id = UUID.randomUUID();
        int inserted = jdbc.update("""
                INSERT INTO game_stream_tickets(id,account_id,auth_version,expires_at,token_until)
                SELECT ?,id,auth_version,now()+interval '30 seconds',to_timestamp(?)
                FROM app_users WHERE id=? AND status=0 AND auth_version=? AND to_timestamp(?)>now()
                """, id, jwt.getExpiresAt().getEpochSecond(), jwt.getClaimAsString("userId"),
                Long.parseLong(jwt.getClaimAsString(JwtTokenService.AUTH_VERSION_CLAIM)), jwt.getExpiresAt().getEpochSecond());
        return inserted == 1 ? ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(new Ticket(id))
                : ResponseEntity.status(401).build();
    }
}
