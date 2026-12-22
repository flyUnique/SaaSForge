package io.saasforge.agent.core.run;

import io.saasforge.agent.core.scope.AgentRuntimeScope;
import io.saasforge.agent.core.support.AgentContracts;
import io.saasforge.security.PrincipalType;

import java.time.Instant;
import java.util.Objects;

/** Immutable acceptance fact. The requester remains on Run; this actor is the actual executor. */
public record AgentRunResult(
        Long id,
        AgentRuntimeScope scope,
        Long runId,
        Long finalMessageId,
        Long modelObservationId,
        Long sessionId,
        long stateRevision,
        String turnId,
        String finalDigest,
        Instant acceptedAt,
        PrincipalType acceptedByType,
        Long acceptedById,
        Long asyncJobId) {
    public AgentRunResult {
        Objects.requireNonNull(scope);
        Objects.requireNonNull(acceptedAt);
        Objects.requireNonNull(acceptedByType);
        for (Long value :
                java.util.List.of(
                        id, runId, finalMessageId, modelObservationId, sessionId, asyncJobId))
            AgentContracts.requirePositiveId(value, "result reference");
        if (stateRevision < 1) throw new IllegalArgumentException("AGENT_RESULT_REVISION_INVALID");
        turnId = AgentContracts.requireNonBlank(turnId, "turnId");
        finalDigest = AgentContracts.requireLowercaseHex64(finalDigest, "finalDigest");
        if (acceptedByType == PrincipalType.ANONYMOUS
                || (acceptedByType != PrincipalType.SYSTEM && acceptedById == null))
            throw new IllegalArgumentException("AGENT_RESULT_ACTOR_INVALID");
        if (acceptedById != null) AgentContracts.requirePositiveId(acceptedById, "acceptedById");
    }
}
