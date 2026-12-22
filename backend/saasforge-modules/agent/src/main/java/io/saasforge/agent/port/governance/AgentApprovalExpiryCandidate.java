package io.saasforge.agent.port.governance;

import io.saasforge.agent.core.scope.AgentRuntimeScope;
import io.saasforge.agent.core.support.AgentContracts;

import java.time.Instant;
import java.util.Objects;

public record AgentApprovalExpiryCandidate(
        AgentRuntimeScope scope,
        Long approvalId,
        Long runId,
        Long toolCallId,
        Long asyncJobId,
        Instant expiresAt,
        long versionNo
) {
    public AgentApprovalExpiryCandidate {
        Objects.requireNonNull(scope, "scope must not be null");
        approvalId = AgentContracts.requirePositiveId(approvalId, "approvalId");
        runId = AgentContracts.requirePositiveId(runId, "runId");
        toolCallId = AgentContracts.requirePositiveId(toolCallId, "toolCallId");
        asyncJobId = AgentContracts.requirePositiveId(asyncJobId, "asyncJobId");
        expiresAt = AgentContracts.requireInstant(expiresAt, "expiresAt");
        versionNo = AgentContracts.requireNonNegative(versionNo, "versionNo");
    }
}
