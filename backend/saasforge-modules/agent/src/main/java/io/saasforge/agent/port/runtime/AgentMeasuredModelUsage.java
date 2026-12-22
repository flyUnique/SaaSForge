package io.saasforge.agent.port.runtime;

import io.saasforge.agent.core.budget.AgentBudgetUnit;
import io.saasforge.agent.core.budget.AgentUsageDelta;
import io.saasforge.agent.core.scope.AgentRuntimeScope;
import io.saasforge.agent.core.support.AgentContracts;
import java.util.Set;

/** Technical reconciliation of persisted invocation evidence. No synthetic execution principal is introduced. */
public record AgentMeasuredModelUsage(AgentRuntimeScope scope, Long runId, Long stepId, String reservationKey,
        Long invocationId, AgentUsageDelta actualUsage, String idempotencyKey, Set<AgentBudgetUnit> measuredUnits) {
    public AgentMeasuredModelUsage {
        java.util.Objects.requireNonNull(scope); java.util.Objects.requireNonNull(actualUsage);
        AgentContracts.requirePositiveId(runId,"runId"); AgentContracts.requirePositiveId(stepId,"stepId");
        AgentContracts.requirePositiveId(invocationId,"invocationId"); AgentContracts.requireNonBlank(reservationKey,"reservationKey");
        AgentContracts.requireNonBlank(idempotencyKey,"idempotencyKey"); measuredUnits=Set.copyOf(measuredUnits);
        if(!measuredUnits.containsAll(actualUsage.amounts().keySet())) { throw new IllegalArgumentException("usage requires measured units"); }
    }
    public static AgentMeasuredModelUsage from(SettleAgentModelTurnCommand command) {
        return new AgentMeasuredModelUsage(command.scope(),command.runId(),command.stepId(),command.reservationKey(),
                command.invocationId(),command.actualUsage(),command.idempotencyKey(),command.measuredUnits());
    }
}
