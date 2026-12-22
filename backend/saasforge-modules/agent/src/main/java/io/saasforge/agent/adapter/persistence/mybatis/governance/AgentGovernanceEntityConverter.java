package io.saasforge.agent.adapter.persistence.mybatis.governance;

import io.saasforge.agent.core.approval.AgentApproval;
import io.saasforge.agent.core.approval.AgentApprovalDecision;
import io.saasforge.agent.core.approval.AgentApprovalDecisionValue;
import io.saasforge.agent.core.approval.AgentApprovalMode;
import io.saasforge.agent.core.approval.AgentApprovalStatus;
import io.saasforge.agent.core.budget.AgentBudgetReservation;
import io.saasforge.agent.core.budget.AgentBudgetReservationScope;
import io.saasforge.agent.core.budget.AgentBudgetReservationStatus;
import io.saasforge.agent.core.budget.AgentBudgetUnit;
import io.saasforge.agent.core.budget.AgentUsageLedgerEntry;
import io.saasforge.agent.core.run.AgentExecutionPurpose;
import io.saasforge.agent.core.capability.AgentCapabilityRef;
import io.saasforge.agent.core.capability.AgentCapabilityRiskLevel;
import io.saasforge.agent.core.crypto.AgentPayloadDigest;
import io.saasforge.agent.core.payload.AgentStoredPayload;
import io.saasforge.agent.core.scope.AgentRuntimeScope;
import io.saasforge.agent.port.governance.AgentApprovalExpiryCandidate;
import io.saasforge.agent.port.governance.AgentUsageAggregateRow;
import io.saasforge.security.PrincipalType;

import java.time.Instant;
import java.util.Objects;

public final class AgentGovernanceEntityConverter {

    private static final String EMPTY_OBJECT = "{}";

    public AgentApprovalEntity toApprovalEntity(AgentApproval approval) {
        AgentApproval aggregate = Objects.requireNonNull(approval, "approval must not be null");
        AgentApprovalEntity entity = new AgentApprovalEntity();
        entity.id = aggregate.id();
        applyScope(entity, aggregate.scope());
        entity.runId = aggregate.runId();
        entity.runStepId = aggregate.stepId();
        entity.toolCallId = aggregate.toolCallId();
        entity.approvalMode = aggregate.mode().name();
        entity.status = aggregate.status().name();
        entity.riskLevel = aggregate.riskLevel().name();
        entity.requiredDecisions = aggregate.requiredDecisionCount();
        entity.acceptedDecisions = aggregate.acceptedDecisionCount();
        applyFrozenArguments(entity, aggregate.storedFrozenArguments(), aggregate.expiresAt());
        entity.resourceType = null;
        entity.resourceId = null;
        entity.resourceVersion = null;
        entity.resourceDigest = null;
        entity.preconditionDigest = null;
        entity.policyPayload = EMPTY_OBJECT;
        entity.reasonCode = null;
        entity.safeReason = null;
        entity.expiresAt = aggregate.expiresAt();
        entity.decidedAt = aggregate.terminalAt();
        entity.consumedAt = aggregate.consumedAt();
        entity.createdAt = aggregate.createdAt();
        entity.updatedAt = lastApprovalActionAt(aggregate);
        entity.versionNo = aggregate.versionNo();
        entity.asyncJobId = aggregate.asyncJobId();
        return entity;
    }

    public AgentApproval toApproval(AgentApprovalEntity entity) {
        AgentApprovalEntity row = Objects.requireNonNull(entity, "entity must not be null");
        return AgentApproval.rehydrate(
                row.id,
                scope(row.tenantId, row.sourceAppId),
                row.runId,
                row.runStepId,
                row.toolCallId,
                row.asyncJobId,
                AgentApprovalMode.valueOf(row.approvalMode),
                AgentCapabilityRiskLevel.valueOf(row.riskLevel),
                storedFrozenArgumentsPayload(row),
                new AgentPayloadDigest(row.frozenArgumentsDigest),
                AgentApprovalStatus.valueOf(row.status),
                row.requiredDecisions,
                row.acceptedDecisions,
                row.expiresAt,
                row.createdAt,
                row.consumedAt,
                row.decidedAt,
                row.versionNo
        );
    }

    public AgentApprovalExpiryCandidate toApprovalExpiryCandidate(AgentApprovalEntity entity) {
        AgentApprovalEntity row = Objects.requireNonNull(entity, "entity must not be null");
        return new AgentApprovalExpiryCandidate(
                scope(row.tenantId, row.sourceAppId),
                row.id,
                row.runId,
                row.toolCallId,
                row.asyncJobId,
                row.expiresAt,
                row.versionNo
        );
    }

