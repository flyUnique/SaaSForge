package io.saasforge.app.agent;


import io.saasforge.agent.port.runtime.AgentCurrentSecurityContextResolver;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.agent.application.mcp.AgentMcpStageToolCommand;
import io.saasforge.agent.core.approval.AgentApprovalMode;
import io.saasforge.agent.core.capability.AgentCapability;
import io.saasforge.agent.core.capability.AgentCapabilityExecutionTarget;
import io.saasforge.agent.core.capability.AgentCapabilityIdempotencyMode;
import io.saasforge.agent.core.capability.AgentCapabilityKind;
import io.saasforge.agent.core.capability.AgentCapabilityRef;
import io.saasforge.agent.core.capability.AgentCapabilityRiskLevel;
import io.saasforge.agent.core.capability.AgentCapabilityStatus;
import io.saasforge.agent.core.capability.AgentCapabilityVersion;
import io.saasforge.agent.core.capability.AgentCapabilityVersionStatus;
import io.saasforge.agent.core.thread.AgentDataClassification;
import io.saasforge.agent.port.metadata.AgentCapabilityRepository;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.AuthenticationMethod;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import java.util.List;
import java.util.Set;

import io.saasforge.agent.core.mcp.AgentMcpConnection;
import io.saasforge.agent.core.mcp.AgentMcpConnectionStatus;
import io.saasforge.agent.core.mcp.AgentMcpDiscoverySnapshot;
import io.saasforge.agent.core.mcp.AgentMcpTransport;
import io.saasforge.metadata.MetadataOwner;
import io.saasforge.agent.port.metadata.AgentMcpConnectionRepository;
import io.saasforge.security.PrincipalType;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.time.Instant;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE)
@Testcontainers(disabledWithoutDocker = true)
class AgentMcpPersistenceIntegrationTest {

    private static final Long APP_ID = 990003L;
    private static final Long TENANT_ONE_ID = 990201L;
    private static final Long TENANT_TWO_ID = 990202L;
    private static final Instant NOW = Instant.parse("2026-08-27T15:40:00Z");
    private static final String DIGEST = "d".repeat(64);
    private static final ObjectMapper OBJECT_MAPPER = new tools.jackson.databind.json.JsonMapper();

    @Container
    private static final PostgreSQLContainer POSTGRES =
            new PostgreSQLContainer("postgres:16-alpine");

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private AgentMcpConnectionRepository connections;

    @Autowired
    private AgentCapabilityRepository capabilities;

    @org.springframework.beans.factory.annotation.Autowired
    private io.saasforge.agent.application.capability.AgentCapabilityPublicationService publisher;

    @Autowired
    private io.saasforge.agent.application.mcp.AgentMcpDiscoveryService discovery;

    @Autowired
    private io.saasforge.agent.application.mcp.AgentMcpToolPublicationService publication;

    @org.springframework.test.context.bean.override.mockito.MockitoBean
    private io.saasforge.agent.port.mcp.AgentMcpClient client;

    @org.springframework.test.context.bean.override.mockito.MockitoBean
    private AgentCurrentSecurityContextResolver identities;

