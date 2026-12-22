package io.saasforge.agent.core.budget;

import io.saasforge.agent.core.scope.AgentRuntimeScope;
import io.saasforge.agent.core.run.AgentExecutionPurpose;
import io.saasforge.agent.core.support.AgentContracts;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Objects;

public record AgentUsageLedgerEntry(
        Long id,
        AgentRuntimeScope scope,
        Long runId,
        Long reservationId,
        String usageCode,
        AgentBudgetUnit budgetUnit,
        BigDecimal amount,
        Instant occurredAt,
        AgentExecutionPurpose executionPurpose
) {
    public AgentUsageLedgerEntry(
            Long id,
            AgentRuntimeScope scope,
            Long runId,
            Long reservationId,
            String usageCode,
            AgentBudgetUnit budgetUnit,
            BigDecimal amount,
            Instant occurredAt
    ) {
        this(
                id, scope, runId, reservationId, usageCode, budgetUnit, amount, occurredAt,
                AgentExecutionPurpose.PRODUCTION
        );
    }

    public AgentUsageLedgerEntry {
        id = AgentContracts.requirePositiveId(id, "id");
        Objects.requireNonNull(scope, "scope must not be null");
        runId = AgentContracts.requirePositiveId(runId, "runId");
        reservationId = AgentContracts.requirePositiveId(reservationId, "reservationId");
        usageCode = AgentContracts.requireNonBlank(usageCode, "usageCode");
        Objects.requireNonNull(budgetUnit, "budgetUnit must not be null");
        amount = AgentContracts.requireNonNegative(amount, "amount");
        occurredAt = AgentContracts.requireInstant(occurredAt, "occurredAt");
        Objects.requireNonNull(executionPurpose, "executionPurpose must not be null");
    }
}
