package io.saasforge.agent.core.run;

import tools.jackson.databind.JsonNode;
import io.saasforge.agent.core.scope.AgentRuntimeScope;
import io.saasforge.agent.core.support.AgentContracts;

import java.time.Instant;
import java.util.Objects;

public record AgentRunEvent(
        Long id,
        AgentRuntimeScope scope,
        Long runId,
        long sequence,
        String eventType,
        JsonNode safePayload,
        Instant createdAt
) {
    public AgentRunEvent {
        id = AgentContracts.requirePositiveId(id, "id");
        Objects.requireNonNull(scope, "scope must not be null");
        runId = AgentContracts.requirePositiveId(runId, "runId");
        sequence = AgentContracts.requirePositive(sequence, "sequence");
        eventType = AgentContracts.requireNonBlank(eventType, "eventType");
        Objects.requireNonNull(safePayload, "safePayload must not be null");
        safePayload = safePayload.deepCopy();
        createdAt = AgentContracts.requireInstant(createdAt, "createdAt");
    }

    @Override
    public String toString() {
        return "AgentRunEvent[id=" + id + ", scope=" + scope + ", runId=" + runId
                + ", sequence=" + sequence + ", eventType=" + eventType + ", createdAt=" + createdAt + "]";
    }

    @Override
    public JsonNode safePayload() {
        return safePayload.deepCopy();
    }
}
