package io.saasforge.agent.application.runtime;

import io.saasforge.agent.core.budget.AgentBudgetReservation;
import io.saasforge.agent.core.budget.AgentBudgetReservationScope;
import io.saasforge.agent.core.budget.AgentBudgetUnit;
import io.saasforge.agent.core.budget.AgentUsageDelta;
import io.saasforge.agent.core.budget.AgentUsageLedgerEntry;
import io.saasforge.agent.core.scope.AgentRuntimeScope;
import io.saasforge.agent.port.governance.AgentBudgetRepository;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.function.Supplier;

/** Records actual usage under the owning Run lock, skipping units charged at dispatch. */
final class AgentToolUsageAccounting {
    private AgentToolUsageAccounting() {}

    static void record(
            AgentBudgetRepository budgets,
            Supplier<Long> ids,
            AgentRuntimeScope scope,
            Long runId,
            Long toolId,
            String groupKey,
            AgentUsageDelta usage,
            Instant now) {
        if (usage.amounts().isEmpty()) return;
        var dispatch =
                budgets.findReservationGroupForUpdate(
                        scope, runId, AgentRuntimeBudgetGuard.toolReservationKey(toolId));
        if (!budgets.findReservationGroupForUpdate(scope, runId, groupKey).isEmpty()) return;
        for (var unit : AgentBudgetUnit.values()) {
            if (dispatch.stream().anyMatch(reservation -> reservation.budgetUnit() == unit))
                continue;
            BigDecimal amount = usage.amounts().getOrDefault(unit, BigDecimal.ZERO);
            if (amount.signum() <= 0) continue;
            var reserved =
                    AgentBudgetReservation.reserve(
                            ids.get(),
                            scope,
                            runId,
                            AgentBudgetReservationScope.TOOL_CALL,
                            toolId,
                            groupKey,
                            unit,
                            amount,
                            now);
            budgets.insertReservation(reserved);
            var settled = reserved.settle(amount, now);
            if (!budgets.updateReservationIfVersionMatches(settled, reserved.versionNo())) {
                throw new AgentRuntimePolicyException("AGENT_TOOL_USAGE_CONFLICT");
            }
            budgets.appendUsage(
                    new AgentUsageLedgerEntry(
                            ids.get(),
                            scope,
                            runId,
                            reserved.id(),
                            "tool:" + toolId + ":" + unit.name(),
                            unit,
                            amount,
                            now));
        }
    }
}
