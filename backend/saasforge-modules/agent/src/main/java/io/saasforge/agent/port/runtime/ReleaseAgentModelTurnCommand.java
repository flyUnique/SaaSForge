package io.saasforge.agent.port.runtime;

import io.saasforge.agent.core.scope.AgentRuntimeScope;
import io.saasforge.agent.core.support.AgentContracts;
import io.saasforge.security.SecurityContext;

import java.util.Objects;

public record ReleaseAgentModelTurnCommand(
        SecurityContext context,
        AgentRuntimeScope scope,
        Long runId,
        Long stepId,
        String reservationKey,
        String reasonCode,
        String idempotencyKey
) {
    public ReleaseAgentModelTurnCommand {
        Objects.requireNonNull(context, "context must not be null");
        Objects.requireNonNull(scope, "scope must not be null");
        runId = AgentContracts.requirePositiveId(runId, "runId");
        stepId = AgentContracts.requirePositiveId(stepId, "stepId");
        reservationKey = AgentContracts.requireNonBlank(reservationKey, "reservationKey");
        reasonCode = AgentContracts.requireNonBlank(reasonCode, "reasonCode");
        idempotencyKey = AgentContracts.requireNonBlank(idempotencyKey, "idempotencyKey");
    }
}
