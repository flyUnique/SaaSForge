package io.saasforge.agent.application.mcp;


import io.saasforge.agent.application.security.AgentManagementAccess;
import io.saasforge.security.PermissionDecision;
import tools.jackson.databind.ObjectMapper;
import io.saasforge.agent.core.approval.AgentApprovalMode;
import io.saasforge.agent.core.capability.AgentCapabilityIdempotencyMode;
import io.saasforge.agent.core.capability.AgentCapabilityRiskLevel;
import io.saasforge.agent.core.capability.AgentCapabilityVersion;
import io.saasforge.agent.core.mcp.AgentMcpConnection;
import io.saasforge.agent.core.mcp.AgentMcpDiscoverySnapshot;
import io.saasforge.agent.core.mcp.AgentMcpTransport;
import io.saasforge.metadata.MetadataOwner;
import io.saasforge.agent.core.thread.AgentDataClassification;
import io.saasforge.agent.port.mcp.AgentMcpClient;
import io.saasforge.agent.port.mcp.AgentMcpDiscoveryResult;
import io.saasforge.agent.port.metadata.AgentCapabilityRepository;
import io.saasforge.agent.port.metadata.AgentMcpConnectionRepository;
import io.saasforge.security.AppContext;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionOperations;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class AgentMcpDiscoveryPublicationTest {
    private static final io.saasforge.metadata.installation.NativeExecutionFence TEST_EXECUTION_FENCE = org.mockito.Mockito.mock(io.saasforge.metadata.installation.NativeExecutionFence.class, org.mockito.Mockito.CALLS_REAL_METHODS);
    private static final ObjectMapper MAPPER = new tools.jackson.databind.json.JsonMapper();
    private static final Instant NOW = Instant.parse("2026-09-08T00:00:00Z");
    private static final MetadataOwner SCOPE = MetadataOwner.tenant(22L, 11L);
    private final AgentMcpConnectionRepository connections = mock(AgentMcpConnectionRepository.class);
    private final AgentCapabilityRepository capabilities = mock(AgentCapabilityRepository.class);
    private final AgentMcpClient client = mock(AgentMcpClient.class);
    private final List<AgentMcpDiscoverySnapshot> snapshots = new ArrayList<>();
    private final List<AgentCapabilityVersion> versions = new ArrayList<>();
    private final AtomicLong ids = new AtomicLong(2000L);
    private boolean insideTransaction;
    private final TransactionOperations transactions = new TransactionOperations() {
        @Override public <T> T execute(TransactionCallback<T> action) {
            insideTransaction = true;
            try { return action.doInTransaction(null); } finally { insideTransaction = false; }
        }
    };
    private final AgentMcpDiscoveryService discovery = new AgentMcpDiscoveryService(connections, () -> client,
            transactions, ids::incrementAndGet, Clock.fixed(NOW, ZoneOffset.UTC));
    private final io.saasforge.agent.port.metadata.AgentPublicationSelectionPort selections =
            org.mockito.Mockito.mock(io.saasforge.agent.port.metadata.AgentPublicationSelectionPort.class);
    private SecurityContext current = context(22L);
    private final AgentMcpToolPublicationService publication = new AgentMcpToolPublicationService(connections,
            capabilities, () -> client, transactions, ids::incrementAndGet, Clock.fixed(NOW, ZoneOffset.UTC), selections,
            new AgentManagementAccess(snapshot -> current, (caller, request) -> PermissionDecision.allowed()));

    @BeforeEach
    void setUp() throws Exception {
        org.mockito.Mockito.doCallRealMethod().when(client).credentialsMatch(any(), any());
        when(client.credentialRevision(any())).thenReturn("none");
        var connection = connection();
        when(connections.findById(SCOPE, 1001L)).thenReturn(Optional.of(connection));
        when(connections.lockById(SCOPE, 1001L)).thenAnswer(invocation -> {
            assertThat(insideTransaction).isTrue();
            return Optional.of(connection);
        });
        when(connections.nextDiscoverySnapshotNo(SCOPE, 1001L)).thenAnswer(invocation -> snapshots.size() + 1);
        doAnswer(invocation -> { snapshots.add(invocation.getArgument(0)); return null; })
                .when(connections).insertDiscoverySnapshot(any());
        when(connections.findLatestDiscovery(SCOPE, 1001L)).thenAnswer(invocation -> snapshots.isEmpty()
                ? Optional.empty() : Optional.of(snapshots.getLast()));
        when(connections.findDiscoveryById(eq(SCOPE), eq(1001L), any())).thenAnswer(invocation ->
                snapshots.stream().filter(snapshot -> snapshot.id().equals(invocation.getArgument(2))).findFirst());
        when(client.discover(any(), any(), any())).thenAnswer(invocation -> {
            assertThat(insideTransaction).isFalse();
            return new AgentMcpDiscoveryResult(MAPPER.readTree("""
                    [{"name":"lookup","inputSchema":{"type":"object","properties":{"name":{"type":"string"}}},
                      "outputSchema":{"type":"object"},"annotations":{"readOnlyHint":true}}]
                    """), MAPPER.createArrayNode(), MAPPER.createArrayNode(), null);
        });
        doAnswer(invocation -> { versions.add(invocation.getArgument(0)); return null; }).when(capabilities).insertVersion(any());
    }

    @Test
    void discoveryPersistsTemplatesInSeparateFrozenPayloadAndSchemaDigest() {
        var empty = MAPPER.createArrayNode();
        var templates = MAPPER.createArrayNode().add(MAPPER.createObjectNode()
                .put("uriTemplate", "context://guide/{topic}").put("name", "Guide"));
        when(client.discover(any(), any(), any())).thenReturn(new AgentMcpDiscoveryResult(empty, empty, empty, templates, null));

        var snapshot = discovery.discover(context(22L), 1001L);

        assertThat(snapshot.resourceTemplatesPayload()).isEqualTo(templates);
        assertThat(snapshot.resourcesPayload()).isEmpty();
        assertThat(snapshot.schemaDigest()).isNotEqualTo(AgentMcpDiscoverySnapshot.schemaDigest(empty, empty, empty, empty));
        assertThat(snapshots.getLast().resourceTemplatesPayload()).isEqualTo(templates);
        assertThat(snapshot.connectionVersionNo()).isZero();
        assertThat(snapshot.discoveredById()).isEqualTo(501L);
    }

    @Test
    void probesWithoutLocksAndStagesImmutableSchemasWithExplicitGovernanceAndActor() {
        var snapshot = discovery.discover(context(22L), 1001L);
        assertThat(snapshot.connectionVersionNo()).isZero();
        assertThat(snapshot.schemaDigest()).hasSize(64);
        assertThat(snapshot.discoveredById()).isEqualTo(501L);
        var version = publication.stage(context(22L), command(snapshot.id()));
        assertThat(versions).containsExactly(version);
        assertThat(version.status().name()).isEqualTo("STAGED");
        assertThat(version.publishedAt()).isNull();
        org.mockito.Mockito.verify(selections, org.mockito.Mockito.never()).select(any(), any(), any(), any(), org.mockito.Mockito.anyBoolean());
        assertThat(version.contentHash()).isEqualTo(io.saasforge.agent.core.capability.AgentCapabilityContentHasher.sha256Hex(
                io.saasforge.agent.core.capability.AgentCapabilitySpecification.from(version)));
        assertThat(version.scope()).isEqualTo(SCOPE);
        assertThat(version.createdBy()).isEqualTo(501L);
        assertThat(version.requiredPermissions()).containsExactly("registry:lookup");
        assertThat(version.riskLevel()).isEqualTo(AgentCapabilityRiskLevel.BUSINESS_MUTATION);
        assertThat(version.minimumApprovalMode()).isEqualTo(AgentApprovalMode.SINGLE);
        assertThat(version.inputSchema().path("properties").has("name")).isTrue();
        assertThat(version.inputSchema().path("x-saasforge-mcp").path("snapshotId").asText()).isEqualTo(snapshot.id().toString());
        assertThat(version.inputSchema().toString()).doesNotContain("readOnlyHint");
    }

    @Test
    void staleProbeCannotOverwriteConfigurationAndFailureReplacesSuccessfulHealth() {
        var source = connection();
        doReturn(Optional.of(source.updateConfig(source.name(), null,
                source.transport(), source.endpointUri(), source.egressPolicy(), source.status(),
                PrincipalType.SYS_USER, 501L, NOW))).when(connections).lockById(SCOPE, 1001L);
        assertThatThrownBy(() -> discovery.discover(context(22L), 1001L)).extracting("errorCode")
                .isEqualTo("AGENT_MCP_DISCOVERY_CONFIG_CHANGED");
        assertThat(snapshots).isEmpty();
        doReturn(Optional.of(source)).when(connections).lockById(SCOPE, 1001L);
        var success = discovery.discover(context(22L), 1001L);
        when(client.discover(any(), any(), any())).thenThrow(new IllegalStateException("raw-provider-secret"));
        var failed = discovery.discover(context(22L), 1001L);
        assertThat(failed.failureCode()).isEqualTo("MCP_DISCOVERY_FAILED");
        assertThat(failed.failureMessage()).doesNotContain("raw-provider-secret");
        assertThatThrownBy(() -> publication.stage(context(22L), command(success.id()))).extracting("errorCode")
                .isEqualTo("AGENT_MCP_SNAPSHOT_NOT_CURRENT");
    }

    @Test
    void refusesStaleConnectionSnapshotsAndCrossAppReadOrPublication() {
        var snapshot = discovery.discover(context(22L), 1001L);
        snapshots.set(0, AgentMcpDiscoverySnapshot.succeeded(snapshot.id(), SCOPE, 1001L, 1, snapshot.toolsPayload(), snapshot.resourcesPayload(), snapshot.promptsPayload(), snapshot.resourceTemplatesPayload(), PrincipalType.SYS_USER, 501L, NOW, 99L));
        assertThatThrownBy(() -> publication.stage(context(22L), command(snapshot.id()))).extracting("errorCode")
                .isEqualTo("AGENT_MCP_SNAPSHOT_NOT_CURRENT");
        assertThatThrownBy(() -> discovery.discover(context(23L), 1001L)).extracting("errorCode")
                .isEqualTo("AGENT_MCP_CONNECTION_NOT_FOUND");
        assertThatThrownBy(() -> publication.stage(context(23L), command(snapshot.id()))).extracting("errorCode")
                .isEqualTo("AGENT_MCP_CONNECTION_NOT_FOUND");
        assertThat(versions).isEmpty();
    }

    @Test
    void fullMcpNativeDeploymentSeparatesRemoteProbeFromPureAdmissionAndDetectsConfigurationDrift() {
        var snapshot = discovery.discover(context(22L), 1001L);
        var version = publication.stage(context(22L), command(snapshot.id()));
        var deployment = new io.saasforge.agent.application.capability.McpCapabilityDeployment(connections, client, "f".repeat(64));
        var owner = new io.saasforge.metadata.installation.NativeMetadataOwner(io.saasforge.metadata.MetadataScope.TENANT, 22L, 11L);
        var declaration = new io.saasforge.agent.core.capability.AgentCapabilityDeclaration(version.ref().capabilityCode(), "Target", version.kind(),
                io.saasforge.agent.core.capability.AgentCapabilitySpecification.from(version));
        deployment.verifyNativeVersion(version);
        var evidence = deployment.inspect(context(22L), owner, declaration, TEST_EXECUTION_FENCE);
        transactions.execute(status -> {
            org.springframework.transaction.support.TransactionSynchronizationManager.setActualTransactionActive(true);
            try {
                assertThat(deployment.lock(context(22L), owner, declaration)).isEqualTo(evidence);
                assertThatThrownBy(() -> deployment.inspect(context(22L), owner, declaration, TEST_EXECUTION_FENCE)).hasMessage("AGENT_MCP_DEPLOYMENT_PROBE_IN_TRANSACTION");
                var nativeVersion = deployment.materialize(context(22L), owner, declaration, 9001L, 9002L,
                        io.saasforge.agent.core.capability.AgentCapabilityRef.of(declaration.code(), 2), NOW, evidence);
                assertThat(nativeVersion.status()).isEqualTo(io.saasforge.agent.core.capability.AgentCapabilityVersionStatus.STAGED);
                assertThat(io.saasforge.agent.core.capability.AgentCapabilitySpecification.from(nativeVersion)).isEqualTo(declaration.specification());
            } finally { org.springframework.transaction.support.TransactionSynchronizationManager.setActualTransactionActive(false); }
            return null;
        });
        org.mockito.Mockito.verify(client, org.mockito.Mockito.times(2)).discover(any(), any(), any());
        var changed = connection().updateConfig("Changed", null, connection().transport(), connection().endpointUri(),
                connection().egressPolicy(), connection().status(), PrincipalType.SYS_USER, 501L, NOW);
        when(connections.findById(SCOPE, 1001L)).thenReturn(Optional.of(changed));
        assertThatThrownBy(() -> deployment.lock(context(22L), owner, declaration)).hasMessage("AGENT_MCP_DEPLOYMENT_CHANGED");
        assertThatThrownBy(() -> deployment.inspect(context(23L), owner, declaration, TEST_EXECUTION_FENCE)).hasMessage("AGENT_MCP_DEPLOYMENT_CHANGED");
        deployment.verifyNativeVersion(version);
    }

    @Test
    void skillResourceReadinessProbesOutsideTransactionAndFencesPureLockedDiscovery() throws Exception {
        var remote = new AgentMcpDiscoveryResult(MAPPER.createArrayNode(), MAPPER.readTree("""
                [{"uri":"registry://guide","mimeType":"text/plain"}]
                """),
                MAPPER.readTree("""
                [{"name":"explain","arguments":[{"name":"subject","required":true}]}]
                """), MAPPER.createArrayNode(), null);
        when(client.discover(any(), any(), any())).thenReturn(remote);
        var snapshot = discovery.discover(context(22L), 1001L);
        when(connections.findByCode(SCOPE, "registry")).thenReturn(Optional.of(connection()));
        var owner = new io.saasforge.metadata.installation.NativeMetadataOwner(io.saasforge.metadata.MetadataScope.TENANT, 22L, 11L);
        var authority = mock(io.saasforge.metadata.installation.MetadataOwnerAuthorizationPort.class);
        when(authority.requireAllowed(any(), eq(owner), eq("agent:mcp:read"))).thenReturn(new io.saasforge.metadata.installation.MetadataOwnerAuthorizationPort.Authorization(owner, "test", false));
        var admission = new AgentMcpSkillResourceAdmission(connections, java.util.Optional.of(client), authority, "f".repeat(64));
        var refs = MAPPER.readTree("""
                [{"type":"MCP_RESOURCE","connectionCode":"registry","uri":"registry://guide","required":true},{"type":"MCP_PROMPT","connectionCode":"registry","name":"explain","arguments":{"subject":"test"},"required":true}]
                """);
        var content = new io.saasforge.agent.core.skill.AgentSkillContent("full skill", refs, MAPPER.createObjectNode());
        var proof = admission.inspect(context(22L), owner, content, TEST_EXECUTION_FENCE);
        transactions.execute(status -> {
            org.springframework.transaction.support.TransactionSynchronizationManager.setActualTransactionActive(true);
            try {
                assertThat(admission.lock(context(22L), owner, content)).isEqualTo(proof);
                assertThatThrownBy(() -> admission.inspect(context(22L), owner, content, TEST_EXECUTION_FENCE)).hasMessage("AGENT_SKILL_RESOURCE_PROBE_IN_TRANSACTION");
            } finally { org.springframework.transaction.support.TransactionSynchronizationManager.setActualTransactionActive(false); }
            return null;
        });
        org.mockito.Mockito.verify(client, org.mockito.Mockito.times(2)).discover(any(), any(), any());
        org.mockito.Mockito.verify(client, org.mockito.Mockito.never()).readResource(any());
        org.mockito.Mockito.verify(client, org.mockito.Mockito.never()).getPrompt(any());
        var changed = connection().updateConfig("Changed", null, connection().transport(), connection().endpointUri(), connection().egressPolicy(), connection().status(), PrincipalType.SYS_USER, 501L, NOW);
        when(connections.findByCode(SCOPE, "registry")).thenReturn(Optional.of(changed));
        assertThatThrownBy(() -> admission.lock(context(22L), owner, content)).hasMessage("AGENT_SKILL_RESOURCE_CHANGED");
        assertThatThrownBy(() -> admission.inspect(context(23L), owner, content, TEST_EXECUTION_FENCE)).hasMessage("AGENT_SKILL_RESOURCE_CHANGED");
    }

    private static AgentMcpStageToolCommand command(Long snapshotId) {
        return new AgentMcpStageToolCommand(1001L, snapshotId, "lookup", "registry.lookup", "Registry lookup", 1,
                Set.of("registry:lookup"), AgentCapabilityRiskLevel.BUSINESS_MUTATION, AgentApprovalMode.SINGLE,
                AgentCapabilityIdempotencyMode.NON_IDEMPOTENT, AgentDataClassification.INTERNAL, 3000L, 4096L, 8192L);
    }
    private static AgentMcpConnection connection() {
        return AgentMcpConnection.create(1001L, SCOPE, "registry", "Registry", null, AgentMcpTransport.STREAMABLE_HTTP,
                "https://mcp.example.com/mcp", MAPPER.createObjectNode(), PrincipalType.SYS_USER, 501L, NOW);
    }
    @Test void skillWithoutExternalReferencesHasFixedEvidenceWithoutAnMcpClient() {
        var connections = mock(AgentMcpConnectionRepository.class);
        var authority = mock(io.saasforge.metadata.installation.MetadataOwnerAuthorizationPort.class);
        var owner = new io.saasforge.metadata.installation.NativeMetadataOwner(io.saasforge.metadata.MetadataScope.TENANT, 22L, 11L);
        var admission = new AgentMcpSkillResourceAdmission(connections, java.util.Optional.empty(), authority, "f".repeat(64));
        var content = new io.saasforge.agent.core.skill.AgentSkillContent("local skill", MAPPER.createArrayNode(), MAPPER.createObjectNode());
        var proof = admission.inspect(context(22L), owner, content, TEST_EXECUTION_FENCE);
        assertThat(admission.lock(context(22L), owner, content)).isEqualTo(proof);
        org.mockito.Mockito.verifyNoInteractions(connections, authority);
        var otherOwner = new io.saasforge.metadata.installation.NativeMetadataOwner(io.saasforge.metadata.MetadataScope.TENANT, 23L, 11L);
        assertThatThrownBy(() -> admission.inspect(context(22L), otherOwner, content, TEST_EXECUTION_FENCE)).hasMessage("AGENT_SKILL_RESOURCE_CHANGED");
    }

    @Test void missingMcpClientRejectsReferencedResourcesDuringPreparationAndFinalization() throws Exception {
        var connections = mock(AgentMcpConnectionRepository.class);
        var authority = mock(io.saasforge.metadata.installation.MetadataOwnerAuthorizationPort.class);
        var owner = new io.saasforge.metadata.installation.NativeMetadataOwner(io.saasforge.metadata.MetadataScope.TENANT, 22L, 11L);
        var admission = new AgentMcpSkillResourceAdmission(connections, java.util.Optional.empty(), authority, "f".repeat(64));
        var refs = MAPPER.readTree("[{\"type\":\"MCP_RESOURCE\",\"connectionCode\":\"registry\",\"uri\":\"registry://guide\",\"required\":true}]");
        var content = new io.saasforge.agent.core.skill.AgentSkillContent("remote skill", refs, MAPPER.createObjectNode());
        assertThatThrownBy(() -> admission.inspect(context(22L), owner, content, TEST_EXECUTION_FENCE)).hasMessage("AGENT_SKILL_MCP_CLIENT_UNAVAILABLE");
        assertThatThrownBy(() -> admission.lock(context(22L), owner, content)).hasMessage("AGENT_SKILL_MCP_CLIENT_UNAVAILABLE");
        org.mockito.Mockito.verifyNoInteractions(connections, authority);
    }

    @Test
    void stagingRechecksMcpAndCapabilityGrantsAfterWaitingForTheConnectionLock() {
        var command = command(discovery.discover(context(22L), 1001L).id());
        for (var remaining : List.of("agent:mcp:publish", "agent:capability:manage")) {
            current = context(22L);
            org.mockito.Mockito.doAnswer(invocation -> {
                current = context(22L, Set.of(remaining));
                return Optional.of(connection());
            }).when(connections).lockById(SCOPE, 1001L);
            assertThatThrownBy(() -> publication.stage(context(22L), command))
                    .extracting("errorCode").isEqualTo("AUTH_FORBIDDEN");
        }
        assertThat(versions).isEmpty();
        org.mockito.Mockito.verify(capabilities, org.mockito.Mockito.never()).insert(any());
    }

    @Test
    void admissionRequiresBothAuthoritiesAndRejectsExpiredDiscoveryOrCredentialBeforeActivation() {
        var candidate = command(discovery.discover(context(22L), 1001L).id());
        var capabilityOnly = context(22L, Set.of("agent:capability:manage", "agent:capability:publish"));
        var mcpOnly = context(22L, Set.of("agent:mcp:publish"));
        assertThatThrownBy(() -> publication.stage(capabilityOnly, candidate)).extracting("errorCode").isEqualTo("AUTH_FORBIDDEN");
        assertThatThrownBy(() -> publication.stage(mcpOnly, candidate)).extracting("errorCode").isEqualTo("AUTH_FORBIDDEN");
        assertThat(versions).isEmpty();
        var version = publication.stage(context(22L), candidate);
        transactions.execute(status -> {
            publication.validate(context(22L), version);
            assertThatThrownBy(() -> publication.validate(capabilityOnly, version)).extracting("errorCode").isEqualTo("AUTH_FORBIDDEN");
            assertThatThrownBy(() -> publication.validate(context(23L), version)).extracting("errorCode").isEqualTo("AUTH_FORBIDDEN");
            when(client.credentialRevision(any())).thenReturn("changed");
            assertThatThrownBy(() -> publication.validate(context(22L), version)).extracting("errorCode")
                    .isEqualTo("AGENT_MCP_SNAPSHOT_NOT_CURRENT");
            return null;
        });
        when(client.credentialRevision(any())).thenReturn("none");
        discovery.discover(context(22L), 1001L);
        assertThatThrownBy(() -> transactions.execute(status -> {
            publication.validate(context(22L), version);
            return null;
        })).extracting("errorCode").isEqualTo("AGENT_MCP_SNAPSHOT_NOT_CURRENT");
    }

    private static SecurityContext context(Long app) {
        return context(app, Set.of("agent:mcp:publish", "agent:capability:manage", "agent:capability:publish"));
    }

    private static SecurityContext context(Long app, Set<String> permissions) {
        return new SecurityContext(new TenantContext(11L, "test", "ADMIN", "Test", 1L),
                new AppContext(app, "test", "Test", 1L), Set.of(11L),
                new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, 501L, "Admin", "INTERNAL"), Set.of("TENANT_ADMIN"),
                permissions, List.of(new io.saasforge.security.SecurityDataScope("agent:mcp", io.saasforge.security.DataScopeType.ALL, null),
                        new io.saasforge.security.SecurityDataScope("agent:capability", io.saasforge.security.DataScopeType.ALL, null)), null, Set.of(), Set.of(), "trace-mcp-test", AuthenticationMethod.BEARER, 9901L);
    }
}
