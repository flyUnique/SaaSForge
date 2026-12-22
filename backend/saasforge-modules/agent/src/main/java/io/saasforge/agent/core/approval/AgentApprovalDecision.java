package io.saasforge.agent.core.approval;

import io.saasforge.agent.core.crypto.AgentPayloadDigest;
import io.saasforge.agent.core.scope.AgentRuntimeScope;
import io.saasforge.agent.core.support.AgentContracts;
import io.saasforge.security.PrincipalType;

import java.time.Instant;
import java.util.Objects;

public record AgentApprovalDecision(
        Long id,
        AgentRuntimeScope scope,
        Long approvalId,
        String decisionEventId,
        int decisionSlot,
        AgentApprovalDecisionValue value,
        PrincipalType actorType,
        Long actorId,
        String safeReason,
        AgentPayloadDigest decisionDigest,
        Instant decidedAt
) {
    public AgentApprovalDecision {
        id = AgentContracts.requirePositiveId(id, "id");
        Objects.requireNonNull(scope, "scope must not be null");
        approvalId = AgentContracts.requirePositiveId(approvalId, "approvalId");
        decisionEventId = AgentContracts.requireNonBlank(decisionEventId, "decisionEventId");
        decisionSlot = AgentContracts.requirePositive(decisionSlot, "decisionSlot");
        Objects.requireNonNull(value, "value must not be null");
        Objects.requireNonNull(actorType, "actorType must not be null");
        actorId = AgentContracts.requirePositiveId(actorId, "actorId");
        safeReason = AgentContracts.requireNonBlank(safeReason, "safeReason");
        Objects.requireNonNull(decisionDigest, "decisionDigest must not be null");
        decidedAt = AgentContracts.requireInstant(decidedAt, "decidedAt");
    }
}
