package io.saasforge.agent.application.runtime;


import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;
import io.saasforge.agent.core.approval.AgentApprovalMode;
import io.saasforge.agent.core.budget.AgentBudgetUnit;
import io.saasforge.agent.core.capability.AgentCapabilityExecutionTarget;
import io.saasforge.agent.core.capability.AgentCapabilityIdempotencyMode;
import io.saasforge.agent.core.capability.AgentCapabilityKind;
import io.saasforge.agent.core.capability.AgentCapabilityRef;
import io.saasforge.agent.core.capability.AgentCapabilityRiskLevel;
import io.saasforge.agent.core.capability.AgentCapabilityVersion;
import io.saasforge.agent.core.capability.AgentCapabilityVersionStatus;
import io.saasforge.agent.core.mcp.AgentMcpConnection;
import io.saasforge.agent.core.mcp.AgentMcpConnectionStatus;
import io.saasforge.agent.core.mcp.AgentMcpDiscoverySnapshot;
import io.saasforge.agent.core.mcp.AgentMcpTransport;
import io.saasforge.metadata.MetadataOwner;
import io.saasforge.agent.core.thread.AgentDataClassification;
import io.saasforge.agent.port.mcp.AgentMcpClient;
import io.saasforge.agent.port.mcp.AgentMcpToolCallCommand;
import io.saasforge.agent.port.mcp.AgentMcpToolCallResult;
import io.saasforge.agent.port.metadata.AgentMcpConnectionRepository;
import io.saasforge.agent.port.runtime.CapabilityDispatchResult;
import io.saasforge.agent.port.runtime.CapabilityExecuted;
import io.saasforge.agent.port.runtime.CapabilityExecutionCommand;
import io.saasforge.agent.port.runtime.CapabilityRejected;
import io.saasforge.security.AppContext;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.DataScopeType;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.SecurityDataScope;
import io.saasforge.security.TenantContext;

import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

class McpCapabilityExecutorTest {

    private static final ObjectMapper OBJECT_MAPPER = new tools.jackson.databind.json.JsonMapper();
    private static final Long APP_ID = 22L;
    private static final Long TENANT_ID = 11L;
    private static final MetadataOwner METADATA_SCOPE = MetadataOwner.tenant(APP_ID, TENANT_ID);
    private static final AgentCapabilityRef CAPABILITY_REF =
            AgentCapabilityRef.of("tenant.mcp.search-company", 1);
    private static final String HASH = "a".repeat(64);
    private static final Instant NOW = Instant.parse("2026-08-28T02:00:00Z");

    private final InMemoryMcpConnectionRepository repository = new InMemoryMcpConnectionRepository();
    private final CapturingMcpClient client = new CapturingMcpClient();
    private final McpCapabilityExecutor executor = new McpCapabilityExecutor(repository, client, OBJECT_MAPPER);

    @Test
    void supportsOnlyMcpToolCapabilityWithVersionedMcpConfig() {
        repository.connections.add(connection("hk-registry", AgentMcpConnectionStatus.ACTIVE));
        assertThat(executor.supports(capabilityVersion(AgentCapabilityExecutionTarget.MCP, mcpInputSchema())))
                .isTrue();
        assertThat(executor.supports(capabilityVersion(AgentCapabilityExecutionTarget.LOCAL_TRUSTED, mcpInputSchema())))
                .isFalse();
        assertThat(executor.supports(capabilityVersion(
                AgentCapabilityExecutionTarget.MCP,
                OBJECT_MAPPER.createObjectNode().put("type", "object")
        ))).isFalse();
    }

    @Test
    void uncertainMcpReceiptCannotBecomeSuccessfulToolOutput() {
        repository.connections.add(connection("hk-registry", AgentMcpConnectionStatus.ACTIVE));
        client.nextResult =
                new AgentMcpToolCallResult(
                        OBJECT_MAPPER.createArrayNode(),
                        OBJECT_MAPPER.createObjectNode(),
                        true,
                        true);
        assertThatThrownBy(
                        () ->
                                executor.execute(
                                        command(
                                                capabilityVersion(
                                                        AgentCapabilityExecutionTarget.MCP,
                                                        mcpInputSchema()))))
                .hasMessage("AGENT_TOOL_OUTCOME_UNKNOWN");
    }

