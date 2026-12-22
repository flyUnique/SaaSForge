package io.saasforge.agent.port.governance;

import io.saasforge.agent.core.capability.AgentCapabilityRef;
import io.saasforge.agent.core.support.AgentContracts;

import java.time.Instant;
import java.util.Objects;

public record AgentUsageAggregateQuery(
        Instant occurredFromInclusive,
        Instant occurredToExclusive,
        Long definitionId,
        AgentCapabilityRef capabilityRef,
        int limit
) {
    public AgentUsageAggregateQuery {
        Objects.requireNonNull(occurredFromInclusive, "occurredFromInclusive must not be null");
        Objects.requireNonNull(occurredToExclusive, "occurredToExclusive must not be null");
        if (!occurredFromInclusive.isBefore(occurredToExclusive)) {
            throw new IllegalArgumentException("occurred time range must be half-open and positive");
        }
        if (definitionId != null) {
            definitionId = AgentContracts.requirePositiveId(definitionId, "definitionId");
        }
        if (limit < 1 || limit > 500) {
            throw new IllegalArgumentException("limit must be between 1 and 500");
        }
    }
}
