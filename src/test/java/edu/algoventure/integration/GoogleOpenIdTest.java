package edu.algoventure.integration;

import static org.junit.jupiter.api.Assertions.*;

import edu.algoventure.exception.ApplicationException;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.security.oauth2.jwt.Jwt;

class GoogleOpenIdTest {
    private static final String AUDIENCE = "algoventure-client";
    private static final String NONCE = "fresh-login-nonce";

    @Test
    void acceptsVerifiedGmailAndAuthoritativeWorkspaceIdentity() {
        assertEquals(new GoogleOpenId.Identity("stable-subject", "person@gmail.com"),
                GoogleOpenId.verifiedIdentity(claims("Person@gmail.com", true, null, AUDIENCE), AUDIENCE, NONCE));
        assertEquals(new GoogleOpenId.Identity("stable-subject", "person@workspace.test"),
                GoogleOpenId.verifiedIdentity(claims("Person@Workspace.test", true, "workspace.test", AUDIENCE), AUDIENCE, NONCE));
    }

    @Test
    void rejectsUnverifiedExternalOrWrongAudienceAndNonce() {
        assertThrows(ApplicationException.class, () -> GoogleOpenId.verifiedIdentity(
                claims("person@gmail.com", false, null, AUDIENCE), AUDIENCE, NONCE));
        assertThrows(ApplicationException.class, () -> GoogleOpenId.verifiedIdentity(
                claims("person@public.test", true, null, AUDIENCE), AUDIENCE, NONCE));
        assertThrows(ApplicationException.class, () -> GoogleOpenId.verifiedIdentity(
                claims("person@gmail.com", true, null, "another-client"), AUDIENCE, NONCE));
        assertThrows(ApplicationException.class, () -> GoogleOpenId.verifiedIdentity(
                claims("person@gmail.com", true, null, AUDIENCE), AUDIENCE, "older-login"));
    }

    private static Jwt claims(String email, boolean verified, String hostedDomain, String aud) {
        var claims = Jwt.withTokenValue("fixture").header("alg", "RS256")
                .subject("stable-subject").audience(List.of(aud))
                .expiresAt(Instant.now().plusSeconds(30)).claim("email", email)
                .claim("email_verified", verified).claim("nonce", NONCE);
        if (hostedDomain != null) claims.claim("hd", hostedDomain);
        return claims.build();
    }
}
