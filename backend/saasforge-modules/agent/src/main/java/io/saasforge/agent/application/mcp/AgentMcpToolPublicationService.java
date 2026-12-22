package io.saasforge.agent.application.mcp;

import io.saasforge.agent.application.security.AgentManagementAccess;
import io.saasforge.agent.application.security.AgentCallerContexts;
import io.saasforge.agent.core.capability.AgentCapability;
import io.saasforge.agent.core.capability.AgentCapabilityContentHasher;
import io.saasforge.agent.core.capability.AgentCapabilityExecutionTarget;
import io.saasforge.agent.core.capability.AgentCapabilityKind;
import io.saasforge.agent.core.capability.AgentCapabilityRef;
import io.saasforge.agent.core.capability.AgentCapabilitySpecification;
import io.saasforge.agent.core.capability.AgentCapabilityStatus;
import io.saasforge.agent.core.capability.AgentCapabilityVersion;
import io.saasforge.agent.core.capability.AgentCapabilityVersionStatus;
import io.saasforge.agent.core.mcp.AgentMcpConnection;
import io.saasforge.agent.core.mcp.AgentMcpConnectionStatus;
import io.saasforge.agent.core.mcp.AgentMcpDiscoverySnapshot;
import io.saasforge.agent.core.mcp.AgentMcpDiscoveryStatus;
import io.saasforge.agent.core.scope.AgentMetadataLookup;
import io.saasforge.agent.port.mcp.AgentMcpClient;
import io.saasforge.agent.port.metadata.AgentCapabilityPublicationValidator;
import io.saasforge.agent.port.metadata.AgentCapabilityRepository;
import io.saasforge.agent.port.metadata.AgentMcpConnectionRepository;
import io.saasforge.agent.port.metadata.AgentPublicationSelectionPort;
import io.saasforge.error.ApplicationException;
import io.saasforge.error.ErrorType;
import io.saasforge.metadata.MetadataOwner;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.metadata.installation.NativeInstallationJournal;
import io.saasforge.metadata.installation.NativeMetadataOwner;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.DataScopeType;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import java.time.Clock;
import java.time.Instant;
import java.util.Objects;
import java.util.Set;
import java.util.function.Supplier;
import org.springframework.transaction.support.TransactionOperations;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.ObjectNode;

public final class AgentMcpToolPublicationService implements AgentCapabilityPublicationValidator {
    private final AgentMcpConnectionRepository connections;
    private final AgentCapabilityRepository capabilities;
    private final Supplier<AgentMcpClient> clients;
    private final TransactionOperations transactions;
    private final Supplier<Long> ids;
    private final Clock clock;
    private final AgentPublicationSelectionPort selections;
    private final AgentManagementAccess access;

    public AgentMcpToolPublicationService(AgentMcpConnectionRepository connections, AgentCapabilityRepository capabilities,
            Supplier<AgentMcpClient> clients, TransactionOperations transactions, Supplier<Long> ids, Clock clock, AgentPublicationSelectionPort selections,
            AgentManagementAccess access) {
        this.connections = connections;
        this.capabilities = capabilities;
        this.clients = clients;
        this.transactions = transactions;
        this.ids = ids;
        this.clock = clock;
        this.selections = Objects.requireNonNull(selections);
        this.access = Objects.requireNonNull(access);
    }