    @Test
    void executesMcpToolThroughTenantConnectionWithSafeEnvelope() {
        repository.connections.add(connection("hk-registry", AgentMcpConnectionStatus.ACTIVE));
        client.nextResult = AgentMcpToolCallResult.succeeded(
                OBJECT_MAPPER.createArrayNode().add(OBJECT_MAPPER.createObjectNode()
                        .put("type", "text")
                        .put("text", "Company found")),
                OBJECT_MAPPER.createObjectNode().put("companyNo", "1234567"),
                false
        );

        CapabilityExecuted result = (CapabilityExecuted) executor.execute(command(
                capabilityVersion(AgentCapabilityExecutionTarget.MCP, mcpInputSchema())
        ));

        assertThat(result.toolCallId()).isEqualTo(3001L);
        assertThat(result.usage().amounts()).containsEntry(AgentBudgetUnit.TOOL_CALL, BigDecimal.ONE);
        assertThat(result.output().path("schemaVersion").asText())
                .isEqualTo(McpCapabilityExecutor.RESULT_SCHEMA_VERSION);
        assertThat(result.output().path("connectionCode").asText()).isEqualTo("hk-registry");
        assertThat(result.output().path("toolName").asText()).isEqualTo("searchCompany");
        assertThat(result.output().path("isError").asBoolean()).isFalse();
        assertThat(result.output().path("content").get(0).path("text").asText())
                .isEqualTo("Company found");
        assertThat(result.output().path("structuredContent").path("companyNo").asText())
                .isEqualTo("1234567");

        AgentMcpToolCallCommand mcpCommand = client.commands.getFirst();
        assertThat(mcpCommand.connection().code()).isEqualTo("hk-registry");
        assertThat(mcpCommand.context()).isEqualTo(securityContext());
        assertThat(mcpCommand.toolName()).isEqualTo("searchCompany");
        assertThat(mcpCommand.arguments().path("name").asText()).isEqualTo("Acme");
        assertThat(mcpCommand.timeout()).isEqualTo(Duration.ofSeconds(5));
        assertThat(mcpCommand.idempotencyKey()).isEqualTo("tool-call:" + "c".repeat(64));
    }

    @Test
    void rejectsInvalidConfigMissingOrDisabledConnectionWithoutLeakingDetails() {
        CapabilityDispatchResult invalidConfig = executor.execute(command(capabilityVersion(
                AgentCapabilityExecutionTarget.MCP,
                OBJECT_MAPPER.createObjectNode().put("type", "object")
                        .set(McpCapabilityExecutor.CONFIG_EXTENSION, OBJECT_MAPPER.createObjectNode()
                                .put("connectionCode", "hk-registry"))
        )));
        assertThat(invalidConfig).isInstanceOfSatisfying(CapabilityRejected.class, rejected ->
                assertThat(rejected.policyCode()).isEqualTo(McpCapabilityExecutor.CONFIG_INVALID));

        CapabilityDispatchResult missingConnection = executor.execute(command(capabilityVersion(
                AgentCapabilityExecutionTarget.MCP,
                mcpInputSchema()
        )));
        assertThat(missingConnection).isInstanceOfSatisfying(CapabilityRejected.class, rejected -> {
            assertThat(rejected.policyCode()).isEqualTo(McpCapabilityExecutor.CONNECTION_UNAVAILABLE);
            assertThat(rejected.safeMessage()).doesNotContain("https://");
        });

        repository.connections.add(connection("hk-registry", AgentMcpConnectionStatus.DISABLED));
        CapabilityDispatchResult disabledConnection = executor.execute(command(capabilityVersion(
                AgentCapabilityExecutionTarget.MCP,
                mcpInputSchema()
        )));
        assertThat(disabledConnection).isInstanceOfSatisfying(CapabilityRejected.class, rejected ->
                assertThat(rejected.policyCode()).isEqualTo(McpCapabilityExecutor.CONNECTION_DISABLED));
    }

