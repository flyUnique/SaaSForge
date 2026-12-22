package io.saasforge.agent.core.context;

import io.saasforge.agent.core.support.AgentContracts;

import java.time.Instant;
import java.util.Objects;

/** Metadata only. Source bodies remain in the authorized authoritative store. */
public record AgentSourceReference(String kind, Long id, String version, Instant expiresAt) {
    public AgentSourceReference {
        kind = AgentContracts.requireNonBlank(kind, "kind");
        id = AgentContracts.requirePositiveId(id, "id");
        version = AgentContracts.requireNonBlank(version, "version");
        Objects.requireNonNull(expiresAt, "expiresAt");
        if (!kind.matches("[A-Z_]{1,64}") || version.length() > 160)
            throw new IllegalArgumentException("AGENT_SOURCE_REFERENCE_INVALID");
    }
}
