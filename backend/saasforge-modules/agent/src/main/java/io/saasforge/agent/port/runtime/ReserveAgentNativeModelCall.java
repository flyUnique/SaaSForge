package io.saasforge.agent.port.runtime;

import io.saasforge.agent.core.definition.AgentRelease;
import io.saasforge.agent.core.run.AgentRun;
import io.saasforge.agent.core.support.AgentContracts;
import io.saasforge.security.SecurityContext;

import java.util.Objects;

public record ReserveAgentNativeModelCall(
        SecurityContext context,
        AgentRun run,
        AgentRelease release,
        Long observationId,
        String reservationKey,
        long inputTokenEstimate,
        int profileMaxInputTokens,
        int profileMaxOutputTokens) {
    public ReserveAgentNativeModelCall {
        Objects.requireNonNull(context, "context");
        Objects.requireNonNull(run, "run");
        Objects.requireNonNull(release, "release");
        AgentContracts.requirePositiveId(observationId, "observationId");
        AgentContracts.requireNonBlank(reservationKey, "reservationKey");
        if (inputTokenEstimate < 0 || profileMaxInputTokens < 1 || profileMaxOutputTokens < 1)
            throw new IllegalArgumentException("AGENT_MODEL_LIMIT_INVALID");
    }
}
