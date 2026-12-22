package io.saasforge.agent.application.runtime;

import io.saasforge.agent.core.budget.AgentBudgetReservation;
import io.saasforge.agent.core.budget.AgentBudgetReservationScope;
import io.saasforge.agent.core.budget.AgentBudgetReservationStatus;
import io.saasforge.agent.core.budget.AgentBudgetUnit;
import io.saasforge.agent.core.budget.AgentUsageLedgerEntry;
import io.saasforge.agent.core.policy.AgentPolicyContent;
import io.saasforge.agent.core.run.AgentRun;
import io.saasforge.agent.core.run.AgentRunStatus;
import io.saasforge.agent.core.scope.AgentRuntimeScope;
import io.saasforge.agent.port.governance.AgentBudgetRepository;
import io.saasforge.agent.port.runtime.AgentRunRepository;

import org.springframework.transaction.support.TransactionOperations;

import java.math.BigDecimal;
import java.time.Clock;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Supplier;

/** Serializes budget decisions on the owning run, including reservations whose external outcome is unknown. */
public final class AgentRuntimeBudgetGuard {
    private final AgentBudgetRepository budgets;
    private final AgentRunRepository runs;
    private final TransactionOperations transactions;
    private final Supplier<Long> ids;
    private final Clock clock;

    public AgentRuntimeBudgetGuard(AgentBudgetRepository budgets, AgentRunRepository runs,
            TransactionOperations transactions, Supplier<Long> ids, Clock clock) {
        this.budgets = Objects.requireNonNull(budgets);
        this.runs = Objects.requireNonNull(runs);
        this.transactions = Objects.requireNonNull(transactions);
        this.ids = Objects.requireNonNull(ids);
        this.clock = Objects.requireNonNull(clock);
    }

    /** Must be called inside the admission transaction before reading tool state. */
    public AgentRun lockRun(AgentRuntimeScope scope, Long runId) {
        return runs.findByIdForUpdate(scope, runId)
                .orElseThrow(() -> new AgentRuntimePolicyException("AGENT_RUN_NOT_FOUND"));
    }

    public Map<AgentBudgetUnit, BigDecimal> remaining(AgentRuntimeScope scope, Long runId,
            AgentPolicyContent policy, String ownReservationKey) {
        AgentRun run = lockRun(scope, runId);
        if (run.status() != AgentRunStatus.RUNNING && run.status() != AgentRunStatus.QUEUED) {
            throw new AgentRuntimePolicyException("AGENT_RUN_NOT_EXECUTABLE");
        }
        if (!policy.executionEnabled()) {
            throw new AgentRuntimePolicyException("AGENT_EXECUTION_DISABLED");
        }
        if (!clock.instant().isBefore(run.deadlineAt())
                || !clock.instant().isBefore(run.createdAt().plusMillis(policy.maxWallClockMillis()))) {
            throw new AgentRuntimePolicyException("AGENT_RUN_TIMEOUT");
        }
        Map<AgentBudgetUnit, BigDecimal> used = new EnumMap<>(AgentBudgetUnit.class);
        used.putAll(budgets.committedAmounts(scope, runId));
        budgets.findReservationGroupForUpdate(scope, runId, ownReservationKey).stream()
                .filter(r -> r.status() != AgentBudgetReservationStatus.RELEASED
                        && r.status() != AgentBudgetReservationStatus.UNCERTAIN)
                .forEach(r -> used.merge(r.budgetUnit(), (r.status() == AgentBudgetReservationStatus.RESERVED
                        ? r.reservedAmount() : r.consumedAmount()).negate(), BigDecimal::add));
        Map<AgentBudgetUnit, BigDecimal> limits = limits(policy);
        limits.replaceAll(
                (unit, limit) -> limit.subtract(used.getOrDefault(unit, BigDecimal.ZERO)));
        return limits;
    }

    public boolean exceedsBudget(AgentRuntimeScope scope, Long runId, AgentPolicyContent policy) {
        var used = budgets.committedAmounts(scope, runId);
        return limits(policy).entrySet().stream()
                .anyMatch(
                        limit ->
                                used.getOrDefault(limit.getKey(), BigDecimal.ZERO)
                                                .compareTo(limit.getValue())
                                        > 0);
    }

