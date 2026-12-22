package io.saasforge.agent.application.runtime;

import io.saasforge.agent.core.budget.AgentBudgetReservation;
import io.saasforge.agent.core.budget.AgentBudgetReservationScope;
import io.saasforge.agent.core.budget.AgentBudgetReservationStatus;
import io.saasforge.agent.core.budget.AgentBudgetUnit;
import io.saasforge.agent.core.budget.AgentUsageDelta;
import io.saasforge.agent.core.budget.AgentUsageLedgerEntry;
import io.saasforge.agent.core.support.AgentContracts;
import io.saasforge.agent.port.governance.AgentBudgetRepository;
import io.saasforge.agent.port.runtime.AgentNativeModelReservation;
import io.saasforge.agent.port.runtime.AgentRuntimeGovernancePort;
import io.saasforge.agent.port.runtime.AgentUsageSettlement;
import io.saasforge.agent.port.runtime.ReleaseAgentModelTurnCommand;
import io.saasforge.agent.port.runtime.ReserveAgentNativeModelCall;
import io.saasforge.agent.port.runtime.SettleAgentModelTurnCommand;

import org.springframework.transaction.support.TransactionOperations;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.util.EnumMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.function.Supplier;

public final class DefaultAgentRuntimeGovernanceService implements AgentRuntimeGovernancePort {

    private static final List<AgentBudgetUnit> MODEL_TURN_RESERVATION_UNITS =
            List.of(
                    AgentBudgetUnit.MODEL_TURN,
                    AgentBudgetUnit.INPUT_TOKEN,
                    AgentBudgetUnit.OUTPUT_TOKEN,
                    AgentBudgetUnit.WALL_CLOCK_MILLISECOND,
                    AgentBudgetUnit.OUTPUT_BYTE);

    private final AgentBudgetRepository budgets;
    private final TransactionOperations transactions;
    private final Supplier<Long> idSupplier;
    private final Clock clock;
    private final EffectiveAgentPolicyResolver policies;
    private final AgentRuntimeBudgetGuard budgetGuard;

    public DefaultAgentRuntimeGovernanceService(
            AgentBudgetRepository budgets,
            TransactionOperations transactions,
            Supplier<Long> idSupplier,
            Clock clock) {
        this(budgets, transactions, idSupplier, clock, null, null);
    }