    @Test
    void wrapsMcpClientRuntimeFailureWithoutRawPayload() {
        repository.connections.add(connection("hk-registry", AgentMcpConnectionStatus.ACTIVE));
        client.failure = new IllegalStateException("raw-secret-token");

        assertThatThrownBy(() -> executor.execute(command(capabilityVersion(
                AgentCapabilityExecutionTarget.MCP,
                mcpInputSchema()
        ))))
                .isInstanceOf(RuntimeException.class)
                .hasMessageContaining("agent MCP capability execution failed")
                .hasMessageNotContaining("raw-secret-token");
    }

    @Test
    void refusesForgedSchemaAndCrossAppSnapshotBindingBeforeClientCall() {
        repository.connections.add(connection("hk-registry", AgentMcpConnectionStatus.ACTIVE));
        var forged = mcpInputSchema();
        forged.remove("required");
        assertThat(executor.execute(command(capabilityVersion(AgentCapabilityExecutionTarget.MCP, forged))))
                .isInstanceOfSatisfying(CapabilityRejected.class, rejected ->
                        assertThat(rejected.policyCode()).isEqualTo("AGENT_MCP_TOOL_SCHEMA_DRIFT"));
        var cross = mcpInputSchema();
        ((ObjectNode) cross.get(McpCapabilityExecutor.CONFIG_EXTENSION))
                .put("connectionId", "9002");
        assertThat(executor.execute(command(capabilityVersion(AgentCapabilityExecutionTarget.MCP, cross))))
                .isInstanceOf(CapabilityRejected.class);
        assertThat(client.commands).isEmpty();
    }

    private static CapabilityExecutionCommand command(AgentCapabilityVersion capabilityVersion) {
        return new CapabilityExecutionCommand(
                securityContext(),
                capabilityVersion,
                1001L,
                2001L,
                3001L,
                4001L,
                OBJECT_MAPPER.createObjectNode().put("name", "Acme"),
                "tool-call:" + "c".repeat(64)
        );
    }

    private static AgentCapabilityVersion capabilityVersion(
            AgentCapabilityExecutionTarget executionTarget,
            JsonNode inputSchema
    ) {
        return new AgentCapabilityVersion(
                7001L,
                METADATA_SCOPE,
                6001L,
                CAPABILITY_REF,
                AgentCapabilityKind.TOOL,
                executionTarget,
                AgentCapabilityVersionStatus.ACTIVE,
                inputSchema,
                io.saasforge.agent.application.mcp.AgentMcpToolSchemas.outputSchema(tool()),
                AgentDataClassification.INTERNAL,
                Set.of("agent:mcp:execute"),
                Set.of(PrincipalType.SYS_USER),
                Set.of(AuthenticationMethod.BEARER),
                Set.of("agent-runtime"),
                AgentCapabilityRiskLevel.READ_ONLY,
                AgentApprovalMode.NONE,
                AgentCapabilityIdempotencyMode.IDEMPOTENCY_KEY_REQUIRED,
                OBJECT_MAPPER.createObjectNode(),
                OBJECT_MAPPER.createObjectNode(),
                30_000L,
                4096L,
                8192L,
                null,
                HASH,
                501L,
                NOW,
                null,
                null,
                NOW,
                NOW,
                0L
        );
    }

    private static ObjectNode mcpInputSchema() {
        ObjectNode schema = OBJECT_MAPPER.createObjectNode();
        schema.put("type", "object");
        schema.putObject("properties").putObject("name").put("type", "string");
        schema.putArray("required").add("name");
        schema.putObject(McpCapabilityExecutor.CONFIG_EXTENSION)
                .put("connectionCode", "hk-registry")
                .put("connectionId", "9001")
                .put("connectionVersionNo", 1L)
                .put("snapshotId", "8001")
                .put("schemaDigest", AgentMcpDiscoverySnapshot.schemaDigest(OBJECT_MAPPER.createArrayNode().add(tool()), OBJECT_MAPPER.createArrayNode(), OBJECT_MAPPER.createArrayNode(), OBJECT_MAPPER.createArrayNode()))
                .put(
                        "toolSchemaDigest",
                        io.saasforge.agent.application.mcp.AgentMcpToolSchemas.toolSchemaDigest(
                                tool()))
                .put("toolName", "searchCompany")
                .put("timeoutMillis", 5_000L);
        return schema;
    }