    public AgentCapabilityVersion stage(SecurityContext context, AgentMcpStageToolCommand command) {
        requireAccess(context, "agent:capability:manage");
        MetadataOwner scope = MetadataOwner.tenant(context.appId(), context.tenantId());
        // Resolve readiness outside row locks; custom adapters may perform I/O.
        var source = connections.findById(scope, command.connectionId())
                .filter(row -> scope.equals(row.scope()) && command.connectionId().equals(row.id()))
                .orElseThrow(() -> failure("AGENT_MCP_CONNECTION_NOT_FOUND"));
        AgentMcpClient client = clients.get();
        String reason = client == null ? "MCP_CLIENT_UNAVAILABLE" : client.unavailableReason(source);
        if (reason != null) {
            throw failure(reason);
        }
        return transactions.execute(status -> {
            var selectionKey = selectionKey(scope, command.capabilityCode());
            selections.lock(selectionKey);
            var connection = lockCurrent(scope, command.connectionId(), source.versionNo());
            var snapshot = currentSnapshot(connection, command.snapshotId(), client);
            JsonNode tool = AgentMcpToolSchemas.tool(snapshot.toolsPayload(), command.toolName());
            if (!tool.path("inputSchema").isObject()) {
                throw failure("AGENT_MCP_TOOL_SCHEMA_INVALID");
            }
            ObjectNode input = AgentMcpCapabilitySchemas.input(connection, snapshot, tool, command.toolName());
            ObjectNode output = AgentMcpToolSchemas.outputSchema(tool);
            var specification = new AgentCapabilitySpecification(AgentCapabilityExecutionTarget.MCP, input, output,
                    command.dataClassification(), command.requiredPermissions(), Set.of(PrincipalType.SYS_USER), Set.of(AuthenticationMethod.BEARER), Set.of("ADMIN"),
                    command.riskLevel(), command.minimumApprovalMode(), command.idempotencyMode(), JsonNodeFactory.instance.objectNode(), JsonNodeFactory.instance.objectNode(),
                    command.timeoutMillis(), command.maxInputBytes(), command.maxOutputBytes(), null);
            verifySchema(specification, snapshot);
            access.recheckCapability(context, "manage", true);
            String hash = AgentCapabilityContentHasher.sha256Hex(specification);
            var ref = AgentCapabilityRef.of(command.capabilityCode(), command.capabilityVersion());
            // Visibility includes APP fallbacks; publication/replay owns only exact tenant rows.
            var existing = capabilities.findVisibleVersionByRef(AgentMetadataLookup.forOwner(scope), ref)
                    .filter(version -> version.scope().equals(scope)).orElse(null);
            var capability = capabilities.findExactByCode(scope, command.capabilityCode())
                    .filter(candidate -> candidate.scope().equals(scope)).orElse(null);
            if (existing != null) {
                if (capability == null || !existing.capabilityId().equals(capability.id())
                        || capability.status() != AgentCapabilityStatus.ACTIVE
                        || !existing.contentHash().equals(hash) || existing.status() != AgentCapabilityVersionStatus.STAGED) {
                    throw failure("AGENT_MCP_PUBLICATION_CONFLICT");
                }
                return existing;
            }
            Instant now = Instant.now(clock);
            Long actor = context.actor().actorId();
            if (capability == null) {
                capability = new AgentCapability(ids.get(), scope, command.capabilityCode(), command.capabilityName(),
                        AgentCapabilityKind.TOOL, AgentCapabilityStatus.ACTIVE, actor, now, null, now, 0L);
                capabilities.insert(capability);
            } else if (capability.kind() != AgentCapabilityKind.TOOL || capability.status() != AgentCapabilityStatus.ACTIVE) {
                throw failure("AGENT_MCP_PUBLICATION_CONFLICT");
            }
            var version = new AgentCapabilityVersion(ids.get(), scope, capability.id(), ref, AgentCapabilityKind.TOOL,
                    specification.executionTarget(), AgentCapabilityVersionStatus.STAGED, specification.inputSchema(), specification.outputSchema(),
                    specification.dataClassification(), specification.requiredPermissions(), specification.allowedPrincipalTypes(),
                    specification.allowedAuthenticationMethods(), specification.audiences(), specification.riskLevel(),
                    specification.minimumApprovalMode(), specification.idempotencyMode(), specification.retryPolicyPayload(),
                    specification.costModelPayload(), specification.timeoutMillis(), specification.maxInputBytes(),
                    specification.maxOutputBytes(), specification.compensationCapabilityVersionId(), hash, actor,
                    null, null, null, now, now, 0L);
            capabilities.insertVersion(version);
            return version;
        });
    }

    @Override
    public AgentCapabilityExecutionTarget executionTarget() {
        return AgentCapabilityExecutionTarget.MCP;
    }

