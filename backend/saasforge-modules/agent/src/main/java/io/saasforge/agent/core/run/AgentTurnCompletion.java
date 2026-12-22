package io.saasforge.agent.core.run;

import tools.jackson.databind.JsonNode;
import io.saasforge.agent.core.crypto.AgentCanonicalJson;
import io.saasforge.agent.core.scope.AgentRuntimeScope;
import io.saasforge.agent.core.support.AgentContracts;

import java.util.Objects;

/** Durable completed output; it carries no scheduling or next-action instruction. */
public record AgentTurnCompletion(
        AgentRuntimeScope scope,
        Long runId,
        Long sessionId,
        long stateRevision,
        long fence,
        String turnId,
        Long modelObservationId,
        JsonNode finalContent,
        String finalDigest,
        java.time.Instant expiresAt) {
    public AgentTurnCompletion {
        Objects.requireNonNull(scope);
        Objects.requireNonNull(expiresAt);
        runId = AgentContracts.requirePositiveId(runId, "runId");
        sessionId = AgentContracts.requirePositiveId(sessionId, "sessionId");
        modelObservationId =
                AgentContracts.requirePositiveId(modelObservationId, "modelObservationId");
        if (stateRevision < 1 || fence < 1)
            throw new IllegalArgumentException("AGENT_TURN_REVISION_INVALID");
        turnId = AgentContracts.requireNonBlank(turnId, "turnId");
        if (turnId.length() > 128) throw new IllegalArgumentException("AGENT_TURN_ID_INVALID");
        finalContent = Objects.requireNonNull(finalContent).deepCopy();
        if (!AgentCanonicalJson.sha256Hex(finalContent).equals(finalDigest))
            throw new IllegalArgumentException("AGENT_TURN_DIGEST_INVALID");
    }

    @Override
    public JsonNode finalContent() {
        return finalContent.deepCopy();
    }
}