    public AgentApprovalDecisionEntity toDecisionEntity(AgentApprovalDecision decision) {
        AgentApprovalDecision aggregate = Objects.requireNonNull(decision, "decision must not be null");
        AgentApprovalDecisionEntity entity = new AgentApprovalDecisionEntity();
        entity.id = aggregate.id();
        entity.tenantId = aggregate.scope().tenantId();
        entity.sourceAppId = aggregate.scope().sourceAppId();
        entity.approvalId = aggregate.approvalId();
        entity.decisionEventId = aggregate.decisionEventId();
        entity.slotNo = aggregate.decisionSlot();
        entity.decision = aggregate.value().name();
        entity.decidedByType = aggregate.actorType().name();
        entity.decidedById = aggregate.actorId();
        entity.decisionDigest = aggregate.decisionDigest().digest();
        entity.safeReason = aggregate.safeReason();
        entity.createdAt = aggregate.decidedAt();
        entity.updatedAt = aggregate.decidedAt();
        return entity;
    }

    public AgentApprovalDecision toDecision(AgentApprovalDecisionEntity entity) {
        AgentApprovalDecisionEntity row = Objects.requireNonNull(entity, "entity must not be null");
        return new AgentApprovalDecision(
                row.id,
                scope(row.tenantId, row.sourceAppId),
                row.approvalId,
                row.decisionEventId,
                row.slotNo,
                AgentApprovalDecisionValue.valueOf(row.decision),
                PrincipalType.valueOf(row.decidedByType),
                row.decidedById,
                row.safeReason,
                new AgentPayloadDigest(row.decisionDigest),
                row.createdAt
        );
    }

    public AgentBudgetReservationEntity toReservationEntity(AgentBudgetReservation reservation) {
        AgentBudgetReservation aggregate = Objects.requireNonNull(reservation, "reservation must not be null");
        AgentBudgetReservationEntity entity = new AgentBudgetReservationEntity();
        entity.id = aggregate.id();
        applyScope(entity, aggregate.scope());
        entity.runId = aggregate.runId();
        entity.runStepId = runStepId(aggregate);
        entity.toolCallId = toolCallId(aggregate);
        entity.reservationScope = aggregate.reservationScope().name();
        entity.budgetCode = aggregate.budgetUnit().name();
        entity.budgetUnit = aggregate.budgetUnit().name();
        entity.reservedAmount = aggregate.reservedAmount();
        entity.consumedAmount = aggregate.consumedAmount();
        entity.reservationGroupKey = aggregate.reservationGroupKey();
        entity.idempotencyKey = aggregate.idempotencyKey();
        entity.status = aggregate.status().name();
        entity.settledAt = aggregate.terminalAt();
        entity.createdAt = aggregate.createdAt();
        entity.updatedAt = aggregate.terminalAt() == null ? aggregate.createdAt() : aggregate.terminalAt();
        entity.versionNo = aggregate.versionNo();
        return entity;
    }

    public AgentBudgetReservation toReservation(AgentBudgetReservationEntity entity) {
        AgentBudgetReservationEntity row = Objects.requireNonNull(entity, "entity must not be null");
        AgentBudgetReservationScope reservationScope = AgentBudgetReservationScope.valueOf(row.reservationScope);
        return AgentBudgetReservation.rehydrate(
                row.id,
                scope(row.tenantId, row.sourceAppId),
                row.runId,
                reservationScope,
                scopeRefId(row, reservationScope),
                row.reservationGroupKey,
                row.idempotencyKey,
                AgentBudgetUnit.valueOf(row.budgetUnit),
                row.reservedAmount,
                row.consumedAmount,
                AgentBudgetReservationStatus.valueOf(row.status),
                row.createdAt,
                row.settledAt,
                row.versionNo
        );
    }

