package io.saasforge.agent.port.context;

import tools.jackson.databind.JsonNode;
import io.saasforge.agent.core.run.AgentRun;
import io.saasforge.agent.core.support.AgentContracts;

import java.time.Instant;
import java.util.Objects;

/** Exact immutable canonical output inside the Agent completion transaction. */
public record AgentAcceptedOutput(
        AgentRun run, Long modelObservationId, Long messageId, JsonNode output, Instant expiresAt) {
    public AgentAcceptedOutput {
        Objects.requireNonNull(run, "run must not be null");
        modelObservationId = AgentContracts.requirePositiveId(modelObservationId, "modelObservationId");
        messageId = AgentContracts.requirePositiveId(messageId, "messageId");
        output = Objects.requireNonNull(output, "output must not be null").deepCopy();
        Objects.requireNonNull(expiresAt, "expiresAt must not be null");
    }

    @Override
    public JsonNode output() {
        return output.deepCopy();
    }
}
