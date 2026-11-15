package edu.algoventure.config;

import java.net.URI;
import java.time.Duration;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties("app.auth.password-reset")
public record PasswordResetProperties(Duration ttl, String from, URI publicUrl) {
    public PasswordResetProperties {
        if (ttl.compareTo(Duration.ofMinutes(15)) < 0 || ttl.compareTo(Duration.ofMinutes(30)) > 0) {
            throw new IllegalArgumentException("Password reset TTL must be between 15 and 30 minutes.");
        }
    }
}
