package io.saasforge.agent.core.run;

import io.saasforge.agent.core.scope.AgentRuntimeScope;
import io.saasforge.agent.core.support.AgentContracts;

import java.time.Instant;
import java.util.Objects;
import java.util.Set;

/** An intact native suspension, including the exact requests awaiting external authorization. */
public record AgentTurnSuspension(
        AgentRuntimeScope scope,
        Long runId,
        Long sessionId,
        long stateRevision,
        long fence,
        Long modelObservationId,
        Set<String> pendingToolIds,
        Instant expiresAt) {
    public AgentTurnSuspension {
        Objects.requireNonNull(scope);
        Objects.requireNonNull(expiresAt);
        AgentContracts.requirePositiveId(runId, "runId");
        AgentContracts.requirePositiveId(sessionId, "sessionId");
        AgentContracts.requirePositiveId(modelObservationId, "modelObservationId");
        if (stateRevision < 1 || fence < 1)
            throw new IllegalArgumentException("AGENT_TURN_REVISION_INVALID");
        pendingToolIds = Set.copyOf(pendingToolIds);
        if (pendingToolIds.isEmpty()
                || pendingToolIds.size() > 1024
                || pendingToolIds.stream().anyMatch(id -> !id.matches("[\\x21-\\x7e]{1,256}")))
            throw new IllegalArgumentException("AGENT_PENDING_TOOL_ID_INVALID");
    }
}