    private static Map<AgentBudgetUnit, BigDecimal> limits(AgentPolicyContent policy) {
        Map<AgentBudgetUnit, BigDecimal> limits = new EnumMap<>(AgentBudgetUnit.class);
        limits.put(AgentBudgetUnit.MODEL_TURN, BigDecimal.valueOf(policy.maxModelTurns()));
        limits.put(AgentBudgetUnit.TOOL_CALL, BigDecimal.valueOf(policy.maxToolCalls()));
        limits.put(AgentBudgetUnit.WRITE_ACTION, BigDecimal.valueOf(policy.maxWriteActions()));
        limits.put(AgentBudgetUnit.INPUT_TOKEN, BigDecimal.valueOf(policy.maxInputTokens()));
        limits.put(AgentBudgetUnit.OUTPUT_TOKEN, BigDecimal.valueOf(policy.maxOutputTokens()));
        limits.put(AgentBudgetUnit.OUTPUT_BYTE, BigDecimal.valueOf(policy.maxOutputBytes()));
        limits.put(AgentBudgetUnit.WALL_CLOCK_MILLISECOND, BigDecimal.valueOf(policy.maxWallClockMillis()));
        return limits;
    }

    public void reserveTool(AgentRuntimeScope scope, Long runId, Long toolCallId, AgentPolicyContent policy) {
        transactions.execute(
                status -> {
                    reserveToolInTransaction(scope, runId, toolCallId, policy);
                    return null;
                });
    }

    /**
     * Caller owns the admission transaction. Policy checks finish before any reservation is
     * written.
     */
    public void reserveToolInTransaction(
            AgentRuntimeScope scope, Long runId, Long toolCallId, AgentPolicyContent policy) {
            String key = toolReservationKey(toolCallId);
            Map<AgentBudgetUnit, BigDecimal> remaining = remaining(scope, runId, policy, key);
            List<AgentBudgetUnit> units = policy.minimumRiskLevel().rank() > 0
                    ? List.of(AgentBudgetUnit.TOOL_CALL, AgentBudgetUnit.WRITE_ACTION) : List.of(AgentBudgetUnit.TOOL_CALL);
            for (AgentBudgetUnit unit : units) {
                if (remaining.get(unit).compareTo(BigDecimal.ONE) < 0) {
                    throw new AgentRuntimePolicyException("AGENT_USAGE_LIMIT_EXCEEDED");
                }
            }
            var existing = budgets.findReservationGroupForUpdate(scope, runId, key);
            if (!existing.isEmpty()) {
                throw new AgentRuntimePolicyException("AGENT_TOOL_OUTCOME_UNKNOWN");
            }
            for (AgentBudgetUnit unit : units) {
                AgentBudgetReservation reservation = AgentBudgetReservation.reserve(ids.get(), scope, runId,
                        AgentBudgetReservationScope.TOOL_CALL, toolCallId, key, unit, BigDecimal.ONE, clock.instant());
                budgets.insertReservation(reservation);
                // A dispatched attempt consumes an action even if its outcome becomes unknown or the run is cancelled.
                AgentBudgetReservation dispatched = reservation.settle(BigDecimal.ONE, clock.instant());
                if (!budgets.updateReservationIfVersionMatches(dispatched, reservation.versionNo())) {
                throw new IllegalStateException(
                        "agent dispatch budget settlement lost the persistence race");
                }
            budgets.appendUsage(
                    new AgentUsageLedgerEntry(
                            ids.get(),
                            scope,
                            runId,
                            reservation.id(),
                            "tool:" + toolCallId + ":" + unit.name(),
                            unit,
                            BigDecimal.ONE,
                            clock.instant()));
            }
    }

    /** Caller holds the Run lock and commits the receipt in the same transaction. */
    public void recordNativeToolUsage(
            AgentRuntimeScope scope,
            Long runId,
            Long toolId,
            io.saasforge.agent.core.budget.AgentUsageDelta usage) {
        AgentToolUsageAccounting.record(
                budgets,
                ids,
                scope,
                runId,
                toolId,
                "tool:" + toolId + ":native",
                usage,
                clock.instant());
    }

    public static String toolReservationKey(Long toolCallId) {
        return "tool:" + toolCallId + ":dispatch";
    }
}