    public AgentUsageLedgerEntity toUsageEntity(AgentUsageLedgerEntry entry) {
        AgentUsageLedgerEntry aggregate = Objects.requireNonNull(entry, "entry must not be null");
        AgentUsageLedgerEntity entity = new AgentUsageLedgerEntity();
        entity.id = aggregate.id();
        entity.tenantId = aggregate.scope().tenantId();
        entity.sourceAppId = aggregate.scope().sourceAppId();
        entity.runId = aggregate.runId();
        entity.executionPurpose = aggregate.executionPurpose().name();
        entity.reservationId = aggregate.reservationId();
        entity.runStepId = null;
        entity.toolCallId = null;
        entity.capabilityVersionId = null;
        entity.aiInvocationId = null;
        entity.usageCode = aggregate.usageCode();
        entity.budgetUnit = aggregate.budgetUnit().name();
        entity.amount = aggregate.amount();
        entity.idempotencyKey = "usage:" + aggregate.id();
        entity.safeMetadata = EMPTY_OBJECT;
        entity.occurredAt = aggregate.occurredAt();
        entity.createdAt = aggregate.occurredAt();
        entity.updatedAt = aggregate.occurredAt();
        return entity;
    }

    public AgentUsageLedgerEntry toUsage(AgentUsageLedgerEntity entity) {
        AgentUsageLedgerEntity row = Objects.requireNonNull(entity, "entity must not be null");
        return new AgentUsageLedgerEntry(
                row.id,
                scope(row.tenantId, row.sourceAppId),
                row.runId,
                row.reservationId,
                row.usageCode,
                AgentBudgetUnit.valueOf(row.budgetUnit),
                row.amount,
                row.occurredAt,
                AgentExecutionPurpose.valueOf(row.executionPurpose)
        );
    }

    public AgentUsageAggregateRow toAggregateRow(AgentUsageAggregateRowEntity entity) {
        AgentUsageAggregateRowEntity row = Objects.requireNonNull(entity, "entity must not be null");
        AgentCapabilityRef capabilityRef = row.capabilityCode == null
                ? null
                : AgentCapabilityRef.of(row.capabilityCode, row.capabilityVersion);
        return new AgentUsageAggregateRow(
                row.definitionId,
                capabilityRef,
                row.usageCode,
                AgentBudgetUnit.valueOf(row.budgetUnit),
                row.totalAmount,
                row.entryCount
        );
    }

    private static void applyScope(AgentApprovalEntity entity, AgentRuntimeScope scope) {
        entity.tenantId = scope.tenantId();
        entity.sourceAppId = scope.sourceAppId();
    }

    private static void applyScope(AgentBudgetReservationEntity entity, AgentRuntimeScope scope) {
        entity.tenantId = scope.tenantId();
        entity.sourceAppId = scope.sourceAppId();
    }

    private static AgentRuntimeScope scope(Long tenantId, Long sourceAppId) {
        return new AgentRuntimeScope(tenantId, sourceAppId);
    }

    private static void applyFrozenArguments(
            AgentApprovalEntity entity,
            AgentStoredPayload payload,
            Instant retentionExpiresAt
    ) {
        entity.frozenArgumentsDigest = payload.digest();
        entity.frozenArgumentsRetentionExpiresAt = retentionExpiresAt;
        entity.frozenArgumentsRedactedAt = payload.redactedAt();
        entity.frozenArgumentsPayload = payload.isRedacted() ? null : payload.payload();
    }

    private static AgentStoredPayload storedFrozenArgumentsPayload(AgentApprovalEntity row) {
        if (row.frozenArgumentsRedactedAt != null) {
            return AgentStoredPayload.redacted(row.frozenArgumentsDigest,
                    row.frozenArgumentsRedactedAt
            );
        }
        return new AgentStoredPayload(row.frozenArgumentsPayload, row.frozenArgumentsDigest);
    }

    private static Long runStepId(AgentBudgetReservation reservation) {
        return reservation.reservationScope() == AgentBudgetReservationScope.MODEL_TURN
                ? reservation.scopeRefId()
                : null;
    }

    private static Long toolCallId(AgentBudgetReservation reservation) {
        return reservation.reservationScope() == AgentBudgetReservationScope.TOOL_CALL
                ? reservation.scopeRefId()
                : null;
    }

    private static Long scopeRefId(
            AgentBudgetReservationEntity row,
            AgentBudgetReservationScope reservationScope
    ) {
        if (reservationScope == AgentBudgetReservationScope.RUN) {
            return row.runId;
        }
        if (reservationScope == AgentBudgetReservationScope.MODEL_TURN) {
            return row.runStepId;
        }
        return row.toolCallId;
    }

    private static Instant lastApprovalActionAt(AgentApproval approval) {
        if (approval.terminalAt() != null) {
            return approval.terminalAt();
        }
        if (approval.consumedAt() != null) {
            return approval.consumedAt();
        }
        return approval.createdAt();
    }
}
