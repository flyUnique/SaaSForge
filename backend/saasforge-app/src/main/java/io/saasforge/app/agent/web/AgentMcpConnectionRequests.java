package io.saasforge.app.agent.web;

import io.saasforge.agent.core.approval.AgentApprovalMode;
import io.saasforge.agent.core.capability.AgentCapabilityIdempotencyMode;
import io.saasforge.agent.core.capability.AgentCapabilityRiskLevel;
import io.saasforge.agent.core.mcp.AgentMcpAuthentication;
import io.saasforge.agent.core.mcp.AgentMcpTransport;
import io.saasforge.agent.core.thread.AgentDataClassification;
import io.swagger.v3.oas.annotations.media.Schema;
import tools.jackson.databind.JsonNode;

import java.util.List;
import java.util.Set;

public final class AgentMcpConnectionRequests {

    private AgentMcpConnectionRequests() {
    }

    @Schema(name = "AgentMcpCreateConnectionRequest")
    public record CreateConnection(
            String code,
            String name,
            String description,
            AgentMcpTransport transport,
            String endpointUri,
            List<CredentialBinding> credentialBindings,
            JsonNode egressPolicy
    ) {
    }

    @Schema(name = "AgentMcpUpdateConnectionRequest")
    public record UpdateConnection(
            String name,
            String description,
            AgentMcpTransport transport,
            String endpointUri,
            List<CredentialBinding> credentialBindings,
            JsonNode egressPolicy,
            String expectedVersionNo
    ) {
    }

    @Schema(name = "AgentMcpCredentialBindingRequest")
    public record CredentialBinding(String header, AgentMcpAuthentication.Scheme scheme, String credentialId) { }

    @Schema(name = "AgentMcpStageToolRequest")
    public record StageTool(String snapshotId, String toolName, String capabilityCode, String capabilityName,
            int capabilityVersion, Set<String> requiredPermissions,
            AgentCapabilityRiskLevel riskLevel,
            AgentApprovalMode minimumApprovalMode,
            AgentCapabilityIdempotencyMode idempotencyMode,
            AgentDataClassification dataClassification,
            String timeoutMillis, String maxInputBytes, String maxOutputBytes) {
    }
}
