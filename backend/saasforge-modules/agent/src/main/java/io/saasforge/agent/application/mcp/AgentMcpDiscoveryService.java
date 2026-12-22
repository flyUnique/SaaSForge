package io.saasforge.agent.application.mcp;


import tools.jackson.databind.node.JsonNodeFactory;
import io.saasforge.agent.core.mcp.AgentMcpConnection;
import io.saasforge.agent.core.mcp.AgentMcpConnectionStatus;
import io.saasforge.agent.core.mcp.AgentMcpDiscoverySnapshot;
import io.saasforge.metadata.MetadataOwner;
import io.saasforge.agent.port.mcp.AgentMcpClient;
import io.saasforge.agent.port.mcp.AgentMcpDiscoveryResult;
import io.saasforge.agent.port.mcp.AgentMcpExecution;
import io.saasforge.agent.port.metadata.AgentMcpConnectionRepository;
import io.saasforge.error.ApplicationException;
import io.saasforge.error.ErrorType;
import io.saasforge.security.SecurityContext;
import org.springframework.transaction.support.TransactionOperations;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.function.Supplier;

/** Network probing is deliberately outside the transaction and connection row lock. */
public final class AgentMcpDiscoveryService {
    private final AgentMcpConnectionRepository connections;
    private final Supplier<AgentMcpClient> clients;
    private final TransactionOperations transactions;
    private final Supplier<Long> ids;
    private final Clock clock;

    public AgentMcpDiscoveryService(AgentMcpConnectionRepository connections, Supplier<AgentMcpClient> clients,
            TransactionOperations transactions, Supplier<Long> ids, Clock clock) {
        this.connections = connections;
        this.clients = clients;
        this.transactions = transactions;
        this.ids = ids;
        this.clock = clock;
    }

    public AgentMcpDiscoverySnapshot discover(SecurityContext context, Long connectionId) {
        MetadataOwner scope = MetadataOwner.tenant(context.appId(), context.tenantId());
        AgentMcpConnection source = connections.findById(scope, connectionId).orElseThrow(() -> failure(
                "AGENT_MCP_CONNECTION_NOT_FOUND", ErrorType.NOT_FOUND));
        if (source.status() != AgentMcpConnectionStatus.ACTIVE) {
            throw failure("AGENT_MCP_CONNECTION_DISABLED", ErrorType.BAD_REQUEST);
        }
        AgentMcpDiscoveryResult probe;
        String admittedRevision = "none";
        AgentMcpClient client = clients.get();
        try {
            if (client != null) admittedRevision = client.credentialRevision(source);
            probe = client == null ? failed("MCP_CLIENT_UNAVAILABLE") : client.discover(source, Duration.ofSeconds(30), new AgentMcpExecution.Discovery(context, admittedRevision));
            if (probe == null) {
                probe = failed("MCP_DISCOVERY_FAILED");
            }
        } catch (RuntimeException exception) {
            probe = failed("MCP_DISCOVERY_FAILED");
        }
        AgentMcpDiscoveryResult result = probe;
        String expectedRevision = admittedRevision;
        return transactions.execute(status -> {
            AgentMcpConnection current = connections.lockById(scope, connectionId).orElseThrow(() -> failure(
                    "AGENT_MCP_CONNECTION_NOT_FOUND", ErrorType.NOT_FOUND));
            if (current.versionNo() != source.versionNo()) {
                throw failure("AGENT_MCP_DISCOVERY_CONFIG_CHANGED", ErrorType.CONFLICT);
            }
            int number = connections.nextDiscoverySnapshotNo(scope, connectionId);
            Instant now = Instant.now(clock);
            AgentMcpDiscoverySnapshot snapshot;
            if (result.failureCode() == null) {
                client.requireDiscoveryAuthority(current, new AgentMcpExecution.Discovery(context, expectedRevision));
                if (!client.credentialsMatch(current, expectedRevision)) {
                    throw failure("AGENT_MCP_DISCOVERY_CREDENTIAL_CHANGED", ErrorType.CONFLICT);
                }
                snapshot = AgentMcpDiscoverySnapshot.succeeded(ids.get(), scope, connectionId, number, result.tools(), result.resources(), result.prompts(), result.resourceTemplates(), context.actor().actorType(), context.actor().actorId(), now, source.versionNo(), expectedRevision);
            } else {
                // Adapter failure text and server messages never become metadata or ordinary logs.
                String code = result.failureCode().matches("MCP_[A-Z0-9_]{1,80}") ? result.failureCode() : "MCP_DISCOVERY_FAILED";
                snapshot = AgentMcpDiscoverySnapshot.failed(ids.get(), scope, connectionId, number, code, "MCP discovery failed", context.actor().actorType(), context.actor().actorId(), now, source.versionNo());
            }
            connections.insertDiscoverySnapshot(snapshot);
            return snapshot;
        });
    }

    private static AgentMcpDiscoveryResult failed(String code) {
        var empty = JsonNodeFactory.instance.arrayNode();
        return new AgentMcpDiscoveryResult(empty, empty, empty, code);
    }

    private static ApplicationException failure(String code, ErrorType type) {
        return new ApplicationException(type, code, code);
    }
}
