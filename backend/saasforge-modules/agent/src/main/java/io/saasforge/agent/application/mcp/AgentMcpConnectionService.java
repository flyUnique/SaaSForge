package io.saasforge.agent.application.mcp;


import io.saasforge.agent.port.mcp.AgentMcpCredentialManager;
import io.saasforge.agent.core.mcp.AgentMcpConnection;
import io.saasforge.agent.core.mcp.AgentMcpConnectionStatus;
import io.saasforge.agent.core.mcp.AgentMcpDiscoverySnapshot;
import io.saasforge.metadata.MetadataOwner;
import io.saasforge.agent.port.metadata.AgentMcpConnectionRepository;
import io.saasforge.error.ApplicationException;
import io.saasforge.error.ErrorType;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import org.springframework.transaction.support.TransactionOperations;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.function.Supplier;

public final class AgentMcpConnectionService {

    private static final int MAX_PAGE_SIZE = 500;

    private final AgentMcpConnectionRepository connections;
    private final TransactionOperations transactions;
    private final Supplier<Long> idSupplier;
    private final Clock clock;
    private final AgentMcpCredentialManager credentials;
    private final Supplier<io.saasforge.agent.port.mcp.AgentMcpClient> clients;

    public AgentMcpConnectionService(
            AgentMcpConnectionRepository connections,
            TransactionOperations transactions,
            Supplier<Long> idSupplier,
            Clock clock
    ) {
        this(connections, transactions, idSupplier, clock, () -> null);
    }

    public AgentMcpConnectionService(AgentMcpConnectionRepository connections, TransactionOperations transactions,
            Supplier<Long> idSupplier, Clock clock, Supplier<io.saasforge.agent.port.mcp.AgentMcpClient> clients) {
        this(connections, transactions, idSupplier, clock, clients, AgentMcpCredentialManager.UNCONFIGURED);
    }

    public AgentMcpConnectionService(AgentMcpConnectionRepository connections, TransactionOperations transactions,
            Supplier<Long> idSupplier, Clock clock, Supplier<io.saasforge.agent.port.mcp.AgentMcpClient> clients,
            AgentMcpCredentialManager credentials) {
        this.clients = clients;
        this.credentials = Objects.requireNonNull(credentials);
        this.connections = Objects.requireNonNull(connections, "connections must not be null");
        this.transactions = Objects.requireNonNull(transactions, "transactions must not be null");
        this.idSupplier = Objects.requireNonNull(idSupplier, "idSupplier must not be null");
        this.clock = Objects.requireNonNull(clock, "clock must not be null");
    }

    public AgentMcpViews.ConnectionView create(
            SecurityContext context,
            AgentMcpCommands.CreateConnection command
    ) {
        return transactions.execute(status -> {
            MetadataOwner scope = tenantScope(context);
            if (connections.findByCode(scope, command.code()).isPresent()) {
                throw conflict("AGENT_MCP_CONNECTION_CONFLICT", "agent MCP connection code already exists");
            }
            Instant now = Instant.now(clock);
            AgentMcpConnection connection = AgentMcpConnection.create(
                    idSupplier.get(),
                    scope,
                    command.code(),
                    command.name(),
                    command.description(),
                    command.transport(),
                    command.endpointUri(),
                    command.egressPolicy(),
                    actorType(context),
                    actorId(context),
                    now
            );
            connections.insert(connection);
            credentials.replace(context, null, connection, command.credentialBindings());
            return connectionView(context, connection);
        });
    }

    public AgentMcpViews.ConnectionPage list(
            SecurityContext context,
            int pageSize,
            Long afterConnectionId
    ) {
        MetadataOwner scope = tenantScope(context);
        int limit = pageSize(pageSize);
        List<AgentMcpConnection> rows = connections.list(
                scope,
                afterConnectionId == null ? 0L : Math.max(0L, afterConnectionId),
                limit + 1
        );
        Long next = rows.size() > limit ? rows.get(limit - 1).id() : null;
        return new AgentMcpViews.ConnectionPage(
                rows.stream().limit(limit).map(connection -> connectionView(context, connection)).toList(),
                next
        );
    }

    public AgentMcpViews.ConnectionView get(SecurityContext context, Long connectionId) {
        return connectionView(context, exactConnection(tenantScope(context), connectionId));
    }

