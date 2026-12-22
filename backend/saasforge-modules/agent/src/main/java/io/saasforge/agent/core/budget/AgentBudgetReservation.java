package io.saasforge.agent.core.budget;

import io.saasforge.agent.core.scope.AgentRuntimeScope;
import io.saasforge.agent.core.support.AgentContracts;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Objects;

public final class AgentBudgetReservation {

    private final Long id;
    private final AgentRuntimeScope scope;
    private final Long runId;
    private final AgentBudgetReservationScope reservationScope;
    private final Long scopeRefId;
    private final String reservationGroupKey;
    private final String idempotencyKey;
    private final AgentBudgetUnit budgetUnit;
    private final BigDecimal reservedAmount;
    private final BigDecimal consumedAmount;
    private final AgentBudgetReservationStatus status;
    private final Instant createdAt;
    private final Instant terminalAt;
    private final long versionNo;

    private AgentBudgetReservation(
            Long id,
            AgentRuntimeScope scope,
            Long runId,
            AgentBudgetReservationScope reservationScope,
            Long scopeRefId,
            String reservationGroupKey,
            String idempotencyKey,
            AgentBudgetUnit budgetUnit,
            BigDecimal reservedAmount,
            BigDecimal consumedAmount,
            AgentBudgetReservationStatus status,
            Instant createdAt,
            Instant terminalAt,
            long versionNo
    ) {
        this.id = AgentContracts.requirePositiveId(id, "id");
        this.scope = Objects.requireNonNull(scope, "scope must not be null");
        this.runId = AgentContracts.requirePositiveId(runId, "runId");
        this.reservationScope = Objects.requireNonNull(reservationScope, "reservationScope must not be null");
        this.scopeRefId = AgentContracts.requirePositiveId(scopeRefId, "scopeRefId");
        this.reservationGroupKey = AgentContracts.requireNonBlank(reservationGroupKey, "reservationGroupKey");
        this.budgetUnit = Objects.requireNonNull(budgetUnit, "budgetUnit must not be null");
        String expectedIdempotencyKey = this.reservationGroupKey + ":" + this.budgetUnit.name();
        this.idempotencyKey = AgentContracts.requireNonBlank(idempotencyKey, "idempotencyKey");
        if (!expectedIdempotencyKey.equals(this.idempotencyKey)) {
            throw new IllegalArgumentException("idempotencyKey must equal reservationGroupKey + ':' + budgetUnit");
        }
        this.reservedAmount = AgentContracts.requirePositive(reservedAmount, "amount");
        this.consumedAmount = AgentContracts.requireNonNegative(consumedAmount, "amount");
        this.status = Objects.requireNonNull(status, "status must not be null");
        this.createdAt = AgentContracts.requireInstant(createdAt, "createdAt");
        this.terminalAt = terminalAt == null ? null : AgentContracts.requireInstant(terminalAt, "terminalAt");
        this.versionNo = AgentContracts.requireNonNegative(versionNo, "versionNo");
        validateTerminalState();
    }

    public static AgentBudgetReservation reserve(
            Long id,
            AgentRuntimeScope scope,
            Long runId,
            AgentBudgetReservationScope reservationScope,
            Long scopeRefId,
            String reservationGroupKey,
            AgentBudgetUnit budgetUnit,
            BigDecimal amount,
            Instant createdAt
    ) {
        String normalizedGroupKey = AgentContracts.requireNonBlank(reservationGroupKey, "reservationGroupKey");
        Objects.requireNonNull(budgetUnit, "budgetUnit must not be null");
        return new AgentBudgetReservation(
                id,
                scope,
                runId,
                reservationScope,
                scopeRefId,
                normalizedGroupKey,
                normalizedGroupKey + ":" + budgetUnit.name(),
                budgetUnit,
                amount,
                BigDecimal.ZERO,
                AgentBudgetReservationStatus.RESERVED,
                createdAt,
                null,
                0L
        );
    }

