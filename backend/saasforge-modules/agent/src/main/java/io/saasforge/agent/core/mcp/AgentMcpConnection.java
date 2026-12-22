package io.saasforge.agent.core.mcp;


import tools.jackson.databind.JsonNode;
import io.saasforge.metadata.MetadataOwner;
import io.saasforge.agent.core.support.AgentContracts;
import io.saasforge.security.PrincipalType;

import java.net.URI;
import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Objects;

public record AgentMcpConnection(
        Long id,
        MetadataOwner scope,
        String code,
        String name,
        String description,
        AgentMcpTransport transport,
        String endpointUri,
        JsonNode egressPolicy,
        AgentMcpConnectionStatus status,
        PrincipalType createdByType,
        Long createdById,
        Instant createdAt,
        PrincipalType updatedByType,
        Long updatedById,
        Instant updatedAt,
        long versionNo,
        long securityRevision
) {
    private static final int MAX_CONFIG_BYTES = 16_384;

    public AgentMcpConnection {
        id = AgentContracts.requirePositiveId(id, "id");
        scope = requireTenantScope(scope);
        code = AgentContracts.requireNonBlank(code, "code");
        name = AgentContracts.requireNonBlank(name, "name");
        if (description != null) {
            description = description.trim();
        }
        Objects.requireNonNull(transport, "transport must not be null");
        endpointUri = requireSafeHttpsEndpoint(endpointUri);
        egressPolicy = requireObjectPayload(egressPolicy, "egressPolicy");
        Objects.requireNonNull(status, "status must not be null");
        createdByType = Objects.requireNonNull(createdByType, "createdByType must not be null");
        createdById = AgentContracts.requirePositiveId(createdById, "createdById");
        createdAt = AgentContracts.requireInstant(createdAt, "createdAt");
        ActorUpdate update = requireOptionalUpdateActor(updatedByType, updatedById);
        updatedByType = update.actorType();
        updatedById = update.actorId();
        updatedAt = AgentContracts.requireInstant(updatedAt, "updatedAt");
        versionNo = AgentContracts.requireNonNegative(versionNo, "versionNo");
        securityRevision = AgentContracts.requireNonNegative(securityRevision, "securityRevision");
    }

    public static AgentMcpConnection create(
            Long id,
            MetadataOwner scope,
            String code,
            String name,
            String description,
            AgentMcpTransport transport,
            String endpointUri,
            JsonNode egressPolicy,
            PrincipalType createdByType,
            Long createdById,
            Instant now
    ) {
        return new AgentMcpConnection(
                id,
                scope,
                code,
                name,
                description,
                transport,
                endpointUri,
                egressPolicy,
                AgentMcpConnectionStatus.ACTIVE,
                createdByType,
                createdById,
                now,
                null,
                null,
                now,
                0L,
                0L
        );
    }

    public AgentMcpConnection updateConfig(
            String name,
            String description,
            AgentMcpTransport transport,
            String endpointUri,
            JsonNode egressPolicy,
            AgentMcpConnectionStatus status,
            PrincipalType updatedByType,
            Long updatedById,
            Instant now
    ) {
        boolean changed = this.transport != transport || !this.endpointUri.equals(requireSafeHttpsEndpoint(endpointUri))
                || !this.egressPolicy.equals(egressPolicy);
        return new AgentMcpConnection(
                id,
                scope,
                code,
                name,
                description,
                transport,
                endpointUri,
                egressPolicy,
                status,
                createdByType,
                createdById,
                createdAt,
                updatedByType,
                updatedById,
                now,
                versionNo + 1L,
                changed ? Math.incrementExact(securityRevision) : securityRevision
        );
    }

    @Override
    public JsonNode egressPolicy() {
        return egressPolicy.deepCopy();
    }

    static MetadataOwner requireTenantScope(MetadataOwner scope) {
        scope = io.saasforge.agent.core.scope.AgentMetadataOwners.require(scope);
        if (!(scope.scope() == io.saasforge.metadata.MetadataScope.TENANT)) {
            throw new IllegalArgumentException("MCP connection requires tenant scope");
        }
        return scope;
    }

    static String requireSafeHttpsEndpoint(String value) {
        value = AgentContracts.requireNonBlank(value, "endpointUri");
        URI uri;
        try {
            uri = new URI(value);
        } catch (URISyntaxException ex) {
            throw new IllegalArgumentException("endpointUri must be a valid URI", ex);
        }
        if (!"https".equalsIgnoreCase(uri.getScheme())) {
            throw new IllegalArgumentException("endpointUri must use https");
        }
        if (uri.getHost() == null || uri.getHost().isBlank()) {
            throw new IllegalArgumentException("endpointUri must contain a host");
        }
        if (uri.getUserInfo() != null || uri.getFragment() != null) {
            throw new IllegalArgumentException("endpointUri must not contain userinfo or fragment");
        }
        return uri.normalize().toString();
    }

    static JsonNode requireObjectPayload(JsonNode value, String field) {
        Objects.requireNonNull(value, field + " must not be null");
        if (!value.isObject()) {
            throw new IllegalArgumentException(field + " must be a JSON object");
        }
        if (value.toString().getBytes(StandardCharsets.UTF_8).length > MAX_CONFIG_BYTES) {
            throw new IllegalArgumentException(field + " is too large");
        }
        return value.deepCopy();
    }

    private static ActorUpdate requireOptionalUpdateActor(PrincipalType actorType, Long actorId) {
        if (actorType == null && actorId == null) {
            return new ActorUpdate(null, null);
        }
        if (actorType == null || actorId == null) {
            throw new IllegalArgumentException("updated actor fields must both be set or both be null");
        }
        return new ActorUpdate(actorType, AgentContracts.requirePositiveId(actorId, "updatedById"));
    }

    private record ActorUpdate(PrincipalType actorType, Long actorId) {
    }
}