    public DefaultAgentRuntimeGovernanceService(
            AgentBudgetRepository budgets,
            TransactionOperations transactions,
            Supplier<Long> idSupplier,
            Clock clock,
            EffectiveAgentPolicyResolver policies,
            AgentRuntimeBudgetGuard budgetGuard) {
        this.policies = policies;
        this.budgetGuard = budgetGuard;
        this.budgets = Objects.requireNonNull(budgets, "budgets must not be null");
        this.transactions = Objects.requireNonNull(transactions, "transactions must not be null");
        this.idSupplier = Objects.requireNonNull(idSupplier, "idSupplier must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
    }

    @Override
    public AgentNativeModelReservation reserveNativeModelCall(ReserveAgentNativeModelCall command) {
        Objects.requireNonNull(command, "command");
        if (policies == null || budgetGuard == null)
            throw new AgentRuntimePolicyException("AGENT_NATIVE_GOVERNANCE_UNAVAILABLE");
        if (!command.context().appId().equals(command.run().scope().sourceAppId())
                || !command.context().tenantId().equals(command.run().scope().tenantId()))
            throw new SecurityException("AGENT_SCOPE_IDENTITY_MISMATCH");
        return transactions.execute(
                status -> {
                    var scope = command.run().scope();
                    var runId = command.run().id();
                    var effective = policies.resolve(scope, command.release(), null);
                    var remaining =
                            budgetGuard.remaining(
                                    scope, runId, effective, command.reservationKey());
                    if (!budgets.findReservationGroupForUpdate(
                                    scope, runId, command.reservationKey())
                            .isEmpty())
                        throw new AgentRuntimePolicyException("AGENT_MODEL_OUTCOME_UNKNOWN");
                    EnumMap<AgentBudgetUnit, BigDecimal> amounts =
                            new EnumMap<>(AgentBudgetUnit.class);
                    for (var unit : MODEL_TURN_RESERVATION_UNITS) {
                        var available = remaining.get(unit);
                        if (available.signum() <= 0)
                            throw new AgentRuntimePolicyException("AGENT_USAGE_LIMIT_EXCEEDED");
                        amounts.put(unit, available);
                    }
                    amounts.put(AgentBudgetUnit.MODEL_TURN, BigDecimal.ONE);
                    amounts.compute(
                            AgentBudgetUnit.INPUT_TOKEN,
                            (unit, value) ->
                                    value.min(BigDecimal.valueOf(command.profileMaxInputTokens())));
                    amounts.compute(
                            AgentBudgetUnit.OUTPUT_TOKEN,
                            (unit, value) ->
                                    value.min(
                                            BigDecimal.valueOf(command.profileMaxOutputTokens())));
                    if (BigDecimal.valueOf(command.inputTokenEstimate())
                                    .compareTo(amounts.get(AgentBudgetUnit.INPUT_TOKEN))
                            > 0)
                        throw new AgentRuntimePolicyException("AGENT_CONTEXT_LIMIT_EXCEEDED");
                    var policyDeadline =
                            command.run().createdAt().plusMillis(effective.maxWallClockMillis());
                    var deadline =
                            command.run().deadlineAt().isBefore(policyDeadline)
                                    ? command.run().deadlineAt()
                                    : policyDeadline;
                    long untilDeadline =
                            java.time.Duration.between(clock.instant(), deadline).toMillis();
                    long timeout =
                            Math.min(
                                    untilDeadline,
                                    amounts.get(AgentBudgetUnit.WALL_CLOCK_MILLISECOND)
                                            .longValueExact());
                    if (timeout <= 0) throw new AgentRuntimePolicyException("AGENT_RUN_TIMEOUT");
                    amounts.put(
                            AgentBudgetUnit.WALL_CLOCK_MILLISECOND, BigDecimal.valueOf(timeout));
                    var now = clock.instant();
                    amounts.forEach(
                            (unit, amount) ->
                                    budgets.insertReservation(
                                            AgentBudgetReservation.reserve(
                                                    idSupplier.get(),
                                                    scope,
                                                    runId,
                                                    AgentBudgetReservationScope.MODEL_TURN,
                                                    command.observationId(),
                                                    command.reservationKey(),
                                                    unit,
                                                    amount,
                                                    now)));
                    return new AgentNativeModelReservation(
                            command.reservationKey(),
                            amounts.get(AgentBudgetUnit.OUTPUT_TOKEN).intValueExact(),
                            amounts.get(AgentBudgetUnit.OUTPUT_BYTE).longValueExact(),
                            timeout);
                });
    }

    @Override
    public AgentUsageSettlement settleModelTurn(SettleAgentModelTurnCommand command) {
        SettleAgentModelTurnCommand requiredCommand =
                Objects.requireNonNull(command, "command must not be null");
        return Objects.requireNonNull(
                transactions.execute(
                        status ->
                                settleModelTurnInTransaction(
                                        io.saasforge.agent.port.runtime.AgentMeasuredModelUsage
                                                .from(requiredCommand))));
    }

    @Override
    public AgentUsageSettlement reconcileModelTurn(
            io.saasforge.agent.port.runtime.AgentMeasuredModelUsage evidence) {
        return Objects.requireNonNull(
                transactions.execute(status -> settleModelTurnInTransaction(evidence)));
    }

    @Override
    public boolean admitModelTurnDispatch(ReleaseAgentModelTurnCommand command, boolean streaming) {
        return Boolean.TRUE.equals(
                transactions.execute(
                        status -> {
                            var rows =
                                    budgets.findReservationGroupForUpdate(
                                            command.scope(),
                                            command.runId(),
                                            command.reservationKey());
                            if (rows.isEmpty()
                                    || rows.stream()
                                            .anyMatch(
                                                    r ->
                                                            r.status()
                                                                    != AgentBudgetReservationStatus
                                                                            .RESERVED)) {
                                return false;
                            }
                            if (streaming) {
                                for (var reservation : rows) {
                                    if (!budgets.updateReservationIfVersionMatches(
                                            reservation.holdUncertain(clock.instant()),
                                            reservation.versionNo())) {
                                        throw new IllegalStateException(
                                                "agent uncertainty hold lost race");
                                    }
                                }
                            }
                            return true;
                        }));
    }

    @Override
    public void holdUncertainModelTurn(ReleaseAgentModelTurnCommand command) {
        if (!admitModelTurnDispatch(command, true)) {
            throw new AgentRuntimePolicyException("AGENT_MODEL_OUTCOME_UNKNOWN");
        }
    }

    @Override
    public void releaseModelTurn(ReleaseAgentModelTurnCommand command) {
        ReleaseAgentModelTurnCommand requiredCommand =
                Objects.requireNonNull(command, "command must not be null");
        transactions.execute(
                status -> {
                    releaseModelTurnInTransaction(requiredCommand);
                    return null;
                });
    }

    private AgentUsageSettlement settleModelTurnInTransaction(
            io.saasforge.agent.port.runtime.AgentMeasuredModelUsage command) {
        List<AgentBudgetReservation> reservations =
                budgets.findReservationGroupForUpdate(
                        command.scope(), command.runId(), command.reservationKey());
        if (reservations.isEmpty()) {
            throw new IllegalStateException(
                    "agent model turn reservation group not found: " + command.reservationKey());
        }
        if (reservations.stream()
                .anyMatch(
                        r ->
                                !r.scopeRefId().equals(command.stepId())
                                        || r.reservationScope()
                                                != AgentBudgetReservationScope.MODEL_TURN)) {
            throw new IllegalArgumentException("model usage reservation scope mismatch");
        }
        Instant now = clock.instant();
        LinkedHashSet<AgentBudgetUnit> overrunUnits = new LinkedHashSet<>();
        for (AgentBudgetReservation reservation : reservations) {
            if (reservation.status() == AgentBudgetReservationStatus.UNCERTAIN
                    && !command.measuredUnits().contains(reservation.budgetUnit())) {
                continue;
            }
            BigDecimal consumedAmount = consumedAmount(command.actualUsage(), reservation);
            AgentBudgetReservation settled = settleReservation(reservation, consumedAmount, now);
            if (settled != reservation) {
                if (!budgets.updateReservationIfVersionMatches(settled, reservation.versionNo())) {
                    throw new IllegalStateException(
                            "agent budget reservation update lost the persistence race");
                }
                if (consumedAmount.signum() > 0) {
                    budgets.appendUsage(
                            new AgentUsageLedgerEntry(
                                    idSupplier.get(),
                                    command.scope(),
                                    command.runId(),
                                    reservation.id(),
                                    usageCode(command, reservation.budgetUnit()),
                                    reservation.budgetUnit(),
                                    consumedAmount,
                                    now));
                }
            }
            if (settled.consumedAmount().compareTo(settled.reservedAmount()) > 0) {
                overrunUnits.add(settled.budgetUnit());
            }
        }
        return new AgentUsageSettlement(command.actualUsage(), overrunUnits);
    }

    private static AgentBudgetReservation settleReservation(
            AgentBudgetReservation reservation, BigDecimal consumedAmount, Instant now) {
        if (reservation.status() == AgentBudgetReservationStatus.SETTLED) {
            return reservation;
        }
        if (reservation.status() == AgentBudgetReservationStatus.RELEASED) {
            return reservation;
        }
        return reservation.settle(consumedAmount, now);
    }

    private static BigDecimal consumedAmount(
            AgentUsageDelta usage, AgentBudgetReservation reservation) {
        return usage.amounts().getOrDefault(reservation.budgetUnit(), BigDecimal.ZERO);
    }

    private static String usageCode(
            io.saasforge.agent.port.runtime.AgentMeasuredModelUsage command,
            AgentBudgetUnit unit) {
        return AgentContracts.requireNonBlank(command.idempotencyKey(), "idempotencyKey")
                + ":"
                + unit.name();
    }

    private void releaseModelTurnInTransaction(ReleaseAgentModelTurnCommand command) {
        List<AgentBudgetReservation> reservations =
                budgets.findReservationGroupForUpdate(
                        command.scope(), command.runId(), command.reservationKey());
        Instant now = clock.instant();
        for (AgentBudgetReservation reservation : reservations) {
            if (reservation.status() != AgentBudgetReservationStatus.RESERVED) {
                continue;
            }
            AgentBudgetReservation released = reservation.release(now);
            if (!budgets.updateReservationIfVersionMatches(released, reservation.versionNo())) {
                throw new IllegalStateException(
                        "agent budget reservation update lost the persistence race");
            }
        }
    }
}
