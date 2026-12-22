package io.saasforge.agent.application.mcp;

import tools.jackson.databind.JsonNode;
import io.saasforge.agent.core.mcp.AgentMcpConnectionStatus;
import io.saasforge.agent.core.mcp.AgentMcpDiscoveryStatus;
import io.saasforge.agent.core.mcp.AgentMcpTransport;
import io.saasforge.security.PrincipalType;

import java.time.Instant;
import java.util.List;
import io.saasforge.agent.core.mcp.AgentMcpAuthentication;

public final class AgentMcpViews {

    private AgentMcpViews() {
    }

    public record ConnectionPage(
            List<ConnectionView> items,
            Long nextConnectionId
    ) {
        public ConnectionPage {
            items = List.copyOf(items);
        }
    }

    public record ConnectionView(
            Long connectionId,
            Long appId,
            Long tenantId,
            String connectionCode,
            String connectionName,
            String description,
            AgentMcpTransport transport,
            String endpointUri,
            List<AgentMcpAuthentication.View> credentialBindings,
            AgentMcpConnectionStatus status,
            PrincipalType createdByType,
            Long createdById,
            Instant createdAt,
            PrincipalType updatedByType,
            Long updatedById,
            Instant updatedAt,
            long versionNo,
            JsonNode egressPolicy,
            DiscoverySnapshotView recentDiscovery,
            boolean discoveryCurrent,
            String unavailableReason
    ) {
        public ConnectionView {
            credentialBindings = List.copyOf(credentialBindings);
        }
    }

    public record DiscoverySnapshotView(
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
        public DiscoverySnapshotView(Long snapshotId, Long appId, Long tenantId, Long connectionId,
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