    public static AgentBudgetReservation rehydrate(
            Long id,
            AgentRuntimeScope scope,
            Long runId,
            AgentBudgetReservationScope reservationScope,
            Long scopeRefId,
            String reservationGroupKey,
            String idempotencyKey,
            AgentBudgetUnit budgetUnit,
            BigDecimal reservedAmount,
            BigDecimal consumedAmount,
            AgentBudgetReservationStatus status,
            Instant createdAt,
            Instant terminalAt,
            long versionNo
    ) {
        return new AgentBudgetReservation(
                id,
                scope,
                runId,
                reservationScope,
                scopeRefId,
                reservationGroupKey,
                idempotencyKey,
                budgetUnit,
                reservedAmount,
                consumedAmount,
                status,
                createdAt,
                terminalAt,
                versionNo
        );
    }

    public AgentBudgetReservation renew(BigDecimal amount) {
        if (status == AgentBudgetReservationStatus.SETTLED || status == AgentBudgetReservationStatus.UNCERTAIN) {
            throw new IllegalStateException("cannot renew a settled budget reservation");
        }
        return new AgentBudgetReservation(id, scope, runId, reservationScope, scopeRefId, reservationGroupKey,
                idempotencyKey, budgetUnit, AgentContracts.requirePositive(amount, "amount"), BigDecimal.ZERO,
                AgentBudgetReservationStatus.RESERVED, createdAt, null, versionNo + 1L);
    }

    public AgentBudgetReservation settle(BigDecimal consumedAmount, Instant settledAt) {
        if (status != AgentBudgetReservationStatus.UNCERTAIN) { ensureStatus(AgentBudgetReservationStatus.RESERVED, "settle"); }
        return copy(
                AgentBudgetReservationStatus.SETTLED,
                AgentContracts.requireNonNegative(consumedAmount, "amount"),
                AgentContracts.requireInstant(settledAt, "settledAt")
        );
    }

    /** terminalAt records when uncertainty was declared, not external settlement confirmation. */
    public AgentBudgetReservation holdUncertain(Instant now) {
        ensureStatus(AgentBudgetReservationStatus.RESERVED, "hold uncertainty");
        return copy(AgentBudgetReservationStatus.UNCERTAIN, BigDecimal.ZERO, now);
    }

    public AgentBudgetReservation release(Instant releasedAt) {
        if (status == AgentBudgetReservationStatus.RELEASED) {
            return this;
        }
        ensureStatus(AgentBudgetReservationStatus.RESERVED, "release");
        return copy(AgentBudgetReservationStatus.RELEASED, consumedAmount, AgentContracts.requireInstant(releasedAt, "releasedAt"));
    }

    private AgentBudgetReservation copy(
            AgentBudgetReservationStatus nextStatus,
            BigDecimal nextConsumedAmount,
            Instant nextTerminalAt
    ) {
        return new AgentBudgetReservation(
                id,
                scope,
                runId,
                reservationScope,
                scopeRefId,
                reservationGroupKey,
                idempotencyKey,
                budgetUnit,
                reservedAmount,
                nextConsumedAmount,
                nextStatus,
                createdAt,
                nextTerminalAt,
                versionNo + 1L
        );
    }

    private void ensureStatus(AgentBudgetReservationStatus expected, String action) {
        if (status != expected) {
            throw new IllegalStateException("cannot " + action + " budget reservation from " + status);
        }
    }

    private void validateTerminalState() {
        if (status == AgentBudgetReservationStatus.RESERVED && terminalAt != null) {
            throw new IllegalArgumentException("reserved budget reservation must not contain terminalAt");
        }
        if (status != AgentBudgetReservationStatus.RESERVED && terminalAt == null) {
            throw new IllegalArgumentException("terminal budget reservation requires terminalAt");
        }
    }

    public Long id() {
        return id;
    }

    public AgentRuntimeScope scope() {
        return scope;
    }

    public Long runId() {
        return runId;
    }

    public AgentBudgetReservationScope reservationScope() {
        return reservationScope;
    }

    public Long scopeRefId() {
        return scopeRefId;
    }

    public String reservationGroupKey() {
        return reservationGroupKey;
    }

    public String idempotencyKey() {
        return idempotencyKey;
    }

    public AgentBudgetUnit budgetUnit() {
        return budgetUnit;
    }

    public BigDecimal reservedAmount() {
        return reservedAmount;
    }

    public BigDecimal consumedAmount() {
        return consumedAmount;
    }

    public AgentBudgetReservationStatus status() {
        return status;
    }

    public Instant createdAt() {
        return createdAt;
    }

    public Instant terminalAt() {
        return terminalAt;
    }

    public long versionNo() {
        return versionNo;
    }
}
