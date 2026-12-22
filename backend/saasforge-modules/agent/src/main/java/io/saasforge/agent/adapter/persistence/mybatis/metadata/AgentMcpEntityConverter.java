package io.saasforge.agent.adapter.persistence.mybatis.metadata;


import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.agent.core.crypto.AgentCanonicalJson;
import io.saasforge.agent.core.mcp.AgentMcpConnection;
import io.saasforge.agent.core.mcp.AgentMcpConnectionStatus;
import io.saasforge.agent.core.mcp.AgentMcpDiscoverySnapshot;
import io.saasforge.agent.core.mcp.AgentMcpDiscoveryStatus;
import io.saasforge.agent.core.mcp.AgentMcpTransport;
import io.saasforge.metadata.MetadataOwner;
import io.saasforge.security.PrincipalType;

import java.util.Objects;

public final class AgentMcpEntityConverter {

    private static final ObjectMapper OBJECT_MAPPER = new tools.jackson.databind.json.JsonMapper();

    public AgentMcpConnectionEntity toConnectionEntity(AgentMcpConnection connection) {
        AgentMcpConnection aggregate = Objects.requireNonNull(connection, "connection must not be null");
        AgentMcpConnectionEntity entity = new AgentMcpConnectionEntity();
        entity.id = aggregate.id();
        entity.appId = aggregate.scope().appId();
        entity.tenantId = aggregate.scope().tenantId();
        entity.connectionCode = aggregate.code();
        entity.connectionName = aggregate.name();
        entity.description = aggregate.description();
        entity.transport = aggregate.transport().name();
        entity.endpointUri = aggregate.endpointUri();
        entity.securityRevision = aggregate.securityRevision();
        entity.egressPolicy = json(aggregate.egressPolicy());
        entity.status = aggregate.status().name();
        entity.createdByType = aggregate.createdByType().name();
        entity.createdById = aggregate.createdById();
        entity.updatedByType = aggregate.updatedByType() == null ? null : aggregate.updatedByType().name();
        entity.updatedById = aggregate.updatedById();
        entity.createdAt = aggregate.createdAt();
        entity.updatedAt = aggregate.updatedAt();
        entity.versionNo = aggregate.versionNo();
        return entity;
    }

    public AgentMcpConnection toConnection(AgentMcpConnectionEntity entity) {
        AgentMcpConnectionEntity row = Objects.requireNonNull(entity, "entity must not be null");
        return new AgentMcpConnection(
                row.id,
                scope(row.appId, row.tenantId),
                row.connectionCode,
                row.connectionName,
                row.description,
                AgentMcpTransport.valueOf(row.transport),
                row.endpointUri,
                readJson(row.egressPolicy, "egressPolicy"),
                AgentMcpConnectionStatus.valueOf(row.status),
                PrincipalType.valueOf(row.createdByType),
                row.createdById,
                row.createdAt,
                row.updatedByType == null ? null : PrincipalType.valueOf(row.updatedByType),
                row.updatedById,
                row.updatedAt,
                row.versionNo,
                row.securityRevision
        );
    }

    public AgentMcpDiscoverySnapshotEntity toDiscoverySnapshotEntity(AgentMcpDiscoverySnapshot snapshot) {
        AgentMcpDiscoverySnapshot aggregate = Objects.requireNonNull(snapshot, "snapshot must not be null");
        AgentMcpDiscoverySnapshotEntity entity = new AgentMcpDiscoverySnapshotEntity();
        entity.id = aggregate.id();
        entity.appId = aggregate.scope().appId();
        entity.tenantId = aggregate.scope().tenantId();
        entity.connectionId = aggregate.connectionId();
        entity.snapshotNo = aggregate.snapshotNo();
        entity.connectionVersionNo = aggregate.connectionVersionNo();
        entity.credentialRevision = aggregate.credentialRevision();
        entity.discoveryStatus = aggregate.discoveryStatus().name();
        entity.toolsPayload = json(aggregate.toolsPayload());
        entity.resourcesPayload = json(aggregate.resourcesPayload());
        entity.promptsPayload = json(aggregate.promptsPayload());
        entity.resourceTemplatesPayload = json(aggregate.resourceTemplatesPayload());
        entity.schemaDigest = aggregate.schemaDigest();
        entity.failureCode = aggregate.failureCode();
        entity.failureMessage = aggregate.failureMessage();
        entity.discoveredByType = aggregate.discoveredByType().name();
        entity.discoveredById = aggregate.discoveredById();
        entity.discoveredAt = aggregate.discoveredAt();
        return entity;
    }

    public AgentMcpDiscoverySnapshot toDiscoverySnapshot(AgentMcpDiscoverySnapshotEntity entity) {
        AgentMcpDiscoverySnapshotEntity row = Objects.requireNonNull(entity, "entity must not be null");
        return new AgentMcpDiscoverySnapshot(row.id, scope(row.appId, row.tenantId), row.connectionId, row.snapshotNo, AgentMcpDiscoveryStatus.valueOf(row.discoveryStatus), readJson(row.toolsPayload, "toolsPayload"), readJson(row.resourcesPayload, "resourcesPayload"), readJson(row.promptsPayload, "promptsPayload"), row.schemaDigest, row.failureCode, row.failureMessage, PrincipalType.valueOf(row.discoveredByType), row.discoveredById, row.discoveredAt, row.connectionVersionNo, readJson(row.resourceTemplatesPayload, "resourceTemplatesPayload"), row.credentialRevision);
    }

    private static MetadataOwner scope(Long appId, Long tenantId) {
        return MetadataOwner.tenant(appId, tenantId);
    }

    private static String json(JsonNode node) {
        return AgentCanonicalJson.canonicalString(node);
    }

    private static JsonNode readJson(String json, String field) {
        try {
            return OBJECT_MAPPER.readTree(Objects.requireNonNull(json, field + " must not be null"));
        } catch (JacksonException ex) {
            throw new IllegalArgumentException(field + " must be valid JSON", ex);
        }
    }
}