    public AgentMcpViews.ConnectionView update(
            SecurityContext context,
            AgentMcpCommands.UpdateConnection command
    ) {
        return transactions.execute(status -> {
            MetadataOwner scope = tenantScope(context);
            AgentMcpConnection existing = connections.lockById(scope, command.connectionId())
                    .orElseThrow(AgentMcpConnectionService::notFound);
            if (existing.versionNo() != command.expectedVersionNo()) {
                throw conflict("AGENT_MCP_CONNECTION_CONFLICT", "agent MCP connection version conflict");
            }
            AgentMcpConnection next = existing.updateConfig(
                    command.name(),
                    command.description(),
                    command.transport(),
                    command.endpointUri(),
                    command.egressPolicy() == null ? existing.egressPolicy() : command.egressPolicy(),
                    existing.status(),
                    actorType(context),
                    actorId(context),
                    Instant.now(clock)
            );
            if (!connections.updateIfVersionMatches(next, command.expectedVersionNo())) {
                throw conflict("AGENT_MCP_CONNECTION_CONFLICT", "agent MCP connection version conflict");
            }
            credentials.replace(context, existing, next, command.credentialBindings());
            return connectionView(context, next);
        });
    }







    private AgentMcpConnection exactConnection(MetadataOwner scope, Long connectionId) {
        Objects.requireNonNull(scope, "scope must not be null");
        return connections.findById(scope, connectionId)
                .orElseThrow(AgentMcpConnectionService::notFound);
    }

    private static ApplicationException notFound() {
        return new ApplicationException(ErrorType.NOT_FOUND, "AGENT_MCP_CONNECTION_NOT_FOUND", "agent MCP connection not found");
    }

    private AgentMcpViews.ConnectionView connectionView(SecurityContext context, AgentMcpConnection connection) {
        var snapshot = connections.findLatestDiscovery(connection.scope(), connection.id()).orElse(null);
        boolean current = snapshot != null && snapshot.connectionVersionNo() == connection.versionNo();
        var client = clients.get();
        String reason = connection.status() != AgentMcpConnectionStatus.ACTIVE ? "MCP_CONNECTION_DISABLED"
                : client == null ? "MCP_CLIENT_UNAVAILABLE" : client.unavailableReason(connection);
        if (reason != null) current = false;
        if (reason == null && current && snapshot.discoveryStatus() == io.saasforge.agent.core.mcp.AgentMcpDiscoveryStatus.SUCCEEDED
                && !client.credentialsMatch(connection, snapshot.credentialRevision())) {
            current = false;
        }
        if (reason == null && !current) {
            reason = "MCP_DISCOVERY_REQUIRED";
        }
        if (reason == null && snapshot.discoveryStatus() != io.saasforge.agent.core.mcp.AgentMcpDiscoveryStatus.SUCCEEDED) {
            reason = snapshot.failureCode();
        }
        return new AgentMcpViews.ConnectionView(
                connection.id(),
                connection.scope().appId(),
                connection.scope().tenantId(),
                connection.code(),
                connection.name(),
                connection.description(),
                connection.transport(),
                connection.endpointUri(),
                credentials.view(context, connection),
                connection.status(),
                connection.createdByType(),
                connection.createdById(),
                connection.createdAt(),
                connection.updatedByType(),
                connection.updatedById(),
                connection.updatedAt(),
                connection.versionNo(),
                connection.egressPolicy(),
                snapshot == null ? null : snapshotView(snapshot),
                current,
                reason
        );
    }

    public static AgentMcpViews.DiscoverySnapshotView snapshotView(AgentMcpDiscoverySnapshot snapshot) {
        return new AgentMcpViews.DiscoverySnapshotView(
                snapshot.id(),
                snapshot.scope().appId(),
                snapshot.scope().tenantId(),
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


    private static MetadataOwner tenantScope(SecurityContext context) {
        Objects.requireNonNull(context, "context must not be null");
        return MetadataOwner.tenant(context.appId(), context.tenantId());
    }

    private static PrincipalType actorType(SecurityContext context) {
        return context.actor().actorType();
    }

    private static Long actorId(SecurityContext context) {
        return context.actor().actorId();
    }

    private static int pageSize(int requested) {
        if (requested <= 0) {
            return 20;
        }
        return Math.min(requested, MAX_PAGE_SIZE);
    }

    private static ApplicationException badRequest(String code, String message) {
        return new ApplicationException(ErrorType.BAD_REQUEST, code, message);
    }

    private static ApplicationException conflict(String code, String message) {
        return new ApplicationException(ErrorType.CONFLICT, code, message);
    }
}
