package io.saasforge.agent.core.payload;

import io.saasforge.agent.core.support.AgentContracts;

import java.time.Instant;

public final class AgentStoredPayload {

    private final String payload;
    private final String digest;
    private final Instant redactedAt;

    public AgentStoredPayload(String payload, String digest) {
        this(requirePayload(payload), AgentContracts.requireLowercaseHex64(digest, "digest"), null);
    }

    private AgentStoredPayload(String payload, String digest, Instant redactedAt) {
        this.payload = payload;
        this.digest = digest;
        this.redactedAt = redactedAt;
    }

    public static AgentStoredPayload redacted(String digest, Instant redactedAt) {
        return new AgentStoredPayload(
                null,
                AgentContracts.requireLowercaseHex64(digest, "digest"),
                AgentContracts.requireInstant(redactedAt, "redactedAt")
        );
    }

    public String payload() {
        return payload;
    }

    public String digest() {
        return digest;
    }

    public Instant redactedAt() {
        return redactedAt;
    }

    public boolean isRedacted() {
        return redactedAt != null;
    }

    private static String requirePayload(String value) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException("payload must not be blank");
        }
        return value;
    }
}
