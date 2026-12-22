package io.saasforge.agent.application.approval;

import tools.jackson.databind.JsonNode;
import io.saasforge.agent.application.query.AgentGovernanceViews;
import io.saasforge.security.PrincipalType;

public record AgentApprovalPreview(
        AgentGovernanceViews.ApprovalDetail detail,
        String capabilityCode,
        int capabilityVersion,
        PrincipalType requesterType,
        Long requesterId,
        JsonNode arguments,
        boolean argumentsAvailable,
        boolean previewTruncated,
        boolean canDecide,
        String decisionUnavailableReason
) {
    public AgentApprovalPreview {
        arguments = arguments.deepCopy();
    }

    @Override
    public JsonNode arguments() {
        return arguments.deepCopy();
    }

    @Override
    public String toString() {
        return "AgentApprovalPreview[approvalId=" + detail.approval().approvalId() + ",canDecide=" + canDecide + "]";
    }
}
