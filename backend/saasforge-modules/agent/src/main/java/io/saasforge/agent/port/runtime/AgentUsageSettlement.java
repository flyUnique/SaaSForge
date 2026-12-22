package io.saasforge.agent.port.runtime;

import io.saasforge.agent.core.budget.AgentBudgetUnit;
import io.saasforge.agent.core.budget.AgentUsageDelta;

import java.util.Objects;
import java.util.Set;

public record AgentUsageSettlement(
        AgentUsageDelta actualUsage,
        Set<AgentBudgetUnit> overrunUnits
) {
    public AgentUsageSettlement {
        Objects.requireNonNull(actualUsage, "actualUsage must not be null");
        Objects.requireNonNull(overrunUnits, "overrunUnits must not be null");
        overrunUnits.forEach(unit -> Objects.requireNonNull(unit, "overrunUnits must not contain null"));
        overrunUnits = Set.copyOf(overrunUnits);
    }

    public boolean overrun() {
        return !overrunUnits.isEmpty();
    }
}