    @DynamicPropertySource
    static void databaseProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
    }

    @BeforeEach
    void setUp() {
        org.mockito.Mockito.doCallRealMethod().when(client)
                .credentialsMatch(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any());
        org.mockito.Mockito.when(client.credentialRevision(org.mockito.ArgumentMatchers.any())).thenReturn("none");
        AgentPostgresFixtureReset.reset(jdbcTemplate, POSTGRES);        jdbcTemplate.update("""
                insert into sys_app (
                    id, app_code, app_name, app_type, status, config_payload,
                    created_at, updated_at, version_no
                ) values (
                    ?, 'mcp-agent-test', 'MCP Agent Test', 'BUSINESS', 'ACTIVE', '{}'::jsonb,
                    now(), now(), 0
                ) on conflict (id) do nothing
                """, APP_ID);
        jdbcTemplate.update("""
                insert into sys_tenant (
                    id, tenant_code, tenant_name, tenant_type, status, isolation_mode,
                    created_at, updated_at
                ) values (
                    ?, 'mcp-tenant-one', 'MCP Tenant One', 'ORGANIZATION', 'ACTIVE',
                    'SHARED_SCHEMA', now(), now()
                ) on conflict (id) do nothing
                """, TENANT_ONE_ID);
        jdbcTemplate.update("""
                insert into sys_tenant (
                    id, tenant_code, tenant_name, tenant_type, status, isolation_mode,
                    created_at, updated_at
                ) values (
                    ?, 'mcp-tenant-two', 'MCP Tenant Two', 'ORGANIZATION', 'ACTIVE',
                    'SHARED_SCHEMA', now(), now()
                ) on conflict (id) do nothing
                """, TENANT_TWO_ID);
    }

    @Test
    void templateSnapshotsPersistSeparatePayloadAndStayIsolatedAcrossAppsAndTenants() {
        jdbcTemplate.update("""
                insert into sys_app (id, app_code, app_name, app_type, status, config_payload,
                    created_at, updated_at, version_no)
                values (?, 'mcp-agent-second', 'MCP Agent Second', 'BUSINESS', 'ACTIVE', '{}'::jsonb,
                    now(), now(), 0) on conflict (id) do nothing
                """, APP_ID + 1);
        long connectionId = 2000L;
        for (long appId : new long[] {APP_ID, APP_ID + 1}) {
            for (long tenantId : new long[] {TENANT_ONE_ID, TENANT_TWO_ID}) {
                MetadataOwner scope = MetadataOwner.tenant(appId, tenantId);
                connectionId++;
                connections.insert(connection(connectionId, scope, "templates"));
                var empty = OBJECT_MAPPER.createArrayNode();
                var templates = OBJECT_MAPPER.createArrayNode().add(OBJECT_MAPPER.createObjectNode()
                        .put("uriTemplate", "context://app" + appId + "/tenant" + tenantId + "/{topic}")
                        .put("name", "Scoped guide"));
                var snapshot = AgentMcpDiscoverySnapshot.succeeded(12000L + connectionId, scope, connectionId, 1, empty, empty, empty, templates, PrincipalType.SYS_USER, 501L, NOW, 0L);
                connections.insertDiscoverySnapshot(snapshot);

                assertThat(connections.findLatestDiscovery(scope, connectionId)).contains(snapshot);
                assertThat(connections.findDiscoveryById(scope, connectionId, snapshot.id())).contains(snapshot);
                assertThat(connections.findLatestDiscovery(MetadataOwner.tenant(
                        appId == APP_ID ? APP_ID + 1 : APP_ID, tenantId), connectionId)).isEmpty();
                assertThat(connections.findDiscoveryById(MetadataOwner.tenant(appId,
                        tenantId == TENANT_ONE_ID ? TENANT_TWO_ID : TENANT_ONE_ID), connectionId, snapshot.id())).isEmpty();
                assertThat(jdbcTemplate.queryForObject("select resource_templates_payload -> 0 ->> 'uriTemplate' "
                        + "from agent_mcp_capability_snapshot where id = ?", String.class, snapshot.id()))
                        .isEqualTo("context://app" + appId + "/tenant" + tenantId + "/{topic}");
                assertThat(jdbcTemplate.queryForObject("select discovered_by_id from agent_mcp_capability_snapshot where id = ?",
                        Long.class, snapshot.id())).isEqualTo(501L);
            }
        }
    }

    @Test
    void rejectsSnapshotWhoseDigestDoesNotCoverTheCurrentDiscoveryPayload() {
        var scope = MetadataOwner.tenant(APP_ID, TENANT_ONE_ID);
        connections.insert(connection(2001L, scope, "invalid-digest"));
        jdbcTemplate.update("""
                insert into agent_mcp_capability_snapshot (id, app_id, tenant_id, connection_id, snapshot_no,
                    discovery_status, tools_payload, resources_payload, prompts_payload,
                    resource_templates_payload, schema_digest, discovered_by_type,
                    discovered_by_id, discovered_at, connection_version_no)
                values (12001, ?, ?, 2001, 1, 'SUCCEEDED', '[]'::jsonb, '[]'::jsonb, '[]'::jsonb,
                    '[]'::jsonb, ?, 'SYS_USER', 501, ?, 0)
                """, APP_ID, TENANT_ONE_ID, "a".repeat(64), java.sql.Timestamp.from(NOW));

        org.assertj.core.api.Assertions.assertThatThrownBy(() -> connections.findLatestDiscovery(scope, 2001L))
                .hasMessageContaining("schemaDigest");
    }

    @Test
    void repositoryPersistsTenantScopedConnectionsSnapshotsAndOptimisticUpdatesWithoutCrossTenantFallback() {
        MetadataOwner tenantOne = MetadataOwner.tenant(APP_ID, TENANT_ONE_ID);
        MetadataOwner tenantTwo = MetadataOwner.tenant(APP_ID, TENANT_TWO_ID);
        connections.insert(connection(1001L, tenantOne, "github"));
        connections.insert(connection(1002L, tenantTwo, "github"));

        assertThat(connections.findByCode(tenantOne, "github"))
                .map(AgentMcpConnection::id)
                .contains(1001L);
        assertThat(connections.findById(tenantOne, 1002L)).isEmpty();
        assertThat(connections.list(tenantOne, 0L, 10))
                .extracting(AgentMcpConnection::id)
                .containsExactly(1001L);

        AgentMcpConnection next = connections.findById(tenantOne, 1001L)
                .orElseThrow()
                .updateConfig(
                        "GitHub v2",
                        "Updated",
                        AgentMcpTransport.STREAMABLE_HTTP,
                        "https://mcp.example.test/v2",
                        OBJECT_MAPPER.createObjectNode().put("allowHosts", "mcp.example.test"),
                        AgentMcpConnectionStatus.DISABLED,
                        PrincipalType.SYS_USER,
                        502L,
                        NOW.plusSeconds(60)
                );
        assertThat(connections.updateIfVersionMatches(next, 0L)).isTrue();
        assertThat(connections.updateIfVersionMatches(next, 0L)).isFalse();
        assertThat(connections.findById(tenantOne, 1001L))
                .get()
                .satisfies(updated -> {
                    assertThat(updated.status()).isEqualTo(AgentMcpConnectionStatus.DISABLED);
                    assertThat(updated.versionNo()).isEqualTo(1L);
                    assertThat(updated.updatedById()).isEqualTo(502L);
                });

        connections.insertDiscoverySnapshot(AgentMcpDiscoverySnapshot.succeeded(9001L, tenantOne, 1001L, connections.nextDiscoverySnapshotNo(tenantOne, 1001L), OBJECT_MAPPER.createArrayNode().add(OBJECT_MAPPER.createObjectNode().put("name", "issues.list")), OBJECT_MAPPER.createArrayNode().add(OBJECT_MAPPER.createObjectNode().put("uriTemplate", "repo://{repo}")), OBJECT_MAPPER.createArrayNode().add(OBJECT_MAPPER.createObjectNode().put("name", "triage_issue")), tools.jackson.databind.node.JsonNodeFactory.instance.arrayNode(), PrincipalType.SYS_USER, 501L, NOW.plusSeconds(120), 0L));

        assertThat(connections.nextDiscoverySnapshotNo(tenantOne, 1001L)).isEqualTo(2);
        assertThat(connections.nextDiscoverySnapshotNo(tenantTwo, 1002L)).isEqualTo(1);
        Integer promptCount = jdbcTemplate.queryForObject(
                """
                select jsonb_array_length(prompts_payload)
                from agent_mcp_capability_snapshot
                where id = ?
                """,
                Integer.class,
                9001L
        );
        assertThat(promptCount).isEqualTo(1);
    }

    @Test
    void authoritativeDiscoveryPublicationRoundTripsAndNeverCrossesAppScope() throws Exception {
        var scope = MetadataOwner.tenant(APP_ID, TENANT_ONE_ID);
        var stored = connection(1001L, scope, "controlled");
        stored = stored.updateConfig(stored.name(), stored.description(), AgentMcpTransport.STREAMABLE_HTTP,
                stored.endpointUri(), OBJECT_MAPPER.createObjectNode(),
                AgentMcpConnectionStatus.ACTIVE, PrincipalType.SYS_USER, 501L, NOW);
        connections.insert(stored);
        org.mockito.Mockito.when(client.discover(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any()))
                .thenReturn(new io.saasforge.agent.port.mcp.AgentMcpDiscoveryResult(OBJECT_MAPPER.readTree(
                        "[{\"name\":\"lookup\",\"inputSchema\":{\"type\":\"object\"}}]"),
                        OBJECT_MAPPER.createArrayNode(), OBJECT_MAPPER.createArrayNode(), null));
        var context = new io.saasforge.security.SecurityContext(
                new io.saasforge.security.TenantContext(TENANT_ONE_ID, "test", "ADMIN", "Test", 1L),
                new io.saasforge.security.AppContext(APP_ID, "test", "Test", 1L), java.util.Set.of(TENANT_ONE_ID),
                new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, 501L, "Admin", "INTERNAL"),
                java.util.Set.of("TENANT_ADMIN"), java.util.Set.of("agent:mcp:publish", "agent:capability:manage", "agent:capability:publish"),
                java.util.List.of(new io.saasforge.security.SecurityDataScope("agent:mcp", io.saasforge.security.DataScopeType.ALL, null),
                        new io.saasforge.security.SecurityDataScope("agent:capability", io.saasforge.security.DataScopeType.ALL, null)), null,
                java.util.Set.of(), java.util.Set.of(), "controlled-mcp", io.saasforge.security.AuthenticationMethod.BEARER, 9901L);
        org.mockito.Mockito.when(identities.resolve(org.mockito.ArgumentMatchers.any())).thenReturn(context);
        var snapshot = discovery.discover(context, 1001L);
        assertThat(connections.findDiscoveryById(scope, 1001L, snapshot.id())).contains(snapshot);
        assertThat(connections.findLatestDiscovery(scope, 1001L)).contains(snapshot);
        var differentApp = MetadataOwner.tenant(APP_ID + 1, TENANT_ONE_ID);
        assertThat(connections.findDiscoveryById(differentApp, 1001L, snapshot.id())).isEmpty();
        assertThat(connections.findLatestDiscovery(differentApp, 1001L)).isEmpty();
        var command = new io.saasforge.agent.application.mcp.AgentMcpStageToolCommand(1001L, snapshot.id(),
                "lookup", "controlled.lookup", "Controlled lookup", 1, java.util.Set.of("registry:lookup"),
                io.saasforge.agent.core.capability.AgentCapabilityRiskLevel.READ_ONLY,
                io.saasforge.agent.core.approval.AgentApprovalMode.NONE,
                io.saasforge.agent.core.capability.AgentCapabilityIdempotencyMode.IDEMPOTENT,
                io.saasforge.agent.core.thread.AgentDataClassification.INTERNAL, 3000L, 4096L, 8192L);
        var version = publication.stage(context, command);
        assertThat(publication.stage(context, command).id()).isEqualTo(version.id());
        assertThat(version.status()).isEqualTo(AgentCapabilityVersionStatus.STAGED);
        assertThat(capabilities.listVisiblePublishedVersions(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(scope), 0, 100))
                .extracting(AgentCapabilityVersion::id).doesNotContain(version.id());
        var withoutMcp = new SecurityContext(context.tenantContext(), context.appContext(), context.actor(),
                context.roleCodes(), Set.of("agent:capability:publish"), context.dataScopes(),
                context.traceId()).withSessionId(context.sessionId());
        var narrowed = new SecurityContext(context.tenantContext(), context.appContext(), context.actor(),
                context.roleCodes(), context.permissionCodes(),
                context.dataScopes().stream().filter(grant -> grant.resourceCode().equals("agent:capability")).toList(),
                context.traceId()).withSessionId(context.sessionId());
        for (var changed : List.of(withoutMcp, narrowed)) {
            org.mockito.Mockito.when(identities.resolve(org.mockito.ArgumentMatchers.any())).thenReturn(changed);
            assertThatThrownBy(() -> publisher.publish(context, scope.scope(), version.id(), version.versionNo()))
                    .extracting("errorCode").isEqualTo("AUTH_FORBIDDEN");
            assertThat(jdbcTemplate.queryForObject("select status from agent_capability_version where id=?",
                    String.class, version.id())).isEqualTo("STAGED");
        }
        org.mockito.Mockito.when(identities.resolve(org.mockito.ArgumentMatchers.any())).thenReturn(context);
        var activated = publisher.publish(context, scope.scope(), version.id(), version.versionNo());
        assertThat(activated.status()).isEqualTo(AgentCapabilityVersionStatus.ACTIVE);
        assertThat(activated.contentHash()).isEqualTo(version.contentHash());
        assertThat(jdbcTemplate.queryForObject("select created_by from agent_capability_version where id = ?",
                Long.class, version.id())).isEqualTo(501L);
        assertThat(jdbcTemplate.queryForObject("select connection_version_no from agent_mcp_capability_snapshot where id = ?",
                Long.class, snapshot.id())).isEqualTo(1L);
    }

    @ParameterizedTest
    @ValueSource(ints = {1, 2})
    void tenantPublicationCreatesItsOwnParentAndReplayDespiteSharedCodeAndVersion(int versionNo) throws Exception {
        String code = "shared.lookup";
        var sharedScope = MetadataOwner.app(APP_ID);
        capabilities.insert(new AgentCapability(910001L, sharedScope, code, "Shared lookup",
                AgentCapabilityKind.TOOL, AgentCapabilityStatus.ACTIVE, 501L, NOW, null, NOW, 0L));
        capabilities.insertVersion(new AgentCapabilityVersion(910002L, sharedScope, 910001L,
                AgentCapabilityRef.of(code, 1), AgentCapabilityKind.TOOL, AgentCapabilityExecutionTarget.LOCAL_TRUSTED,
                AgentCapabilityVersionStatus.ACTIVE, OBJECT_MAPPER.createObjectNode().put("type", "object"),
                OBJECT_MAPPER.createObjectNode().put("type", "object"), AgentDataClassification.INTERNAL,
                Set.of("registry:lookup"), Set.of(PrincipalType.SYS_USER), Set.of(AuthenticationMethod.BEARER),
                Set.of("ADMIN"), AgentCapabilityRiskLevel.READ_ONLY, AgentApprovalMode.NONE,
                AgentCapabilityIdempotencyMode.IDEMPOTENT, OBJECT_MAPPER.createObjectNode(), OBJECT_MAPPER.createObjectNode(),
                3000L, 4096L, 8192L, null, DIGEST, 501L, NOW, null, null, NOW, NOW, 0L));
        org.mockito.Mockito.when(client.discover(org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any(), org.mockito.ArgumentMatchers.any()))
                .thenReturn(new io.saasforge.agent.port.mcp.AgentMcpDiscoveryResult(OBJECT_MAPPER.readTree(
                        "[{\"name\":\"lookup\",\"inputSchema\":{\"type\":\"object\"}}]"),
                        OBJECT_MAPPER.createArrayNode(), OBJECT_MAPPER.createArrayNode(), null));

        AgentCapabilityVersion first = publishTenantTool(TENANT_ONE_ID, 1001L, code, versionNo);
        AgentCapabilityVersion second = publishTenantTool(TENANT_TWO_ID, 1002L, code, versionNo);
        assertThat(first.capabilityId()).isNotEqualTo(second.capabilityId()).isNotEqualTo(910001L);
        assertThat(second.capabilityId()).isNotEqualTo(910001L);
        assertThat(first.id()).isNotEqualTo(second.id());
        assertThat(capabilities.findVisibleVersionByRef(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(sharedScope), AgentCapabilityRef.of(code, 1)))
                .get().satisfies(shared -> {
                    assertThat(shared.id()).isEqualTo(910002L);
                    assertThat(shared.contentHash()).isEqualTo(DIGEST);
                    assertThat(shared.executionTarget()).isEqualTo(AgentCapabilityExecutionTarget.LOCAL_TRUSTED);
                });
        assertThat(jdbcTemplate.queryForObject("select count(*) from agent_capability where app_id = ? and capability_code = ?",
                Integer.class, APP_ID, code)).isEqualTo(3);
        assertThat(jdbcTemplate.queryForObject("""
                        select count(*) from agent_capability_version v
                        join agent_capability c on c.id = v.capability_id
                        where v.app_id = ? and c.capability_code = ?
                        """,
                Integer.class, APP_ID, code)).isEqualTo(3);
    }

    private AgentCapabilityVersion publishTenantTool(Long tenantId, Long connectionId, String code, int versionNo) {
        var scope = MetadataOwner.tenant(APP_ID, tenantId);
        var stored = connection(connectionId, scope, "shared-source");
        connections.insert(stored.updateConfig(stored.name(), stored.description(), AgentMcpTransport.STREAMABLE_HTTP,
                stored.endpointUri(), OBJECT_MAPPER.createObjectNode(),
                AgentMcpConnectionStatus.ACTIVE, PrincipalType.SYS_USER, 501L, NOW));
        SecurityContext context = new SecurityContext(
                new io.saasforge.security.TenantContext(tenantId, "test", "ADMIN", "Test", 1L),
                new io.saasforge.security.AppContext(APP_ID, "test", "Test", 1L), Set.of(tenantId),
                new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, 501L, "Admin", "INTERNAL"),
                Set.of("TENANT_ADMIN"), Set.of("agent:mcp:publish", "agent:capability:manage", "agent:capability:publish"),
                java.util.List.of(new io.saasforge.security.SecurityDataScope("agent:mcp", io.saasforge.security.DataScopeType.ALL, null),
                        new io.saasforge.security.SecurityDataScope("agent:capability", io.saasforge.security.DataScopeType.ALL, null)), null,
                Set.of(), Set.of(), "controlled-mcp", AuthenticationMethod.BEARER, 9901L);
        org.mockito.Mockito.when(identities.resolve(org.mockito.ArgumentMatchers.any())).thenReturn(context);
        var snapshot = discovery.discover(context, connectionId);
        var command = new AgentMcpStageToolCommand(connectionId, snapshot.id(), "lookup", code, "Tenant lookup",
                versionNo, Set.of("registry:lookup"), AgentCapabilityRiskLevel.READ_ONLY, AgentApprovalMode.NONE,
                AgentCapabilityIdempotencyMode.IDEMPOTENT, AgentDataClassification.INTERNAL, 3000L, 4096L, 8192L);
        var version = publication.stage(context, command);
        assertThat(version.scope()).isEqualTo(scope);
        assertThat(capabilities.findVisibleByCode(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(scope), code)).get().satisfies(parent -> {
            assertThat(parent.scope()).isEqualTo(scope);
            assertThat(parent.id()).isEqualTo(version.capabilityId());
        });
        assertThat(publication.stage(context, command).id()).isEqualTo(version.id());
        return publisher.publish(context, io.saasforge.metadata.MetadataScope.TENANT, version.id(), version.versionNo());
    }

    private static AgentMcpConnection connection(Long id, MetadataOwner scope, String code) {
        return AgentMcpConnection.create(
                id,
                scope,
                code,
                "GitHub",
                "GitHub MCP",
                AgentMcpTransport.STREAMABLE_HTTP,
                "https://mcp.example.test/sse",
                OBJECT_MAPPER.createObjectNode().put("allowHosts", "mcp.example.test"),
                PrincipalType.SYS_USER,
                501L,
                NOW
        );
    }
}
