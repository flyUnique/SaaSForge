package io.saasforge.app.agent.web;

import com.fasterxml.jackson.annotation.JsonInclude;
import tools.jackson.databind.JsonNode;
import io.saasforge.agent.core.mcp.AgentMcpConnectionStatus;
import io.saasforge.agent.core.mcp.AgentMcpAuthentication;
import io.saasforge.agent.core.mcp.AgentMcpDiscoveryStatus;
import io.saasforge.agent.core.mcp.AgentMcpTransport;
import io.saasforge.security.PrincipalType;

import java.time.Instant;
import java.util.List;

public final class AgentMcpConnectionResponses {

    private AgentMcpConnectionResponses() {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record ConnectionPageResponse(
            List<ConnectionResponse> items,
            Long nextConnectionId
    ) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record ConnectionResponse(
            Long connectionId,
            Long appId,
            Long tenantId,
            String connectionCode,
            String connectionName,
            String description,
            AgentMcpTransport transport,
            String endpointUri,
            List<CredentialBindingResponse> credentialBindings,
            AgentMcpConnectionStatus status,
            PrincipalType createdByType,
            Long createdById,
            Instant createdAt,
            PrincipalType updatedByType,
            Long updatedById,
            Instant updatedAt,
            long versionNo,
            JsonNode egressPolicy,
            DiscoverySnapshotResponse recentDiscovery,
            boolean discoveryCurrent,
            String unavailableReason
    ) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record CredentialBindingResponse(String header, AgentMcpAuthentication.Scheme scheme, Long credentialId) { }

    public record ToolStageResponse(Long capabilityVersionId, Long capabilityId, String capabilityCode,
            int capabilityVersion, String status, String contentHash) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record DiscoverySnapshotResponse(
            Long snapshotId,
            Long appId,
            Long tenantId,
            Long connectionId,
            int snapshotNo,
            AgentMcpDiscoveryStatus discoveryStatus,
            String schemaDigest,
            String failureCode,
            String failureMessage,
            PrincipalType discoveredByType,
            Long discoveredById,
            Instant discoveredAt,
            Long connectionVersionNo,
            JsonNode toolsPayload,
            JsonNode resourcesPayload,
            JsonNode promptsPayload,
            JsonNode resourceTemplatesPayload
    ) {
        public DiscoverySnapshotResponse(Long snapshotId, Long appId, Long tenantId, Long connectionId,
                int snapshotNo, AgentMcpDiscoveryStatus discoveryStatus, String schemaDigest, String failureCode,
                String failureMessage, PrincipalType discoveredByType, Long discoveredById, Instant discoveredAt,
                Long connectionVersionNo, JsonNode toolsPayload, JsonNode resourcesPayload, JsonNode promptsPayload) {
            this(snapshotId, appId, tenantId, connectionId, snapshotNo, discoveryStatus, schemaDigest, failureCode,
                    failureMessage, discoveredByType, discoveredById, discoveredAt, connectionVersionNo,
                    toolsPayload, resourcesPayload, promptsPayload,
                    tools.jackson.databind.node.JsonNodeFactory.instance.arrayNode());
        }
    }
}
