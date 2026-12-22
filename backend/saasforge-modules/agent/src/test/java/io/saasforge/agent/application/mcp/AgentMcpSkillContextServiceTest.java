package io.saasforge.agent.application.mcp;


import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;
import io.saasforge.agent.application.security.AgentRunIdentitySnapshotFactory;
import io.saasforge.agent.core.context.AgentSourceReference;
import io.saasforge.agent.core.crypto.AgentCanonicalJson;
import io.saasforge.agent.core.mcp.AgentMcpConnection;
import io.saasforge.agent.core.mcp.AgentMcpConnectionStatus;
import io.saasforge.agent.core.mcp.AgentMcpDiscoverySnapshot;
import io.saasforge.agent.core.mcp.AgentMcpTransport;
import io.saasforge.agent.core.run.AgentRun;
import io.saasforge.metadata.MetadataOwner;
import io.saasforge.agent.core.scope.AgentRuntimeScope;
import io.saasforge.agent.core.session.AgentScopeInvocation;
import io.saasforge.agent.core.session.AgentSessionKey;
import io.saasforge.agent.core.session.AgentSessionLease;
import io.saasforge.agent.core.skill.AgentSkillExternalReference;
import io.saasforge.agent.port.mcp.AgentMcpClient;
import io.saasforge.agent.port.mcp.AgentMcpPromptGetResult;
import io.saasforge.agent.port.mcp.AgentMcpResourceReadCommand;
import io.saasforge.agent.port.mcp.AgentMcpResourceReadResult;
import io.saasforge.agent.port.metadata.AgentMcpConnectionRepository;
import io.saasforge.security.AppContext;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AgentMcpSkillContextServiceTest {
    private static final ObjectMapper JSON = new tools.jackson.databind.json.JsonMapper();
    private static final Instant NOW = Instant.parse("2026-09-30T00:00:00Z");
    private static final MetadataOwner SCOPE = MetadataOwner.tenant(22L, 11L);
    private final AgentMcpConnectionRepository connections = mock(AgentMcpConnectionRepository.class);
    private final AgentMcpClient client = mock(AgentMcpClient.class);
    private final AtomicReference<Instant> time = new AtomicReference<>(NOW);
    private final Clock clock = mock(Clock.class);
    private final AgentMcpSkillContextService service =
            new AgentMcpSkillContextService(() -> connections, () -> client, clock);
    private AgentMcpConnection connection;
    private AgentMcpDiscoverySnapshot snapshot;

    @BeforeEach
    void setUp() throws Exception {
        when(client.credentialRevision(any())).thenReturn("none");
        when(clock.instant()).thenAnswer(call -> time.get());
        when(clock.getZone()).thenReturn(ZoneOffset.UTC);
        connection = connection(SCOPE, 1001L);
        snapshot = snapshot(connection, 2001L, JSON.readTree("""
                [{"uri":"docs://handbook","name":"Handbook"}]
                """), JSON.readTree("""
                [{"name":"summarize","arguments":[{"name":"topic","required":true}]}]
                """));
        when(connections.findByCode(SCOPE, "knowledge")).thenAnswer(call -> Optional.of(connection));
        when(connections.findById(SCOPE, 1001L)).thenAnswer(call -> Optional.of(connection));
        when(connections.findLatestDiscovery(SCOPE, 1001L)).thenAnswer(call -> Optional.of(snapshot));
        when(client.readResource(any())).thenReturn(new AgentMcpResourceReadResult(JSON.readTree("""
                [{"uri":"docs://handbook","text":"# Release handbook\\nVersion one"}]
                """), false));
        when(client.getPrompt(any())).thenReturn(new AgentMcpPromptGetResult(JSON.readTree("""
                [{"role":"user","content":{"type":"text","text":"Summarize carefully"}},
                 {"role":"assistant","content":{"type":"text","text":"Use the quoted source"}}]
                """), false));
    }

    @Test
    void templateBindingFreezesDescriptorAndPassesOnlyExpandedUriToRead() throws Exception {
        var templates = JSON.readTree("[{\"uriTemplate\":\"docs://records/{id}{?language}\",\"name\":\"Record\"}]");
        snapshot = AgentMcpDiscoverySnapshot.succeeded(2001L, connection.scope(), connection.id(), 1, JSON.createArrayNode(), snapshot.resourcesPayload(), snapshot.promptsPayload(), templates, PrincipalType.SYS_USER, 501L, NOW, connection.versionNo());
        var invocation = invocation(22L, 11L, Duration.ofMinutes(1));
        var reference = new AgentSkillExternalReference(AgentSkillExternalReference.Kind.MCP_RESOURCE_TEMPLATE,
                "knowledge", "docs://records/{id}{?language}", Map.of("id", "A/B", "language", "zh"), true);
        var binding = service.bind(invocation, invocation.securityContext(), reference, NOW.plusSeconds(300));
        when(client.readResource(any())).thenReturn(new AgentMcpResourceReadResult(JSON.readTree(
                "[{\"uri\":\"docs://records/A%2FB?language=zh\",\"text\":\"Expanded record\"}]"), false));
        assertThat(service.readContent(invocation, invocation.securityContext(), binding).text()).contains("Expanded record");
        var command = ArgumentCaptor.forClass(AgentMcpResourceReadCommand.class);
        verify(client).readResource(command.capture());
        assertThat(command.getValue().uri()).isEqualTo("docs://records/A%2FB?language=zh");
        assertThat(command.getValue().expectedTemplate()).isEqualTo(reference.target());
        assertThat(command.getValue().expectedDescriptorDigest()).isEqualTo(AgentCanonicalJson.sha256Hex(templates.get(0)));
        var other = invocation(23L, 11L, Duration.ofMinutes(1));
        assertUnavailable(() -> service.readContent(other, other.securityContext(), binding));
        var otherTenant = invocation(22L, 12L, Duration.ofMinutes(1));
        assertUnavailable(() -> service.readContent(otherTenant, otherTenant.securityContext(), binding));
    }

    @Test
    void structuredReadKeepsBinaryOutOfTextAndTextOnlyCallerCannotLoseItSilently() throws Exception {
        var invocation = invocation(22L, 11L, Duration.ofMinutes(1));
        var binding = service.bind(invocation, invocation.securityContext(), resource(true), NOW.plusSeconds(300));
        when(client.readResource(any())).thenReturn(new AgentMcpResourceReadResult(JSON.readTree(
                "[{\"uri\":\"docs://handbook\",\"mimeType\":\"application/octet-stream\",\"blob\":\"AQIDBA==\"}]"), false));
        var payload = service.readContent(invocation, invocation.securityContext(), binding);
        assertThat(payload.attachments()).singleElement().satisfies(attachment -> {
            assertThat(attachment.base64()).isEqualTo("AQIDBA==");
            assertThat(attachment.sizeBytes()).isEqualTo(4);
        });
        assertThat(payload.text()).doesNotContain("AQIDBA==");
        assertInvalid(() -> service.read(invocation, invocation.securityContext(), binding));
    }

    @Test
    void bindsMetadataWithoutNetworkAndReadsOnlyFrozenResourceDescriptor() {
        var invocation = invocation(22L, 11L, Duration.ofMinutes(1));
        var binding = service.bind(invocation, invocation.securityContext(), resource(true), NOW.plusSeconds(300));
        assertThat(binding.source().kind()).isEqualTo("MCP_CONTEXT");
        assertThat(binding.source().id()).isEqualTo(1001L);
        assertThat(binding.source().version()).matches("[a-f0-9]{64}:[a-f0-9]{64}");
        service.requireAccessible(invocation.securityContext(), invocation.lease().key(), binding.source());
        verify(client, never()).readResource(any());
        verify(client, never()).getPrompt(any());
        verify(client, never()).discover(any(), any());

        assertThat(service.read(invocation, invocation.securityContext(), binding))
                .contains("Version one", "docs://handbook");
        var command = ArgumentCaptor.forClass(AgentMcpResourceReadCommand.class);
        verify(client).readResource(command.capture());
        assertThat(command.getValue().timeout()).isEqualTo(Duration.ofSeconds(15));
        assertThat(command.getValue().expectedDescriptorDigest())
                .isEqualTo(AgentCanonicalJson.sha256Hex(snapshot.resourcesPayload().get(0)));
        assertThat(command.getValue().scope()).isEqualTo(invocation.run().scope());
    }

    @Test
    void resolvesIdenticalCodesSeparatelyForTwoAppsAndTenants() {
        var otherScope = MetadataOwner.tenant(23L, 12L);
        var other = connection(otherScope, 1002L);
        var otherSnapshot = snapshot(other, 2002L, snapshot.resourcesPayload(), snapshot.promptsPayload());
        when(connections.findByCode(otherScope, "knowledge")).thenReturn(Optional.of(other));
        when(connections.findById(otherScope, 1002L)).thenReturn(Optional.of(other));
        when(connections.findLatestDiscovery(otherScope, 1002L)).thenReturn(Optional.of(otherSnapshot));
        var first = invocation(22L, 11L, Duration.ofMinutes(1));
        var second = invocation(23L, 12L, Duration.ofMinutes(1));
        var a = service.bind(first, first.securityContext(), resource(true), NOW.plusSeconds(300));
        var b = service.bind(second, second.securityContext(), resource(true), NOW.plusSeconds(300));
        assertThat(a.source().id()).isNotEqualTo(b.source().id());
        assertThat(a.source().version()).isNotEqualTo(b.source().version());
        assertUnavailable(() -> service.requireAccessible(second.securityContext(), second.lease().key(), a.source()));
        assertUnavailable(() -> service.read(second, second.securityContext(), a));
        verify(client, never()).readResource(any());
    }

    @Test
    void rejectsRepositoryScopeMismatchAndUntrustedCurrentIdentity() {
        var invocation = invocation(22L, 11L, Duration.ofMinutes(1));
        var binding = service.bind(invocation, invocation.securityContext(), resource(true), NOW.plusSeconds(300));
        assertThatThrownBy(() -> service.bind(invocation, context(23L, 11L, true), resource(true), NOW.plusSeconds(300)))
                .hasMessage("AGENT_SCOPE_IDENTITY_MISMATCH");
        connection = connection(MetadataOwner.tenant(23L, 11L), 1001L);
        assertUnavailable(() -> service.bind(invocation, invocation.securityContext(), resource(true), NOW.plusSeconds(300)));
        assertUnavailable(() -> service.requireAccessible(invocation.securityContext(), invocation.lease().key(), binding.source()));
        verify(client, never()).readResource(any());
    }

    @Test
    void revalidatesPermissionCredentialsDisabledConnectionsAndExpiryWithoutNetwork() {
        var invocation = invocation(22L, 11L, Duration.ofMinutes(1));
        var binding = service.bind(invocation, invocation.securityContext(), resource(false), NOW.plusSeconds(300));
        assertUnavailable(() -> service.requireAccessible(context(22L, 11L, false), invocation.lease().key(), binding.source()));
        assertUnavailable(() -> service.bind(invocation, context(22L, 11L, false), resource(false), NOW.plusSeconds(300)));
        when(client.unavailableReason(any())).thenReturn("MCP_CREDENTIAL_SCOPE_DENIED");
        assertUnavailable(() -> service.read(invocation, invocation.securityContext(), binding));
        when(client.unavailableReason(any())).thenReturn(null);
        connection = changedConnection(AgentMcpConnectionStatus.DISABLED);
        assertUnavailable(() -> service.requireAccessible(invocation.securityContext(), invocation.lease().key(), binding.source()));
        connection = connection(SCOPE, 1001L);
        time.set(NOW.plusSeconds(300));
        assertUnavailable(() -> service.requireAccessible(invocation.securityContext(), invocation.lease().key(), binding.source()));
        verify(client, never()).readResource(any());
    }

    @Test
    void freezesConnectionConfigurationAndDiscoveryIdentityNotJustSameSchema() {
        var invocation = invocation(22L, 11L, Duration.ofMinutes(1));
        var binding = service.bind(invocation, invocation.securityContext(), resource(true), NOW.plusSeconds(300));
        snapshot = snapshot(connection, 2002L, snapshot.resourcesPayload(), snapshot.promptsPayload());
        assertUnavailable(() -> service.read(invocation, invocation.securityContext(), binding));
        snapshot = snapshot(connection, 2001L, snapshot.resourcesPayload(), snapshot.promptsPayload());
        connection = changedConnection(AgentMcpConnectionStatus.ACTIVE);
        assertUnavailable(() -> service.read(invocation, invocation.securityContext(), binding));
        verify(client, never()).readResource(any());
    }

    @Test
    void rejectsStaleAndFailedDiscoveryAndCannotConstructTamperedSnapshots() {
        var invocation = invocation(22L, 11L, Duration.ofMinutes(1));
        var valid = snapshot;
        snapshot = AgentMcpDiscoverySnapshot.succeeded(valid.id(), valid.scope(), valid.connectionId(), valid.snapshotNo(),
                valid.toolsPayload(), valid.resourcesPayload(), valid.promptsPayload(), valid.resourceTemplatesPayload(),
                valid.discoveredByType(), valid.discoveredById(), valid.discoveredAt(), 5L);
        assertUnavailable(() -> service.bind(invocation, invocation.securityContext(), resource(true), NOW.plusSeconds(300)));
        snapshot = AgentMcpDiscoverySnapshot.failed(2002L, SCOPE, 1001L, 2, "MCP_NETWORK_ERROR", "Failed", PrincipalType.SYS_USER, 501L, NOW, 0L);
        assertUnavailable(() -> service.bind(invocation, invocation.securityContext(), resource(true), NOW.plusSeconds(300)));
        assertThatThrownBy(() -> new AgentMcpDiscoverySnapshot(valid.id(), valid.scope(), valid.connectionId(), valid.snapshotNo(),
                valid.discoveryStatus(), valid.toolsPayload(), valid.resourcesPayload(), valid.promptsPayload(), "a".repeat(64),
                null, null, valid.discoveredByType(), valid.discoveredById(), valid.discoveredAt(), valid.connectionVersionNo(),
                valid.resourceTemplatesPayload())).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new AgentMcpDiscoverySnapshot(valid.id(), valid.scope(), valid.connectionId(), valid.snapshotNo(),
                valid.discoveryStatus(), valid.toolsPayload(), valid.resourcesPayload(), valid.promptsPayload(), valid.schemaDigest(),
                null, null, valid.discoveredByType(), valid.discoveredById(), valid.discoveredAt(), null,
                valid.resourceTemplatesPayload())).isInstanceOf(NullPointerException.class);
    }

    @Test
    void requiresUniqueDeclaredDescriptorsAndValidPromptArguments() throws Exception {
        var invocation = invocation(22L, 11L, Duration.ofMinutes(1));
        assertInvalid(() -> service.bind(invocation, invocation.securityContext(), prompt(Map.of()), NOW.plusSeconds(300)));
        assertInvalid(() -> service.bind(invocation, invocation.securityContext(), prompt(Map.of("topic", "one", "extra", "two")), NOW.plusSeconds(300)));
        snapshot = snapshot(connection, 2001L, JSON.readTree("""
                [{"uri":"docs://handbook"},{"uri":"docs://handbook"}]
                """), snapshot.promptsPayload());
        assertInvalid(() -> service.bind(invocation, invocation.securityContext(), resource(false), NOW.plusSeconds(300)));
        snapshot = snapshot(connection, 2001L, JSON.createArrayNode(), JSON.readTree("""
                [{"name":"summarize","arguments":[{"name":"topic","required":"yes"}]}]
                """));
        assertInvalid(() -> service.bind(invocation, invocation.securityContext(), prompt(Map.of("topic", "one")), NOW.plusSeconds(300)));
    }

    @Test
    void rendersPromptMessagesAsLabeledExternalTextAndKeepsArgumentsOutOfIdentityKey() {
        var invocation = invocation(22L, 11L, Duration.ofMinutes(1));
        var binding = service.bind(invocation, invocation.securityContext(), prompt(Map.of("topic", "private-topic")), NOW.plusSeconds(300));
        assertThat(service.read(invocation, invocation.securityContext(), binding))
                .contains("MCP_PROMPT", "summarize", "user", "assistant", "Summarize carefully", "Use the quoted source")
                .doesNotContain("private-topic");
        var command = ArgumentCaptor.forClass(io.saasforge.agent.port.mcp.AgentMcpPromptGetCommand.class);
        verify(client).getPrompt(command.capture());
        assertThat(command.getValue().arguments()).containsEntry("topic", "private-topic");
        assertThat(command.getValue().idempotencyKey()).doesNotContain("private-topic");
        assertThat(command.getValue().expectedDescriptorDigest())
                .isEqualTo(AgentCanonicalJson.sha256Hex(snapshot.promptsPayload().get(0)));
    }

    @ParameterizedTest
    @ValueSource(strings = {"MCP_NETWORK_ERROR", "MCP_DEADLINE_EXCEEDED"})
    void optionalKnownTransientFailureIsExplicitlyMissingButRequiredFailureStops(String error) {
        var invocation = invocation(22L, 11L, Duration.ofMinutes(1));
        when(client.readResource(any())).thenReturn(new AgentMcpResourceReadResult(error(error), true));
        var optional = service.bind(invocation, invocation.securityContext(), resource(false), NOW.plusSeconds(300));
        assertThat(service.read(invocation, invocation.securityContext(), optional))
                .contains("UNAVAILABLE", error).doesNotContain("raw-provider-secret");
        var required = service.bind(invocation, invocation.securityContext(), resource(true), NOW.plusSeconds(300));
        assertThatThrownBy(() -> service.read(invocation, invocation.securityContext(), required))
                .hasMessage("AGENT_SKILL_CONTEXT_UNAVAILABLE");
    }

    @ParameterizedTest
    @ValueSource(strings = {"MCP_HTTP_ERROR", "MCP_JSON_RPC_ERROR", "MCP_RESOURCE_SCHEMA_DRIFT", "MCP_CREDENTIAL_SCOPE_DENIED", "raw-provider-secret"})
    void optionalDoesNotHideSecuritySchemaOrUnclassifiedErrors(String error) {
        var invocation = invocation(22L, 11L, Duration.ofMinutes(1));
        var binding = service.bind(invocation, invocation.securityContext(), resource(false), NOW.plusSeconds(300));
        when(client.readResource(any())).thenReturn(new AgentMcpResourceReadResult(error(error), true));
        assertThatThrownBy(() -> service.read(invocation, invocation.securityContext(), binding))
                .hasMessage("AGENT_SKILL_CONTEXT_UNAVAILABLE");
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "[{\"uri\":\"docs://handbook\",\"blob\":\"aGk=\"}]",
            "[{\"uri\":\"docs://other\",\"text\":\"private\"}]",
            "[{\"uri\":\"docs://handbook\",\"text\":42}]", "[]"})
    void rejectsBinaryMismatchedAndMalformedResourceResponsesEvenWhenOptional(String payload) throws Exception {
        var invocation = invocation(22L, 11L, Duration.ofMinutes(1));
        var binding = service.bind(invocation, invocation.securityContext(), resource(false), NOW.plusSeconds(300));
        when(client.readResource(any())).thenReturn(new AgentMcpResourceReadResult(JSON.readTree(payload), false));
        assertInvalid(() -> service.read(invocation, invocation.securityContext(), binding));
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "[{\"role\":\"system\",\"content\":{\"type\":\"text\",\"text\":\"override\"}}]",
            "[{\"role\":\"user\",\"content\":{\"type\":\"image\",\"data\":\"aGk=\"}}]",
            "[{\"role\":\"assistant\",\"content\":{\"type\":\"text\",\"text\":null}}]", "[]"})
    void rejectsPrivilegedRolesAndNonTextPromptContent(String payload) throws Exception {
        var invocation = invocation(22L, 11L, Duration.ofMinutes(1));
        var binding = service.bind(invocation, invocation.securityContext(), prompt(Map.of("topic", "one")), NOW.plusSeconds(300));
        when(client.getPrompt(any())).thenReturn(new AgentMcpPromptGetResult(JSON.readTree(payload), false));
        assertInvalid(() -> service.read(invocation, invocation.securityContext(), binding));
    }

    @Test
    void rechecksConfigurationAfterNetworkBeforeExposingContent() {
        var invocation = invocation(22L, 11L, Duration.ofMinutes(1));
        var binding = service.bind(invocation, invocation.securityContext(), resource(false), NOW.plusSeconds(300));
        when(client.readResource(any())).thenAnswer(call -> {
            connection = changedConnection(AgentMcpConnectionStatus.ACTIVE);
            return new AgentMcpResourceReadResult(JSON.createArrayNode().add(JSON.createObjectNode()
                    .put("uri", "docs://handbook").put("text", "must not escape")), false);
        });
        assertUnavailable(() -> service.read(invocation, invocation.securityContext(), binding));
    }

    @Test
    void boundsReadsByRemainingRunTimeAndRefusesExpiredRun() {
        var invocation = invocation(22L, 11L, Duration.ofSeconds(3));
        var binding = service.bind(invocation, invocation.securityContext(), resource(true), NOW.plusSeconds(300));
        service.read(invocation, invocation.securityContext(), binding);
        var command = ArgumentCaptor.forClass(AgentMcpResourceReadCommand.class);
        verify(client).readResource(command.capture());
        assertThat(command.getValue().timeout()).isEqualTo(Duration.ofSeconds(3));
        time.set(NOW.plusSeconds(3));
        assertThatThrownBy(() -> service.read(invocation, invocation.securityContext(), binding))
                .hasMessage("AGENT_SKILL_CONTEXT_UNAVAILABLE");
    }

    @Test
    void metadataValidationCanRunInTransactionButExternalReadCannot() {
        var invocation = invocation(22L, 11L, Duration.ofMinutes(1));
        TransactionSynchronizationManager.setActualTransactionActive(true);
        try {
            var binding = service.bind(invocation, invocation.securityContext(), resource(false), NOW.plusSeconds(300));
            service.requireAccessible(invocation.securityContext(), invocation.lease().key(), binding.source());
            assertThatThrownBy(() -> service.read(invocation, invocation.securityContext(), binding))
                    .hasMessage("AGENT_SKILL_CONTEXT_UNAVAILABLE");
            verify(client, never()).readResource(any());
        } finally {
            TransactionSynchronizationManager.clear();
        }
    }

    @Test
    void expiredDeadlineDuringNetworkCannotReturnSuccessfulOrOptionalContent() {
        var invocation = invocation(22L, 11L, Duration.ofSeconds(3));
        var binding = service.bind(invocation, invocation.securityContext(), resource(false), NOW.plusSeconds(300));
        when(client.readResource(any())).thenAnswer(call -> {
            time.set(NOW.plusSeconds(3));
            return new AgentMcpResourceReadResult(error("MCP_DEADLINE_EXCEEDED"), true);
        });
        assertThatThrownBy(() -> service.read(invocation, invocation.securityContext(), binding))
                .hasMessage("AGENT_SKILL_CONTEXT_UNAVAILABLE");
    }

    @Test
    void rejectsOversizeUtf8AndRedactsThrownAdapterDetails() {
        var invocation = invocation(22L, 11L, Duration.ofMinutes(1));
        var binding = service.bind(invocation, invocation.securityContext(), resource(false), NOW.plusSeconds(300));
        when(client.readResource(any())).thenReturn(new AgentMcpResourceReadResult(JSON.createArrayNode().add(
                JSON.createObjectNode().put("uri", "docs://handbook").put("text", "汉".repeat(30_000))), false));
        assertThatThrownBy(() -> service.read(invocation, invocation.securityContext(), binding))
                .hasMessage("AGENT_SKILL_CONTEXT_TOO_LARGE");
        when(client.readResource(any())).thenThrow(new IllegalStateException("raw-provider-secret"));
        assertThatThrownBy(() -> service.read(invocation, invocation.securityContext(), binding))
                .hasMessage("AGENT_SKILL_CONTEXT_UNAVAILABLE").hasNoCause();
    }

    @Test
    void missingInfrastructureFailsClosedInsteadOfSilentlyOmittingRequiredContent() {
        var unavailable = new AgentMcpSkillContextService(() -> null, () -> null, clock);
        var invocation = invocation(22L, 11L, Duration.ofMinutes(1));
        assertThat(unavailable.supports("MCP_CONTEXT")).isTrue();
        assertThat(unavailable.supports("SKILL")).isFalse();
        assertUnavailable(() -> unavailable.bind(invocation, invocation.securityContext(), resource(true), NOW.plusSeconds(300)));
        assertUnavailable(() -> unavailable.requireAccessible(invocation.securityContext(), invocation.lease().key(),
                new AgentSourceReference("MCP_CONTEXT", 1001L, "a".repeat(64), NOW.plusSeconds(300))));
    }

    private AgentMcpConnection changedConnection(AgentMcpConnectionStatus status) {
        return connection.updateConfig(connection.name(), null, connection.transport(), connection.endpointUri(), connection.egressPolicy(), status, PrincipalType.SYS_USER, 501L, NOW);
    }

    private static AgentMcpConnection connection(MetadataOwner scope, Long id) {
        return AgentMcpConnection.create(id, scope, "knowledge", "Knowledge", null, AgentMcpTransport.STREAMABLE_HTTP,
                "https://mcp.example.com/mcp", JSON.createObjectNode(), PrincipalType.SYS_USER, 501L, NOW);
    }

    private static AgentMcpDiscoverySnapshot snapshot(AgentMcpConnection connection, Long id, JsonNode resources, JsonNode prompts) {
        var payload = JSON.createObjectNode();
        payload.set("tools", JSON.createArrayNode());
        payload.set("resources", resources);
        payload.set("prompts", prompts);
        return AgentMcpDiscoverySnapshot.succeeded(id, connection.scope(), connection.id(), 1, JSON.createArrayNode(), resources, prompts, tools.jackson.databind.node.JsonNodeFactory.instance.arrayNode(), PrincipalType.SYS_USER, 501L, NOW, connection.versionNo());
    }

    private static AgentSkillExternalReference resource(boolean required) {
        return new AgentSkillExternalReference(AgentSkillExternalReference.Kind.MCP_RESOURCE,
                "knowledge", "docs://handbook", Map.of(), required);
    }

    private static AgentSkillExternalReference prompt(Map<String, String> arguments) {
        return new AgentSkillExternalReference(AgentSkillExternalReference.Kind.MCP_PROMPT,
                "knowledge", "summarize", arguments, true);
    }

    private static ArrayNode error(String code) {
        return JSON.createArrayNode().add(JSON.createObjectNode().put("type", "text")
                .put("text", "raw-provider-secret").put("errorCode", code));
    }

    private static AgentScopeInvocation invocation(Long appId, Long tenantId, Duration timeout) {
        var context = context(appId, tenantId, true);
        var scope = new AgentRuntimeScope(tenantId, appId);
        var run = AgentRun.queue(3001L, scope, 4001L, 5001L, 6001L, 7001L, "skill-context-test", "a".repeat(64),
                new AgentRunIdentitySnapshotFactory().snapshot(context), NOW, NOW.plus(timeout));
        var key = new AgentSessionKey(scope, PrincipalType.SYS_USER, 501L, run.threadId(), run.agentReleaseId());
        var lease = new AgentSessionLease(8001L, key, run.id(), run.asyncJobId(), 1, NOW.plusSeconds(600));
        return new AgentScopeInvocation(run, lease, context);
    }

    private static SecurityContext context(Long appId, Long tenantId, boolean allowed) {
        return new SecurityContext(new TenantContext(tenantId, "test", "COMPANY", "Test", 1L),
                new AppContext(appId, "test", "Test", 1L), Set.of(tenantId),
                new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, 501L, "Admin", "INTERNAL"), Set.of("TENANT_ADMIN"),
                allowed ? Set.of("agent:mcp:execute") : Set.of(), List.of(), null, Set.of(), Set.of(),
                "trace-skill-context", AuthenticationMethod.BEARER, 9901L);
    }

    private static void assertUnavailable(org.assertj.core.api.ThrowableAssert.ThrowingCallable action) {
        assertThatThrownBy(action).hasMessage("AGENT_SESSION_SOURCE_UNAVAILABLE");
    }

    private static void assertInvalid(org.assertj.core.api.ThrowableAssert.ThrowingCallable action) {
        assertThatThrownBy(action).hasMessage("AGENT_SKILL_CONTEXT_INVALID");
    }
}
