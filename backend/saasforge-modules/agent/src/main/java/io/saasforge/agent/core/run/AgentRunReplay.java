package io.saasforge.agent.core.run;

import io.saasforge.agent.core.scope.AgentRuntimeScope;
import io.saasforge.agent.core.support.AgentContracts;
import io.saasforge.security.PrincipalType;

import java.time.Instant;
import java.util.Objects;

public record AgentRunReplay(
        Long id,
        AgentRuntimeScope scope,
        Long sourceRunId,
        Long replayRunId,
        AgentRunReplayMode mode,
        String idempotencyKey,
        PrincipalType requestedByType,
        Long requestedById,
        Instant createdAt
) {
    public AgentRunReplay {
        id = AgentContracts.requirePositiveId(id, "id");
        Objects.requireNonNull(scope, "scope must not be null");
        sourceRunId = AgentContracts.requirePositiveId(sourceRunId, "sourceRunId");
        replayRunId = AgentContracts.requirePositiveId(replayRunId, "replayRunId");
        if (sourceRunId.equals(replayRunId)) {
            throw new IllegalArgumentException("replay run must differ from source run");
        }
        Objects.requireNonNull(mode, "mode must not be null");
        idempotencyKey = AgentContracts.requireNonBlank(idempotencyKey, "idempotencyKey");
        Objects.requireNonNull(requestedByType, "requestedByType must not be null");
        requestedById = AgentContracts.requirePositiveId(requestedById, "requestedById");
        createdAt = AgentContracts.requireInstant(createdAt, "createdAt");
    }
}
