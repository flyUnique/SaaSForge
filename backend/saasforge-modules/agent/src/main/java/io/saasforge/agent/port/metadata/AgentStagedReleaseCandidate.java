package io.saasforge.agent.port.metadata;


import io.saasforge.metadata.MetadataOwner;

import java.time.Instant;
import java.util.Objects;

public record AgentStagedReleaseCandidate(MetadataOwner scope, Long releaseId, Instant createdAt) {
    public AgentStagedReleaseCandidate {
        scope = Objects.requireNonNull(scope, "scope must not be null");
        if (releaseId == null || releaseId <= 0L) {
            throw new IllegalArgumentException("releaseId must be positive");
        }
        createdAt = Objects.requireNonNull(createdAt, "createdAt must not be null");
    }
}
