package io.saasforge.agent.core.mcp;


import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.JsonNodeFactory;
import io.saasforge.agent.core.crypto.AgentCanonicalJson;
import io.saasforge.metadata.MetadataOwner;
import io.saasforge.agent.core.support.AgentContracts;
import io.saasforge.security.PrincipalType;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Objects;

public record AgentMcpDiscoverySnapshot(
        Long id,
        MetadataOwner scope,
        Long connectionId,
        int snapshotNo,
        AgentMcpDiscoveryStatus discoveryStatus,
        JsonNode toolsPayload,
        JsonNode resourcesPayload,
        JsonNode promptsPayload,
        String schemaDigest,
        String failureCode,
        String failureMessage,
        PrincipalType discoveredByType,
        Long discoveredById,
        Instant discoveredAt,
        Long connectionVersionNo,
        JsonNode resourceTemplatesPayload,
        String credentialRevision
) {
    private static final int MAX_DISCOVERY_PAYLOAD_BYTES = 131_072;

    public AgentMcpDiscoverySnapshot {
        id = AgentContracts.requirePositiveId(id, "id");
        scope = AgentMcpConnection.requireTenantScope(scope);
        connectionId = AgentContracts.requirePositiveId(connectionId, "connectionId");
        snapshotNo = AgentContracts.requirePositive(snapshotNo, "snapshotNo");
        Objects.requireNonNull(discoveryStatus, "discoveryStatus must not be null");
        toolsPayload = requireArrayPayload(toolsPayload, "toolsPayload");
        resourcesPayload = requireArrayPayload(resourcesPayload, "resourcesPayload");
        promptsPayload = requireArrayPayload(promptsPayload, "promptsPayload");
        resourceTemplatesPayload = requireArrayPayload(resourceTemplatesPayload, "resourceTemplatesPayload");
        if (schemaDigest != null) {
            schemaDigest = AgentContracts.requireLowercaseHex64(schemaDigest, "schemaDigest");
        }
        failureCode = normalizeOptionalText(failureCode);
        failureMessage = normalizeOptionalText(failureMessage);
        discoveredByType = Objects.requireNonNull(discoveredByType, "discoveredByType must not be null");
        discoveredById = AgentContracts.requirePositiveId(discoveredById, "discoveredById");
        discoveredAt = AgentContracts.requireInstant(discoveredAt, "discoveredAt");
        Objects.requireNonNull(connectionVersionNo, "connectionVersionNo must not be null");
        AgentContracts.requireNonNegative(connectionVersionNo, "connectionVersionNo");
        if (!"none".equals(credentialRevision)) AgentContracts.requireLowercaseHex64(credentialRevision, "credentialRevision");
        validateLifecycle(discoveryStatus, schemaDigest, failureCode);
        if (discoveryStatus == AgentMcpDiscoveryStatus.SUCCEEDED
                && !schemaDigest.equals(schemaDigest(toolsPayload, resourcesPayload, promptsPayload, resourceTemplatesPayload))) {
            throw new IllegalArgumentException("schemaDigest does not match the discovery payloads");
        }
    }

    public AgentMcpDiscoverySnapshot(Long id, MetadataOwner scope, Long connectionId, int snapshotNo,
            AgentMcpDiscoveryStatus discoveryStatus, JsonNode toolsPayload, JsonNode resourcesPayload, JsonNode promptsPayload,
            String schemaDigest, String failureCode, String failureMessage, PrincipalType discoveredByType, Long discoveredById,
            Instant discoveredAt, Long connectionVersionNo, JsonNode resourceTemplatesPayload) {
        this(id, scope, connectionId, snapshotNo, discoveryStatus, toolsPayload, resourcesPayload, promptsPayload, schemaDigest,
                failureCode, failureMessage, discoveredByType, discoveredById, discoveredAt, connectionVersionNo,
                resourceTemplatesPayload, "none");
    }

    public static AgentMcpDiscoverySnapshot succeeded(Long id, MetadataOwner scope, Long connectionId,
            int snapshotNo, JsonNode toolsPayload, JsonNode resourcesPayload, JsonNode promptsPayload,
            JsonNode resourceTemplatesPayload, PrincipalType discoveredByType, Long discoveredById,
            Instant discoveredAt, long connectionVersionNo) {
        return succeeded(id, scope, connectionId, snapshotNo, toolsPayload, resourcesPayload, promptsPayload,
                resourceTemplatesPayload, discoveredByType, discoveredById, discoveredAt, connectionVersionNo, "none");
    }

    public static AgentMcpDiscoverySnapshot succeeded(Long id, MetadataOwner scope, Long connectionId,
            int snapshotNo, JsonNode toolsPayload, JsonNode resourcesPayload, JsonNode promptsPayload,
            JsonNode resourceTemplatesPayload, PrincipalType discoveredByType, Long discoveredById,
            Instant discoveredAt, long connectionVersionNo, String credentialRevision) {
        return new AgentMcpDiscoverySnapshot(id, scope, connectionId, snapshotNo, AgentMcpDiscoveryStatus.SUCCEEDED,
                toolsPayload, resourcesPayload, promptsPayload,
                schemaDigest(toolsPayload, resourcesPayload, promptsPayload, resourceTemplatesPayload),
                null, null, discoveredByType, discoveredById, discoveredAt, connectionVersionNo, resourceTemplatesPayload, credentialRevision);
    }

    public static AgentMcpDiscoverySnapshot failed(Long id, MetadataOwner scope, Long connectionId,
            int snapshotNo, String failureCode, String failureMessage, PrincipalType discoveredByType,
            Long discoveredById, Instant discoveredAt, long connectionVersionNo) {
        JsonNode empty = JsonNodeFactory.instance.arrayNode();
        return new AgentMcpDiscoverySnapshot(id, scope, connectionId, snapshotNo, AgentMcpDiscoveryStatus.FAILED,
                empty, empty, empty, null, failureCode, failureMessage, discoveredByType, discoveredById,
                discoveredAt, connectionVersionNo, empty);
    }

    public static String schemaDigest(JsonNode tools, JsonNode resources, JsonNode prompts, JsonNode resourceTemplates) {
        var payload = JsonNodeFactory.instance.objectNode();
        payload.set("tools", requireArrayPayload(tools, "tools"));
        payload.set("resources", requireArrayPayload(resources, "resources"));
        payload.set("prompts", requireArrayPayload(prompts, "prompts"));
        payload.set("resourceTemplates", requireArrayPayload(resourceTemplates, "resourceTemplates"));
        return AgentCanonicalJson.sha256Hex(payload);
    }

    @Override
    public JsonNode toolsPayload() {
        return toolsPayload.deepCopy();
    }

    @Override
    public JsonNode resourcesPayload() {
        return resourcesPayload.deepCopy();
    }

    @Override
    public JsonNode promptsPayload() {
        return promptsPayload.deepCopy();
    }

    @Override
    public JsonNode resourceTemplatesPayload() {
        return resourceTemplatesPayload.deepCopy();
    }

    private static JsonNode requireArrayPayload(JsonNode value, String field) {
        Objects.requireNonNull(value, field + " must not be null");
        if (!value.isArray()) {
            throw new IllegalArgumentException(field + " must be a JSON array");
        }
        if (value.toString().getBytes(StandardCharsets.UTF_8).length > MAX_DISCOVERY_PAYLOAD_BYTES) {
            throw new IllegalArgumentException(field + " is too large");
        }
        return value.deepCopy();
    }

    private static String normalizeOptionalText(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private static void validateLifecycle(
            AgentMcpDiscoveryStatus status,
            String schemaDigest,
            String failureCode
    ) {
        if (status == AgentMcpDiscoveryStatus.SUCCEEDED && schemaDigest == null) {
            throw new IllegalArgumentException("schemaDigest is required for successful MCP discovery");
        }
        if (status == AgentMcpDiscoveryStatus.SUCCEEDED && failureCode != null) {
            throw new IllegalArgumentException("successful MCP discovery must not contain failureCode");
        }
        if (status == AgentMcpDiscoveryStatus.FAILED && failureCode == null) {
            throw new IllegalArgumentException("failureCode is required for failed MCP discovery");
        }
    }
}
