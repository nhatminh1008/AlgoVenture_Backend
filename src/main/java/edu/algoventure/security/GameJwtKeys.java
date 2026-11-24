package edu.algoventure.security;

import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.AclEntry;
import java.nio.file.attribute.AclEntryPermission;
import java.nio.file.attribute.AclEntryType;
import java.nio.file.attribute.AclFileAttributeView;
import java.nio.file.attribute.PosixFileAttributeView;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.interfaces.RSAPrivateCrtKey;
import java.security.spec.PKCS8EncodedKeySpec;
import java.security.spec.RSAPublicKeySpec;
import java.util.Base64;
import java.util.EnumSet;
import java.util.List;

public final class GameJwtKeys {
    private GameJwtKeys() {}

    public static KeyPair load(String configuredFile, Path localDirectory) throws IOException, GeneralSecurityException {
        if (!configuredFile.isBlank()) return read(Path.of(configuredFile));
        return localKey(localDirectory);
    }

    // The JVM monitor covers several application contexts. The file lock covers other processes.
    private static synchronized KeyPair localKey(Path directory) throws IOException, GeneralSecurityException {
        Files.createDirectories(directory);
        Path target = directory.resolve("game-jwt.pk8");
        try (var channel = FileChannel.open(directory.resolve("game-jwt.lock"),
                StandardOpenOption.CREATE, StandardOpenOption.WRITE);
             var lock = channel.lock()) {
            if (Files.exists(target)) return read(target);
            var generator = KeyPairGenerator.getInstance("RSA");
            generator.initialize(2048);
            KeyPair keys = generator.generateKeyPair();
            Path temporary = Files.createTempFile(directory, ".game-jwt-", ".tmp");
            try {
                restrictToOwner(temporary);
                Files.write(temporary, keys.getPrivate().getEncoded(), StandardOpenOption.WRITE, StandardOpenOption.SYNC);
                Files.move(temporary, target, StandardCopyOption.ATOMIC_MOVE);
            } finally {
                Files.deleteIfExists(temporary);
            }
            return keys;
        }
    }

    private static void restrictToOwner(Path file) throws IOException {
        var posix = Files.getFileAttributeView(file, PosixFileAttributeView.class);
        if (posix != null) {
            posix.setPermissions(PosixFilePermissions.fromString("rw-------"));
            return;
        }
        var acl = Files.getFileAttributeView(file, AclFileAttributeView.class);
        if (acl == null) throw new IOException("The local JWT key requires a filesystem with owner permissions.");
        var owner = AclEntry.newBuilder().setType(AclEntryType.ALLOW).setPrincipal(acl.getOwner())
                .setPermissions(EnumSet.allOf(AclEntryPermission.class)).build();
        acl.setAcl(List.of(owner));
    }

    private static KeyPair read(Path file) throws IOException, GeneralSecurityException {
        byte[] encoded = Files.readAllBytes(file);
        if (encoded.length > 0 && encoded[0] == '-') {
            String pem = new String(encoded, StandardCharsets.US_ASCII).strip();
            String begin = "-----BEGIN PRIVATE KEY-----", end = "-----END PRIVATE KEY-----";
            if (!pem.startsWith(begin) || !pem.endsWith(end)) throw new IOException("Expected a PKCS#8 private key.");
            return fromBase64(pem.substring(begin.length(), pem.length() - end.length()).replaceAll("\\s", ""));
        }
        return fromDer(encoded);
    }

    public static KeyPair fromBase64(String value) throws GeneralSecurityException {
        try {
            return fromDer(Base64.getDecoder().decode(value.strip()));
        } catch (IllegalArgumentException ex) {
            throw new GeneralSecurityException("Expected a Base64-encoded PKCS#8 signing key.", ex);
        }
    }

    private static KeyPair fromDer(byte[] encoded) throws GeneralSecurityException {
        var factory = KeyFactory.getInstance("RSA");
        var privateKey = factory.generatePrivate(new PKCS8EncodedKeySpec(encoded));
        if (!(privateKey instanceof RSAPrivateCrtKey rsa) || rsa.getModulus().bitLength() < 2048)
            throw new GeneralSecurityException("The game JWT signing key must be an RSA key of at least 2048 bits.");
        var publicKey = factory.generatePublic(new RSAPublicKeySpec(rsa.getModulus(), rsa.getPublicExponent()));
        return new KeyPair(publicKey, privateKey);
    }
}
