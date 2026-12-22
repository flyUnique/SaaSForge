package io.saasforge.agent.port.runtime;

import io.saasforge.agent.core.budget.AgentUsageDelta;
import io.saasforge.agent.core.scope.AgentRuntimeScope;
import io.saasforge.agent.core.support.AgentContracts;
import io.saasforge.security.SecurityContext;

import java.util.Objects;

public record SettleAgentModelTurnCommand(
        SecurityContext context,
        AgentRuntimeScope scope,
        Long runId,
        Long stepId,
        String reservationKey,
        Long invocationId,
        AgentUsageDelta actualUsage,
        String idempotencyKey,
        java.util.Set<io.saasforge.agent.core.budget.AgentBudgetUnit> measuredUnits
) {
    public SettleAgentModelTurnCommand(SecurityContext context, AgentRuntimeScope scope, Long runId, Long stepId,
            String reservationKey, Long invocationId, AgentUsageDelta actualUsage, String idempotencyKey) {
        this(context, scope, runId, stepId, reservationKey, invocationId, actualUsage, idempotencyKey,
                java.util.EnumSet.allOf(io.saasforge.agent.core.budget.AgentBudgetUnit.class));
    }
    public SettleAgentModelTurnCommand {
        Objects.requireNonNull(context, "context must not be null");
        Objects.requireNonNull(scope, "scope must not be null");
        runId = AgentContracts.requirePositiveId(runId, "runId");
        stepId = AgentContracts.requirePositiveId(stepId, "stepId");
        reservationKey = AgentContracts.requireNonBlank(reservationKey, "reservationKey");
        invocationId = AgentContracts.requirePositiveId(invocationId, "invocationId");
        Objects.requireNonNull(actualUsage, "actualUsage must not be null");
        measuredUnits = java.util.Set.copyOf(measuredUnits);
        if (!measuredUnits.containsAll(actualUsage.amounts().keySet())) { throw new IllegalArgumentException("usage requires measured units"); }
        idempotencyKey = AgentContracts.requireNonBlank(idempotencyKey, "idempotencyKey");
    }
}
