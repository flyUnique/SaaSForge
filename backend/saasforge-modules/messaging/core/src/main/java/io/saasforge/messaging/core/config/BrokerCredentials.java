package io.saasforge.messaging.core.config;

import java.util.Objects;

public record BrokerCredentials(MessagingCredentialKind kind, String principal, String secret) {
    public BrokerCredentials {
        Objects.requireNonNull(kind, "credential kind is required");
        if (kind == MessagingCredentialKind.NONE) {
            if (principal != null || secret != null) throw new IllegalArgumentException("NONE credentials cannot contain a secret");
        } else {
            principal = MessagingConfigValues.text(principal, 1024, "credential principal");
            if (secret == null || secret.isEmpty() || secret.length() > 16384) throw new IllegalArgumentException("credential secret is required");
        }
    }
    public BrokerCredentials(String kind, String principal, String secret) {
        this(MessagingCredentialKind.valueOf(kind), principal, secret);
    }
    public static BrokerCredentials none() { return new BrokerCredentials(MessagingCredentialKind.NONE, null, null); }
    @Override public String toString() { return "BrokerCredentials[" + kind + ",redacted]"; }
}