    private static ObjectNode tool() {
        ObjectNode input = OBJECT_MAPPER.createObjectNode().put("type", "object");
        input.putObject("properties").putObject("name").put("type", "string");
        input.putArray("required").add("name");
        ObjectNode tool = OBJECT_MAPPER.createObjectNode().put("name", "searchCompany");
        tool.set("inputSchema", input);
        return tool;
    }

    private static AgentMcpConnection connection(String code, AgentMcpConnectionStatus status) {
        return AgentMcpConnection.create(
                9001L,
                METADATA_SCOPE,
                code,
                "HK Registry",
                "Company registry MCP",
                AgentMcpTransport.STREAMABLE_HTTP,
                "https://mcp.example.com/mcp",
                OBJECT_MAPPER.createObjectNode(),
                PrincipalType.SYS_USER,
                501L,
                NOW
        ).updateConfig(
                "HK Registry",
                "Company registry MCP",
                AgentMcpTransport.STREAMABLE_HTTP,
                "https://mcp.example.com/mcp",
                OBJECT_MAPPER.createObjectNode(),
                status,
                PrincipalType.SYS_USER,
                501L,
                NOW
        );
    }

    private static SecurityContext securityContext() {
        return new SecurityContext(
                new TenantContext(TENANT_ID, "tenant-11", "COMPANY", "Tenant 11", 1L),
                new AppContext(APP_ID, "platform", "Platform Console", 1L),
                Set.of(TENANT_ID),
                new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, 501L, "Admin", "INTERNAL"),
                Set.of("TENANT_ADMIN"),
                Set.of("agent:mcp:execute"),
                List.of(new SecurityDataScope("agent:mcp", DataScopeType.ALL, null)),
                null,
                Set.of(),
                Set.of(),
                "trace-mcp-tool",
                AuthenticationMethod.BEARER,
                9901L
        );
    }

    private static final class CapturingMcpClient implements AgentMcpClient {

        private final List<AgentMcpToolCallCommand> commands = new ArrayList<>();
        private AgentMcpToolCallResult nextResult;
        private RuntimeException failure;

        @Override
        public AgentMcpToolCallResult callTool(AgentMcpToolCallCommand command) {
            if (failure != null) {
                throw failure;
            }
            commands.add(command);
            return nextResult;
        }
    }

    private static final class InMemoryMcpConnectionRepository implements AgentMcpConnectionRepository {

        private final List<AgentMcpConnection> connections = new ArrayList<>();

        @Override
        public void insert(AgentMcpConnection connection) {
            connections.add(connection);
        }

        @Override
        public Optional<AgentMcpConnection> findById(MetadataOwner scope, Long connectionId) {
            return connections.stream()
                    .filter(connection -> connection.scope().equals(scope))
                    .filter(connection -> connection.id().equals(connectionId))
                    .findFirst();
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
            return false;
        }

        @Override
        public int nextDiscoverySnapshotNo(MetadataOwner scope, Long connectionId) {
            return 1;
        }

        @Override
        public Optional<AgentMcpDiscoverySnapshot> findLatestDiscovery(MetadataOwner scope, Long connectionId) {
            return findDiscoveryById(scope, connectionId, 8001L);
        }

        @Override
        public Optional<AgentMcpDiscoverySnapshot> findDiscoveryById(MetadataOwner scope, Long connectionId, Long snapshotId) {
            if (!scope.equals(METADATA_SCOPE) || connectionId != 9001L || snapshotId != 8001L) {
                return Optional.empty();
            }
            return Optional.of(AgentMcpDiscoverySnapshot.succeeded(8001L, scope, connectionId, 1, OBJECT_MAPPER.createArrayNode().add(tool()), OBJECT_MAPPER.createArrayNode(), OBJECT_MAPPER.createArrayNode(), tools.jackson.databind.node.JsonNodeFactory.instance.arrayNode(), PrincipalType.SYS_USER, 501L, NOW, 1L));
        }

        @Override
        public void insertDiscoverySnapshot(AgentMcpDiscoverySnapshot snapshot) {
            Objects.requireNonNull(snapshot, "snapshot must not be null");
        }

        @Override
        public java.util.Optional<io.saasforge.agent.core.mcp.AgentMcpConnection> lockById(io.saasforge.metadata.MetadataOwner scope, Long connectionId) {
                throw new UnsupportedOperationException("MCP connection locking is not configured");
            }
    }
}
