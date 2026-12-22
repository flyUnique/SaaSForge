package io.saasforge.agent.application.mcp;


import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;
import io.saasforge.agent.core.mcp.AgentMcpConnection;
import io.saasforge.agent.core.mcp.AgentMcpConnectionStatus;
import io.saasforge.agent.core.mcp.AgentMcpDiscoverySnapshot;
import io.saasforge.agent.core.mcp.AgentMcpDiscoveryStatus;
import io.saasforge.agent.core.mcp.AgentMcpTransport;
import io.saasforge.metadata.MetadataOwner;
import io.saasforge.agent.port.metadata.AgentMcpConnectionRepository;
import io.saasforge.error.ApplicationException;
import io.saasforge.security.AppContext;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.DataScopeType;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.SecurityDataScope;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionOperations;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Queue;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AgentMcpConnectionServiceTest {

    private static final Instant NOW = Instant.parse("2026-08-27T14:40:00Z");
    private static final ObjectMapper OBJECT_MAPPER = new tools.jackson.databind.json.JsonMapper();
    private static final String DIGEST = "b".repeat(64);

    @Test
    void createListAndGetDeriveTenantScopeAndConfigAuditActorFromSecurityContext() {
        InMemoryMcpConnectionRepository repository = new InMemoryMcpConnectionRepository();
        AgentMcpConnectionService service = service(repository, 1001L);

        AgentMcpViews.ConnectionView created = service.create(tenantContext(11L), createCommand("github"));

        assertThat(created.connectionId()).isEqualTo(1001L);
        assertThat(created.appId()).isEqualTo(22L);
        assertThat(created.tenantId()).isEqualTo(11L);
        assertThat(created.connectionCode()).isEqualTo("github");
        assertThat(created.credentialBindings()).isEmpty();
        assertThat(repository.connections).singleElement().satisfies(saved -> {
            assertThat(saved.scope()).isEqualTo(MetadataOwner.tenant(22L, 11L));
            assertThat(saved.createdByType()).isEqualTo(PrincipalType.SYS_USER);
            assertThat(saved.createdById()).isEqualTo(501L);
            assertThat(saved.updatedByType()).isNull();
            assertThat(saved.updatedById()).isNull();
        });

        AgentMcpViews.ConnectionPage page = service.list(tenantContext(11L), 20, null);
        assertThat(page.items()).extracting(AgentMcpViews.ConnectionView::connectionCode)
                .containsExactly("github");
        assertThat(page.nextConnectionId()).isNull();
        assertThat(service.get(tenantContext(11L), 1001L).connectionName()).isEqualTo("GitHub");
    }

    @Test
    void tenantCannotReadOrMutateOtherTenantConnectionWithSameCode() {
        InMemoryMcpConnectionRepository repository = new InMemoryMcpConnectionRepository();
        repository.connections.add(connection(1001L, 11L, "github", AgentMcpConnectionStatus.ACTIVE, 0L));
        repository.connections.add(connection(1002L, 12L, "github", AgentMcpConnectionStatus.ACTIVE, 0L));
        AgentMcpConnectionService service = service(repository, 2001L);

        assertThatThrownBy(() -> service.get(tenantContext(11L), 1002L))
                .isInstanceOf(ApplicationException.class)
                .extracting("errorCode")
                .isEqualTo("AGENT_MCP_CONNECTION_NOT_FOUND");

        assertThatThrownBy(() -> service.update(tenantContext(11L), updateCommand(1002L, 0L)))
                .isInstanceOf(ApplicationException.class)
                .extracting("errorCode")
                .isEqualTo("AGENT_MCP_CONNECTION_NOT_FOUND");

        assertThat(service.get(tenantContext(11L), 1001L).connectionId()).isEqualTo(1001L);
    }

    @Test
    void updateUsesOptimisticVersionAndServerActor() {
        InMemoryMcpConnectionRepository repository = new InMemoryMcpConnectionRepository();
        repository.connections.add(connection(1001L, 11L, "github", AgentMcpConnectionStatus.ACTIVE, 3L));
        AgentMcpConnectionService service = service(repository, 2001L);

        AgentMcpViews.ConnectionView updated = service.update(tenantContext(11L), updateCommand(1001L, 3L));

        assertThat(updated.status()).isEqualTo(AgentMcpConnectionStatus.ACTIVE);
        assertThat(updated.versionNo()).isEqualTo(4L);
        assertThat(repository.lastExpectedVersionNo).isEqualTo(3L);
        assertThat(repository.connections).singleElement().satisfies(next -> {
            assertThat(next.updatedByType()).isEqualTo(PrincipalType.SYS_USER);
            assertThat(next.updatedById()).isEqualTo(501L);
            assertThat(next.updatedAt()).isEqualTo(NOW);
            assertThat(next.endpointUri()).isEqualTo("https://mcp.example.test/v2");
        });

        assertThatThrownBy(() -> service.update(tenantContext(11L), updateCommand(1001L, 3L)))
                .isInstanceOf(ApplicationException.class)
                .extracting("errorCode")
                .isEqualTo("AGENT_MCP_CONNECTION_CONFLICT");
    }



    @Test
    void rejectsUnknownTransportBeforeCreatingACommand() {
        assertThatThrownBy(() -> new tools.jackson.databind.json.JsonMapper().readValue(
                "{\"code\":\"registry\",\"name\":\"Registry\",\"transport\":\"HTTP_SSE\"}",
                AgentMcpCommands.CreateConnection.class))
                .isInstanceOf(tools.jackson.databind.exc.InvalidFormatException.class);
    }

    @Test
    void omittedCredentialsAndEgressOnDisablePreserveExistingSecurityRevision() {
        var repository = new InMemoryMcpConnectionRepository();
        var existing = connection(1001L, 11L, "github", AgentMcpConnectionStatus.ACTIVE, 0L);
        repository.connections.add(existing);
        var command = new AgentMcpCommands.UpdateConnection(1001L, "GitHub", null,
                AgentMcpTransport.STREAMABLE_HTTP, existing.endpointUri(), null, null,
                0L);
        service(repository, 9001L).update(tenantContext(11L), command);
        assertThat(repository.connections.getFirst().securityRevision()).isEqualTo(existing.securityRevision());
        assertThat(repository.connections.getFirst().egressPolicy()).isEqualTo(existing.egressPolicy());
    }

    private static AgentMcpConnectionService service(InMemoryMcpConnectionRepository repository, Long... ids) {
        Queue<Long> queue = new ArrayDeque<>(List.of(ids));
        return new AgentMcpConnectionService(
                repository,
                transactions(),
                () -> Optional.ofNullable(queue.poll()).orElse(9999L),
                Clock.fixed(NOW, ZoneOffset.UTC)
        );
    }

    private static TransactionOperations transactions() {
        return new TransactionOperations() {
            @Override
            public <T> T execute(TransactionCallback<T> action) {
                return action.doInTransaction(null);
            }
        };
    }

    private static AgentMcpCommands.CreateConnection createCommand(String code) {
        return new AgentMcpCommands.CreateConnection(
                code,
                "GitHub",
                "GitHub MCP",
                AgentMcpTransport.STREAMABLE_HTTP,
                "https://mcp.example.test/sse",
                List.of(),
                object().put("allowHosts", "mcp.example.test")
        );
    }

    private static AgentMcpCommands.UpdateConnection updateCommand(Long connectionId, long expectedVersionNo) {
        return new AgentMcpCommands.UpdateConnection(
                connectionId,
                "GitHub v2",
                "Updated",
                AgentMcpTransport.STREAMABLE_HTTP,
                "https://mcp.example.test/v2",
                null,
                object().put("allowHosts", "mcp.example.test"),
                expectedVersionNo
        );
    }

    private static AgentMcpConnection connection(
            Long id,
            Long tenantId,
            String code,
            AgentMcpConnectionStatus status,
            long versionNo
    ) {
        return new AgentMcpConnection(
                id,
                MetadataOwner.tenant(22L, tenantId),
                code,
                "GitHub",
                "GitHub MCP",
                AgentMcpTransport.STREAMABLE_HTTP,
                "https://mcp.example.test/sse",
                object().put("allowHosts", "mcp.example.test"),
                status,
                PrincipalType.SYS_USER,
                501L,
                NOW.minusSeconds(60),
                null,
                null,
                NOW.minusSeconds(60),
                versionNo,
                0L
        );
    }

    private static SecurityContext tenantContext(Long tenantId) {
        return new SecurityContext(
                new TenantContext(tenantId, "tenant-" + tenantId, "COMPANY", "Tenant " + tenantId, 1L),
                new AppContext(22L, "platform", "Platform Console", 1L),
                Set.of(tenantId),
                new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, 501L, "Admin", "INTERNAL"),
                Set.of("TENANT_ADMIN"),
                Set.of("agent:mcp:manage"),
                List.of(new SecurityDataScope("agent:mcp", DataScopeType.ALL, null)),
                null,
                Set.of(),
                Set.of(),
                "trace-mcp",
                AuthenticationMethod.BEARER,
                9901L
        );
    }

    private static ObjectNode object() {
        return OBJECT_MAPPER.createObjectNode();
    }

    private static ArrayNode array(JsonNode first) {
        return OBJECT_MAPPER.createArrayNode().add(first);
    }

    private static final class InMemoryMcpConnectionRepository implements AgentMcpConnectionRepository {

        private final List<AgentMcpConnection> connections = new ArrayList<>();
        private final List<AgentMcpDiscoverySnapshot> snapshots = new ArrayList<>();
        private Long lastExpectedVersionNo;

        @Override
        public void insert(AgentMcpConnection connection) {
            connections.add(Objects.requireNonNull(connection, "connection must not be null"));
        }

        @Override
        public Optional<AgentMcpConnection> findById(MetadataOwner scope, Long connectionId) {
            return connections.stream()
                    .filter(connection -> connection.scope().equals(scope))
                    .filter(connection -> connection.id().equals(connectionId))
                    .findFirst();
        }

        @Override
        public Optional<AgentMcpConnection> lockById(MetadataOwner scope, Long connectionId) {
            return findById(scope, connectionId);
        }

        @Override
        public Optional<AgentMcpConnection> findByCode(MetadataOwner scope, String code) {
            return connections.stream()
                    .filter(connection -> connection.scope().equals(scope))
                    .filter(connection -> connection.code().equals(code))
                    .findFirst();
        }

        @Override
        public List<AgentMcpConnection> list(MetadataOwner scope, long afterIdExclusive, int limit) {
            return connections.stream()
                    .filter(connection -> connection.scope().equals(scope))
                    .filter(connection -> connection.id() > afterIdExclusive)
                    .sorted(Comparator.comparing(AgentMcpConnection::id))
                    .limit(limit)
                    .toList();
        }

        @Override
        public boolean updateIfVersionMatches(AgentMcpConnection connection, long expectedVersionNo) {
            lastExpectedVersionNo = expectedVersionNo;
            for (int index = 0; index < connections.size(); index++) {
                AgentMcpConnection existing = connections.get(index);
                if (existing.scope().equals(connection.scope())
                        && existing.id().equals(connection.id())
                        && existing.versionNo() == expectedVersionNo) {
                    connections.set(index, connection);
                    return true;
                }
            }
            return false;
        }

        @Override
        public int nextDiscoverySnapshotNo(MetadataOwner scope, Long connectionId) {
            return snapshots.stream()
                    .filter(snapshot -> snapshot.scope().equals(scope))
                    .filter(snapshot -> snapshot.connectionId().equals(connectionId))
                    .map(AgentMcpDiscoverySnapshot::snapshotNo)
                    .max(Integer::compareTo)
                    .orElse(0) + 1;
        }

        @Override
        public void insertDiscoverySnapshot(AgentMcpDiscoverySnapshot snapshot) {
            snapshots.add(Objects.requireNonNull(snapshot, "snapshot must not be null"));
        }

        @Override
        public java.util.Optional<io.saasforge.agent.core.mcp.AgentMcpDiscoverySnapshot> findLatestDiscovery(io.saasforge.metadata.MetadataOwner scope, Long connectionId) {
                return java.util.Optional.empty();
            }

        @Override
        public java.util.Optional<io.saasforge.agent.core.mcp.AgentMcpDiscoverySnapshot> findDiscoveryById(io.saasforge.metadata.MetadataOwner scope, Long connectionId, Long snapshotId) {
                return java.util.Optional.empty();
            }
    }
}
