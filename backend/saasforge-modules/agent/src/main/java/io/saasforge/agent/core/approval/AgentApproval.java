package io.saasforge.agent.core.approval;

import io.saasforge.agent.core.capability.AgentCapabilityRiskLevel;
import io.saasforge.agent.core.crypto.AgentPayloadDigest;
import io.saasforge.agent.core.payload.AgentStoredPayload;
import io.saasforge.agent.core.scope.AgentRuntimeScope;
import io.saasforge.agent.core.support.AgentContracts;

import java.time.Instant;
import java.util.Objects;

public final class AgentApproval {

    private final Long id;
    private final AgentRuntimeScope scope;
    private final Long runId;
    private final Long stepId;
    private final Long toolCallId;
    private final Long asyncJobId;
    private final AgentApprovalMode mode;
    private final AgentCapabilityRiskLevel riskLevel;
    private final AgentStoredPayload storedFrozenArguments;
    private final AgentPayloadDigest frozenArgumentFingerprint;
    private final AgentApprovalStatus status;
    private final int requiredDecisionCount;
    private final int acceptedDecisionCount;
    private final Instant expiresAt;
    private final Instant createdAt;
    private final Instant consumedAt;
    private final Instant terminalAt;
    private final long versionNo;

    private AgentApproval(
            Long id,
            AgentRuntimeScope scope,
            Long runId,
            Long stepId,
            Long toolCallId,
            Long asyncJobId,
            AgentApprovalMode mode,
            AgentCapabilityRiskLevel riskLevel,
            AgentStoredPayload storedFrozenArguments,
            AgentPayloadDigest frozenArgumentFingerprint,
            AgentApprovalStatus status,
            int requiredDecisionCount,
            int acceptedDecisionCount,
            Instant expiresAt,
            Instant createdAt,
            Instant consumedAt,
            Instant terminalAt,
            long versionNo
    ) {
        this.id = AgentContracts.requirePositiveId(id, "id");
        this.scope = Objects.requireNonNull(scope, "scope must not be null");
        this.runId = AgentContracts.requirePositiveId(runId, "runId");
        this.stepId = AgentContracts.requirePositiveId(stepId, "stepId");
        this.toolCallId = AgentContracts.requirePositiveId(toolCallId, "toolCallId");
        this.asyncJobId = AgentContracts.requirePositiveId(asyncJobId, "asyncJobId");
        this.mode = Objects.requireNonNull(mode, "mode must not be null");
        if (mode == AgentApprovalMode.NONE) {
            throw new IllegalArgumentException("AgentApprovalMode.NONE cannot create an approval row");
        }
        this.riskLevel = Objects.requireNonNull(riskLevel, "riskLevel must not be null");
        this.storedFrozenArguments = Objects.requireNonNull(storedFrozenArguments, "storedFrozenArguments must not be null");
        this.frozenArgumentFingerprint = Objects.requireNonNull(frozenArgumentFingerprint, "frozenArgumentFingerprint must not be null");
        this.status = Objects.requireNonNull(status, "status must not be null");
        this.requiredDecisionCount = AgentContracts.requirePositive(requiredDecisionCount, "requiredDecisionCount");
        this.acceptedDecisionCount = AgentContracts.requireNonNegative(acceptedDecisionCount, "acceptedDecisionCount");
        this.expiresAt = AgentContracts.requireInstant(expiresAt, "expiresAt");
        this.createdAt = AgentContracts.requireInstant(createdAt, "createdAt");
        if (!expiresAt.isAfter(createdAt)) {
            throw new IllegalArgumentException("expiresAt must be after createdAt");
        }
        this.consumedAt = consumedAt == null ? null : AgentContracts.requireInstant(consumedAt, "consumedAt");
        this.terminalAt = terminalAt == null ? null : AgentContracts.requireInstant(terminalAt, "terminalAt");
        this.versionNo = AgentContracts.requireNonNegative(versionNo, "versionNo");
        validateCountsAndStatus();
    }

