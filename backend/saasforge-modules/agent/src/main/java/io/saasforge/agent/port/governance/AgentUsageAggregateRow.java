package io.saasforge.agent.port.governance;

import io.saasforge.agent.core.budget.AgentBudgetUnit;
import io.saasforge.agent.core.capability.AgentCapabilityRef;
import io.saasforge.agent.core.support.AgentContracts;

import java.math.BigDecimal;
import java.util.Objects;

public record AgentUsageAggregateRow(
        Long definitionId,
        AgentCapabilityRef capabilityRef,
        String usageCode,
        AgentBudgetUnit budgetUnit,
        BigDecimal totalAmount,
        long entryCount
) {
    public AgentUsageAggregateRow {
        if (definitionId != null) {
            definitionId = AgentContracts.requirePositiveId(definitionId, "definitionId");
        }
        usageCode = AgentContracts.requireNonBlank(usageCode, "usageCode");
        Objects.requireNonNull(budgetUnit, "budgetUnit must not be null");
        totalAmount = AgentContracts.requireNonNegative(totalAmount, "totalAmount");
        entryCount = AgentContracts.requirePositive(entryCount, "entryCount");
    }
}
