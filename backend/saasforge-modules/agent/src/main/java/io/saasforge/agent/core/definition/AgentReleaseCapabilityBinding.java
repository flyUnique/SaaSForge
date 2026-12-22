package io.saasforge.agent.core.definition;

import io.saasforge.agent.core.approval.AgentApprovalMode;
import io.saasforge.agent.core.capability.AgentCapabilityRef;
import io.saasforge.agent.core.capability.AgentCapabilityRiskLevel;
import io.saasforge.agent.core.support.AgentContracts;

import java.util.Objects;

public record AgentReleaseCapabilityBinding(
        Long capabilityVersionId,
        AgentCapabilityRef capabilityRef,
        AgentCapabilityRiskLevel riskLevel,
        AgentApprovalMode minimumApprovalMode
) {
    public AgentReleaseCapabilityBinding {
        capabilityVersionId = AgentContracts.requirePositiveId(capabilityVersionId, "capabilityVersionId");
        Objects.requireNonNull(capabilityRef, "capabilityRef must not be null");
        Objects.requireNonNull(riskLevel, "riskLevel must not be null");
        Objects.requireNonNull(minimumApprovalMode, "minimumApprovalMode must not be null");
    }
}