    public static AgentApproval create(
            Long id,
            AgentRuntimeScope scope,
            Long runId,
            Long stepId,
            Long toolCallId,
            Long asyncJobId,
            AgentApprovalMode mode,
            AgentCapabilityRiskLevel riskLevel,
            AgentStoredPayload storedFrozenArguments,
            AgentPayloadDigest frozenArgumentFingerprint,
            Instant expiresAt,
            Instant createdAt
    ) {
        return new AgentApproval(
                id,
                scope,
                runId,
                stepId,
                toolCallId,
                asyncJobId,
                mode,
                riskLevel,
                storedFrozenArguments,
                frozenArgumentFingerprint,
                AgentApprovalStatus.PENDING,
                requiredDecisionCount(mode),
                0,
                expiresAt,
                createdAt,
                null,
                null,
                0L
        );
    }

    public static AgentApproval rehydrate(
            Long id,
            AgentRuntimeScope scope,
            Long runId,
            Long stepId,
            Long toolCallId,
            Long asyncJobId,
            AgentApprovalMode mode,
            AgentCapabilityRiskLevel riskLevel,
            AgentStoredPayload storedFrozenArguments,
            AgentPayloadDigest frozenArgumentFingerprint,
            AgentApprovalStatus status,
            int requiredDecisionCount,
            int acceptedDecisionCount,
            Instant expiresAt,
            Instant createdAt,
            Instant consumedAt,
            Instant terminalAt,
            long versionNo
    ) {
        return new AgentApproval(
                id,
                scope,
                runId,
                stepId,
                toolCallId,
                asyncJobId,
                mode,
                riskLevel,
                storedFrozenArguments,
                frozenArgumentFingerprint,
                status,
                requiredDecisionCount,
                acceptedDecisionCount,
                expiresAt,
                createdAt,
                consumedAt,
                terminalAt,
                versionNo
        );
    }

    public AgentApproval record(AgentApprovalDecision decision) {
        ensureStatus(AgentApprovalStatus.PENDING, "record decision");
        Objects.requireNonNull(decision, "decision must not be null");
        if (!scope.equals(decision.scope()) || !id.equals(decision.approvalId())) {
            throw new IllegalArgumentException("decision scope and approvalId must match approval");
        }
        if (decision.decisionSlot() > requiredDecisionCount) {
            throw new IllegalArgumentException("decisionSlot exceeds required decisions");
        }
        if (decision.value() == AgentApprovalDecisionValue.REJECT) {
            return copy(AgentApprovalStatus.REJECTED, acceptedDecisionCount, null, decision.decidedAt());
        }
        int nextAcceptedDecisionCount = acceptedDecisionCount + 1;
        AgentApprovalStatus nextStatus = nextAcceptedDecisionCount >= requiredDecisionCount
                ? AgentApprovalStatus.APPROVED
                : AgentApprovalStatus.PENDING;
        return copy(nextStatus, nextAcceptedDecisionCount, null, null);
    }

    public AgentApproval consume(Instant consumedAt) {
        ensureStatus(AgentApprovalStatus.APPROVED, "consume");
        Instant effectiveConsumedAt = AgentContracts.requireInstant(consumedAt, "consumedAt");
        return copy(AgentApprovalStatus.CONSUMED, acceptedDecisionCount, effectiveConsumedAt, effectiveConsumedAt);
    }

    public AgentApproval expire(Instant expiredAt) {
        ensureStatus(AgentApprovalStatus.PENDING, "expire");
        Instant effectiveExpiredAt = AgentContracts.requireInstant(expiredAt, "expiredAt");
        if (effectiveExpiredAt.isBefore(expiresAt)) {
            throw new IllegalStateException("approval has not expired");
        }
        return copy(AgentApprovalStatus.EXPIRED, acceptedDecisionCount, null, effectiveExpiredAt);
    }