    /** Called under the capability selection lock. Never rediscover remotely inside the transaction. */
    @Override
    public void validate(SecurityContext context, AgentCapabilityVersion version) {
        requireAccess(context, "agent:capability:publish");
        var scope = MetadataOwner.tenant(context.appId(), context.tenantId());
        if (!scope.equals(version.scope()) || version.executionTarget() != executionTarget()
                || version.status() != AgentCapabilityVersionStatus.STAGED) throw forbidden();
        var specification = AgentCapabilitySpecification.from(version);
        AgentMcpCapabilitySchemas.Binding binding;
        try {
            binding = AgentMcpCapabilitySchemas.binding(specification);
        } catch (IllegalStateException invalid) {
            throw failure("AGENT_MCP_TOOL_SCHEMA_INVALID");
        }
        if (!version.contentHash().equals(AgentCapabilityContentHasher.sha256Hex(specification))) {
            throw failure("AGENT_MCP_TOOL_SCHEMA_INVALID");
        }
        var client = clients.get();
        if (client == null) throw failure("MCP_CLIENT_UNAVAILABLE");
        var connection = lockCurrent(scope, binding.connectionId(), binding.connectionVersionNo());
        if (!connection.code().equals(binding.connectionCode())) throw failure("AGENT_MCP_DISCOVERY_CONFIG_CHANGED");
        verifySchema(specification, currentSnapshot(connection, binding.snapshotId(), client));
    }

    private AgentMcpConnection lockCurrent(MetadataOwner scope, Long connectionId, long expectedVersion) {
        var connection = connections.lockById(scope, connectionId)
                .filter(row -> row.scope().equals(scope) && row.id().equals(connectionId))
                .orElseThrow(() -> failure("AGENT_MCP_CONNECTION_NOT_FOUND"));
        if (connection.versionNo() != expectedVersion || connection.status() != AgentMcpConnectionStatus.ACTIVE) {
            throw failure("AGENT_MCP_DISCOVERY_CONFIG_CHANGED");
        }
        return connection;
    }

    private AgentMcpDiscoverySnapshot currentSnapshot(AgentMcpConnection connection, Long snapshotId, AgentMcpClient client) {
        var snapshot = connections.findLatestDiscovery(connection.scope(), connection.id())
                .filter(row -> row.scope().equals(connection.scope()) && row.connectionId().equals(connection.id()))
                .orElseThrow(() -> failure("AGENT_MCP_SNAPSHOT_NOT_FOUND"));
        if (!snapshot.id().equals(snapshotId) || snapshot.connectionVersionNo() == null
                || snapshot.connectionVersionNo() != connection.versionNo()
                || snapshot.discoveryStatus() != AgentMcpDiscoveryStatus.SUCCEEDED
                || !client.credentialsMatch(connection, snapshot.credentialRevision())) {
            throw failure("AGENT_MCP_SNAPSHOT_NOT_CURRENT");
        }
        return snapshot;
    }

    private static void verifySchema(AgentCapabilitySpecification specification, AgentMcpDiscoverySnapshot snapshot) {
        try {
            AgentMcpCapabilitySchemas.verify(specification, snapshot);
        } catch (IllegalStateException invalid) {
            throw failure("AGENT_MCP_TOOL_SCHEMA_INVALID");
        }
    }

    private static void requireAccess(SecurityContext context, String capabilityPermission) {
        AgentCallerContexts.requireDirectoryOperator(context);
        if (!context.hasPermission("agent:mcp:publish") || !context.hasDataScope("agent:mcp", DataScopeType.ALL)
                || !context.hasPermission(capabilityPermission) || !context.hasDataScope("agent:capability", DataScopeType.ALL)) {
            throw forbidden();
        }
    }

    private static ApplicationException forbidden() {
        return new ApplicationException(ErrorType.FORBIDDEN, "AUTH_FORBIDDEN", "MCP and capability administration required");
    }

    private static NativeInstallationJournal.Key selectionKey(MetadataOwner scope, String code) {
        return new NativeInstallationJournal.Key("AGENT_CAPABILITY",
                new NativeMetadataOwner(MetadataScope.TENANT, scope.appId(), scope.tenantId()), code);
    }

    private static ApplicationException failure(String code) {
        return new ApplicationException(ErrorType.CONFLICT, code, code);
    }
}
