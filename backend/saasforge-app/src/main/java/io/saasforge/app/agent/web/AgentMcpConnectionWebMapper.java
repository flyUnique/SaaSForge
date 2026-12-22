package io.saasforge.app.agent.web;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.agent.application.mcp.AgentMcpCommands;
import io.saasforge.agent.application.mcp.AgentMcpViews;
import io.saasforge.agent.core.mcp.AgentMcpAuthentication;
import java.util.List;

import java.util.Iterator;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;

public final class AgentMcpConnectionWebMapper {

    private static final Pattern DECIMAL = Pattern.compile("^[0-9]+$");
    private static final Set<String> FORBIDDEN_FIELDS = Set.of(
            "appId",
            "app_id",
            "tenantId",
            "tenant_id",
            "sourceAppId",
            "source_app_id",
            "userId",
            "user_id",
            "createdBy",
            "created_by",
            "createdById",
            "createdByType",
            "updatedBy",
            "updated_by",
            "updatedById",
            "updatedByType",
            "actorId",
            "actor_id",
            "plaintextSecret",
            "plainTextSecret",
            "credentialValue",
            "secretRef",
            "secretRefs",
            "accessToken",
            "refreshToken"
    );

    private final ObjectMapper strictMapper;

    public AgentMcpConnectionWebMapper() {
        this.strictMapper = new tools.jackson.databind.json.JsonMapper()
                .rebuild().findAndAddModules()
                .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, true).build();
    }

    public AgentMcpCommands.CreateConnection toCreateConnection(JsonNode body) {
        AgentMcpConnectionRequests.CreateConnection request = read(
                body,
                AgentMcpConnectionRequests.CreateConnection.class
        );
        return new AgentMcpCommands.CreateConnection(
                request.code(),
                request.name(),
                request.description(),
                request.transport(),
                request.endpointUri(),
                bindings(request.credentialBindings()),
                Objects.requireNonNull(request.egressPolicy(), "egressPolicy must not be null")
        );
    }

    public AgentMcpCommands.UpdateConnection toUpdateConnection(Long connectionId, JsonNode body) {
        AgentMcpConnectionRequests.UpdateConnection request = read(
                body,
                AgentMcpConnectionRequests.UpdateConnection.class
        );
        return new AgentMcpCommands.UpdateConnection(
                connectionId,
                request.name(),
                request.description(),
                request.transport(),
                request.endpointUri(),
                bindings(request.credentialBindings()),
                request.egressPolicy(),
                nonNegativeLong(request.expectedVersionNo(), "expectedVersionNo")
        );
    }

    private static List<AgentMcpAuthentication.Selection> bindings(List<AgentMcpConnectionRequests.CredentialBinding> bindings) {
        return bindings == null ? null : bindings.stream().map(binding -> new AgentMcpAuthentication.Selection(
                binding.header(), binding.scheme(), parseLong(binding.credentialId(), "credentialId"))).toList();
    }

    public io.saasforge.agent.application.mcp.AgentMcpStageToolCommand toStageTool(Long connectionId, JsonNode body) {
        var request = read(body, AgentMcpConnectionRequests.StageTool.class);
        return new io.saasforge.agent.application.mcp.AgentMcpStageToolCommand(connectionId,
                parseLong(request.snapshotId(), "snapshotId"), request.toolName(), request.capabilityCode(),
                request.capabilityName(), request.capabilityVersion(), request.requiredPermissions(), request.riskLevel(),
                request.minimumApprovalMode(), request.idempotencyMode(), request.dataClassification(),
                parseLong(request.timeoutMillis(), "timeoutMillis"), parseLong(request.maxInputBytes(), "maxInputBytes"),
                parseLong(request.maxOutputBytes(), "maxOutputBytes"));
    }





    public AgentMcpConnectionResponses.ConnectionPageResponse connectionPage(AgentMcpViews.ConnectionPage page) {
        return new AgentMcpConnectionResponses.ConnectionPageResponse(
                page.items().stream().map(this::connection).toList(),
                page.nextConnectionId()
        );
    }

    public AgentMcpConnectionResponses.ConnectionResponse connection(AgentMcpViews.ConnectionView connection) {
        return new AgentMcpConnectionResponses.ConnectionResponse(
                connection.connectionId(),
                connection.appId(),
                connection.tenantId(),
                connection.connectionCode(),
                connection.connectionName(),
                connection.description(),
                connection.transport(),
                connection.endpointUri(),
                connection.credentialBindings().stream().map(binding -> new AgentMcpConnectionResponses.CredentialBindingResponse(
                        binding.header(), binding.scheme(), binding.credentialId())).toList(),
                connection.status(),
                connection.createdByType(),
                connection.createdById(),
                connection.createdAt(),
                connection.updatedByType(),
                connection.updatedById(),
                connection.updatedAt(),
                connection.versionNo(),
                connection.egressPolicy(),
                connection.recentDiscovery() == null ? null : snapshot(connection.recentDiscovery()),
                connection.discoveryCurrent(),
                connection.unavailableReason()
        );
    }

    public AgentMcpConnectionResponses.DiscoverySnapshotResponse snapshot(
            AgentMcpViews.DiscoverySnapshotView snapshot
    ) {
        return new AgentMcpConnectionResponses.DiscoverySnapshotResponse(
                snapshot.snapshotId(),
                snapshot.appId(),
                snapshot.tenantId(),
                snapshot.connectionId(),
                snapshot.snapshotNo(),
                snapshot.discoveryStatus(),
                snapshot.schemaDigest(),
                snapshot.failureCode(),
                snapshot.failureMessage(),
                snapshot.discoveredByType(),
                snapshot.discoveredById(),
                snapshot.discoveredAt(),
                snapshot.connectionVersionNo(),
                snapshot.toolsPayload(),
                snapshot.resourcesPayload(),
                snapshot.promptsPayload(),
                snapshot.resourceTemplatesPayload()
        );
    }

    private <T> T read(JsonNode body, Class<T> type) {
        Objects.requireNonNull(body, "request body must not be null");
        rejectForbiddenFields(body);
        try {
            return strictMapper.treeToValue(body, type);
        } catch (JacksonException ex) {
            throw new IllegalArgumentException("invalid agent MCP request");
        }
    }

    private static void rejectForbiddenFields(JsonNode node) {
        if (node == null) {
            return;
        }
        if (node.isObject()) {
            Iterator<Map.Entry<String, JsonNode>> fields = node.properties().iterator();
            while (fields.hasNext()) {
                Map.Entry<String, JsonNode> field = fields.next();
                if (FORBIDDEN_FIELDS.contains(field.getKey())) {
                    throw new IllegalArgumentException("field is not accepted by agent MCP API: " + field.getKey());
                }
                rejectForbiddenFields(field.getValue());
            }
            return;
        }
        if (node.isArray()) {
            node.forEach(AgentMcpConnectionWebMapper::rejectForbiddenFields);
        }
    }

    private static long nonNegativeLong(String value, String field) {
        long parsed = parseLong(value, field);
        if (parsed < 0L) {
            throw new IllegalArgumentException(field + " must not be negative");
        }
        return parsed;
    }

    private static long parseLong(String value, String field) {
        if (value == null || !DECIMAL.matcher(value).matches()) {
            throw new IllegalArgumentException(field + " must be a decimal string");
        }
        return Long.parseLong(value);
    }
}
