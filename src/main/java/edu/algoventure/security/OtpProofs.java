package edu.algoventure.security;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.HexFormat;
import java.util.Locale;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

public final class OtpProofs {
    private static final SecureRandom RANDOM = new SecureRandom();
    private final SecretKeySpec key;

    public OtpProofs(String encodedKey, String property) {
        if (encodedKey.isBlank()) {
            key = null;
        } else {
            byte[] decoded = Base64.getDecoder().decode(encodedKey.strip());
            if (decoded.length < 32) {
                throw new IllegalArgumentException(property + " requires at least 32 Base64-encoded bytes.");
            }
            key = new SecretKeySpec(decoded, "HmacSHA256");
        }
    }

    public boolean enabled() {
        return key != null;
    }

    public Code issue(String context, String previousMac) {
        String value;
        String mac;
        do {
            value = String.format(Locale.ROOT, "%06d", RANDOM.nextInt(1_000_000));
            mac = mac(context, value);
        } while (previousMac != null && matches(previousMac, mac));
        return new Code(value, mac);
    }

    public String mac(String context, String otp) {
        try {
            var mac = Mac.getInstance("HmacSHA256");
            mac.init(key);
            return HexFormat.of().formatHex(mac.doFinal((context + ":" + otp).getBytes(StandardCharsets.UTF_8)));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("HMAC-SHA-256 is unavailable.", e);
        }
    }

    public static String newToken() {
        byte[] bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    public static String hash(String value) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException("SHA-256 is unavailable.", e);
        }
    }

    public static boolean matches(String expected, String actual) {
        return MessageDigest.isEqual(expected.getBytes(StandardCharsets.US_ASCII),
                actual.getBytes(StandardCharsets.US_ASCII));
    }

    public record Code(String value, String mac) {
        @Override
        public String toString() {
            return "OTP proof";
        }
    }
}
