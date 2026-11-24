package edu.algoventure.config;

import static org.junit.jupiter.api.Assertions.*;

import edu.algoventure.security.GameJwtKeys;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.attribute.AclFileAttributeView;
import java.nio.file.attribute.PosixFileAttributeView;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.GeneralSecurityException;
import java.security.PublicKey;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;

class GameJwtKeysTest {
    @TempDir Path directory;

    @Test void signedSessionSurvivesRestartAndWorksOnAReplicaWithAMountedKey() throws Exception {
        var config = new JwtConfig();
        var first = GameJwtKeys.load("", directory);
        var jwtFile = directory.resolve("game-jwt.pk8");
        var posix = Files.getFileAttributeView(jwtFile, PosixFileAttributeView.class);
        if (posix != null) {
            assertEquals(PosixFilePermissions.fromString("rw-------"), posix.readAttributes().permissions());
        } else {
            var acl = Files.getFileAttributeView(jwtFile, AclFileAttributeView.class);
            var owner = acl.getOwner();
            assertTrue(acl.getAcl().stream().allMatch(entry -> entry.principal().equals(owner)));
        }
        var claims = JwtClaimsSet.builder().subject("learner").expiresAt(Instant.now().plusSeconds(300)).build();
        var signed = config.jwtEncoder(first).encode(JwtEncoderParameters.from(claims));
        var restarted = GameJwtKeys.load("", directory);
        assertEquals("learner", config.jwtDecoder(restarted).decode(signed.getTokenValue()).getSubject());
        Path pem = directory.resolve("mounted-key.pem");
        Files.writeString(pem, "-----BEGIN PRIVATE KEY-----\n" + Base64.getMimeEncoder().encodeToString(
                first.getPrivate().getEncoded()) + "\n-----END PRIVATE KEY-----\n");
        Path replica = directory.resolve("replica");
        var second = GameJwtKeys.load(pem.toString(), replica);
        assertEquals("learner", config.jwtDecoder(second).decode(signed.getTokenValue()).getSubject());
        var refreshed = config.jwtEncoder(second).encode(JwtEncoderParameters.from(claims));
        assertEquals(signed.getHeaders().get("kid"), refreshed.getHeaders().get("kid"));
        assertFalse(Files.exists(replica));
    }

    @Test void hostedReplicasVerifyTheSameGameTokenWithoutLocalStorage() throws Exception {
        var first = GameJwtKeys.load("", directory);
        var secret = Base64.getEncoder().encodeToString(first.getPrivate().getEncoded());
        var replicaDirectory = directory.resolve("cloud");
        var config = new JwtConfig();
        var replica = config.keyPair("", secret, replicaDirectory);
        var claims = JwtClaimsSet.builder().subject("learner").build();
        var token = config.jwtEncoder(first).encode(JwtEncoderParameters.from(claims));
        assertEquals("learner", config.jwtDecoder(replica).decode(token.getTokenValue()).getSubject());
        assertFalse(Files.exists(replicaDirectory));
        assertThrows(GeneralSecurityException.class, () -> config.keyPair("", "invalid!", replicaDirectory));
        assertThrows(GeneralSecurityException.class, () -> config.keyPair("", "", replicaDirectory));
    }

    @Test void simultaneousFirstStartsUseOneSigningKey() throws Exception {
        var start = new CountDownLatch(1);
        try (var workers = Executors.newFixedThreadPool(6)) {
            var reads = new ArrayList<Future<PublicKey>>();
            for (int i = 0; i < 6; i++) {
                reads.add(workers.submit(() -> { start.await(); return GameJwtKeys.load("", directory).getPublic(); }));
            }
            start.countDown();
            var persisted = reads.getFirst().get();
            for (var read : reads) assertEquals(persisted, read.get());
        }
    }

    @Test void missingMountedOrCorruptExistingKeyFailsWithoutRotation() throws Exception {
        Path installed = directory.resolve("game-jwt.pk8");
        assertThrows(NoSuchFileException.class,
                () -> GameJwtKeys.load(directory.resolve("missing.pem").toString(), directory));
        assertFalse(Files.exists(installed));
        byte[] invalid = {1, 2, 3};
        Files.write(installed, invalid);
        assertThrows(GeneralSecurityException.class, () -> GameJwtKeys.load("", directory));
        assertArrayEquals(invalid, Files.readAllBytes(installed));
    }
}