    public AgentApproval cancel(Instant cancelledAt) {
        ensureStatus(AgentApprovalStatus.PENDING, "cancel");
        return copy(
                AgentApprovalStatus.CANCELLED,
                acceptedDecisionCount,
                null,
                AgentContracts.requireInstant(cancelledAt, "cancelledAt")
        );
    }

    private AgentApproval copy(
            AgentApprovalStatus nextStatus,
            int nextAcceptedDecisionCount,
            Instant nextConsumedAt,
            Instant nextTerminalAt
    ) {
        return new AgentApproval(
                id,
                scope,
                runId,
                stepId,
                toolCallId,
                asyncJobId,
                mode,
                riskLevel,
                storedFrozenArguments,
                frozenArgumentFingerprint,
                nextStatus,
                requiredDecisionCount,
                nextAcceptedDecisionCount,
                expiresAt,
                createdAt,
                nextConsumedAt,
                nextTerminalAt,
                versionNo + 1L
        );
    }

    private static int requiredDecisionCount(AgentApprovalMode mode) {
        if (mode == AgentApprovalMode.SINGLE) {
            return 1;
        }
        if (mode == AgentApprovalMode.DUAL) {
            return 2;
        }
        throw new IllegalArgumentException("AgentApprovalMode.NONE cannot create an approval row");
    }

    private void ensureStatus(AgentApprovalStatus expected, String action) {
        if (status != expected) {
            throw new IllegalStateException("cannot " + action + " approval from " + status);
        }
    }

    private void validateCountsAndStatus() {
        if (acceptedDecisionCount > requiredDecisionCount) {
            throw new IllegalArgumentException("acceptedDecisionCount exceeds requiredDecisionCount");
        }
        if (mode == AgentApprovalMode.SINGLE && requiredDecisionCount != 1) {
            throw new IllegalArgumentException("SINGLE approval requires one decision");
        }
        if (mode == AgentApprovalMode.DUAL && requiredDecisionCount != 2) {
            throw new IllegalArgumentException("DUAL approval requires two decisions");
        }
        if (status == AgentApprovalStatus.PENDING && acceptedDecisionCount >= requiredDecisionCount) {
            throw new IllegalArgumentException("PENDING approval cannot have enough accepted decisions");
        }
        if (status == AgentApprovalStatus.APPROVED && acceptedDecisionCount != requiredDecisionCount) {
            throw new IllegalArgumentException("APPROVED approval requires all decisions");
        }
        if (status == AgentApprovalStatus.CONSUMED && consumedAt == null) {
            throw new IllegalArgumentException("CONSUMED approval requires consumedAt");
        }
        if (isTerminal() && terminalAt == null) {
            throw new IllegalArgumentException("terminal approval requires terminalAt");
        }
    }

    private boolean isTerminal() {
        return status == AgentApprovalStatus.REJECTED
                || status == AgentApprovalStatus.EXPIRED
                || status == AgentApprovalStatus.CONSUMED
                || status == AgentApprovalStatus.CANCELLED;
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

    public Long stepId() {
        return stepId;
    }

    public Long toolCallId() {
        return toolCallId;
    }

    public Long asyncJobId() {
        return asyncJobId;
    }

    public AgentApprovalMode mode() {
        return mode;
    }

    public AgentCapabilityRiskLevel riskLevel() {
        return riskLevel;
    }

    public AgentStoredPayload storedFrozenArguments() {
        return storedFrozenArguments;
    }

    public AgentPayloadDigest frozenArgumentFingerprint() {
        return frozenArgumentFingerprint;
    }

    public AgentApprovalStatus status() {
        return status;
    }

    public int requiredDecisionCount() {
        return requiredDecisionCount;
    }

    public int acceptedDecisionCount() {
        return acceptedDecisionCount;
    }

    public Instant expiresAt() {
        return expiresAt;
    }

    public Instant createdAt() {
        return createdAt;
    }

    public Instant consumedAt() {
        return consumedAt;
    }

    public Instant terminalAt() {
        return terminalAt;
    }

    public long versionNo() {
        return versionNo;
    }
}
