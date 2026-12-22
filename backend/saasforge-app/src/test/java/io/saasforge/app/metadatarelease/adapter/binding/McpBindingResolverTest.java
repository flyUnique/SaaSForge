package io.saasforge.app.metadatarelease.adapter.binding;


import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.JsonNodeFactory;
import io.saasforge.agent.core.mcp.AgentMcpConnection;
import io.saasforge.agent.core.mcp.AgentMcpDiscoverySnapshot;
import io.saasforge.agent.core.mcp.AgentMcpMemberSchemas;
import io.saasforge.agent.core.mcp.AgentMcpTransport;
import io.saasforge.metadata.MetadataOwner;
import io.saasforge.agent.port.metadata.AgentMcpBindingCandidateRepository;
import io.saasforge.agent.port.metadata.AgentMcpConnectionRepository;
import io.saasforge.agent.port.mcp.AgentMcpClient;
import io.saasforge.metadatarelease.core.json.PortableArtifactJson;
import io.saasforge.metadatarelease.core.model.BindingValue;
import io.saasforge.metadatarelease.core.model.EnvironmentRequirement;
import io.saasforge.metadatarelease.core.model.ReleaseAccess;
import io.saasforge.metadatarelease.core.model.ReleaseActor;
import io.saasforge.metadatarelease.port.EnvironmentBindingResolver.CandidateQuery;
import io.saasforge.security.AppContext;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityActor;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.mockito.Mockito.verify;

class McpBindingResolverTest {
    private final ObjectMapper json = new tools.jackson.databind.json.JsonMapper();
    private final MetadataOwner scope = MetadataOwner.tenant(21L, 11L);
    private final AgentMcpConnectionRepository connections = mock(AgentMcpConnectionRepository.class);
    private final AgentMcpBindingCandidateRepository candidates = mock(AgentMcpBindingCandidateRepository.class);
    private final AgentMcpClient client = mock(AgentMcpClient.class, org.mockito.Mockito.CALLS_REAL_METHODS);
    private AgentMcpConnection connection;
    private AgentMcpDiscoverySnapshot discovery;
    private final ReleaseAccess access = access();

    @BeforeEach
    void nativeDiscovery() throws Exception {
        connection = AgentMcpConnection.create(41L, scope, "target-tools", "Tools", null,
                AgentMcpTransport.STREAMABLE_HTTP, "https://mcp.example/runtime",
                json.readTree("{}"), PrincipalType.SYS_USER, 31L, Instant.EPOCH);
        discovery = AgentMcpDiscoverySnapshot.succeeded(51L, scope, 41L, 1,
                json.readTree("[{\"name\":\"lookup\",\"inputSchema\":{\"type\":\"object\"},\"outputSchema\":{\"type\":\"object\"}}]"),
                json.readTree("[{\"uri\":\"knowledge://document/" + "a".repeat(300) + "\",\"mimeType\":\"text/plain\"}]"),
                json.readTree("[{\"name\":\"explain\",\"arguments\":[{\"name\":\"question\",\"required\":true}]}]"),
                JsonNodeFactory.instance.arrayNode(), PrincipalType.SYS_USER, 31L, Instant.EPOCH, 0);
        when(connections.findById(scope, 41L)).thenReturn(Optional.of(connection));
        when(connections.findLatestDiscovery(scope, 41L)).thenReturn(Optional.of(discovery));
    }

    @Test
    void selectedResourceTenantDrivesExactNativeDiscoveryRatherThanTheOperationTenant() throws Exception {
        var selected = MetadataOwner.tenant(21L,17L);
        var targetConnection = AgentMcpConnection.create(41L,selected,"target-tools","Tools",null,
                AgentMcpTransport.STREAMABLE_HTTP,"https://mcp.example/runtime",json.readTree("{}"),
                PrincipalType.SYS_USER,31L,Instant.EPOCH);
        var targetDiscovery = AgentMcpDiscoverySnapshot.succeeded(51L,selected,41L,1,
                json.readTree("[{\"name\":\"lookup\",\"inputSchema\":{\"type\":\"object\"},\"outputSchema\":{\"type\":\"object\"}}]"),
                JsonNodeFactory.instance.arrayNode(),JsonNodeFactory.instance.arrayNode(),JsonNodeFactory.instance.arrayNode(),
                PrincipalType.SYS_USER,31L,Instant.EPOCH,0);
        when(connections.findById(selected,41L)).thenReturn(Optional.of(targetConnection));
        when(connections.findLatestDiscovery(selected,41L)).thenReturn(Optional.of(targetDiscovery));
        var type = AgentMcpMemberSchemas.MemberType.TOOL;
        var digest = AgentMcpMemberSchemas.schemaDigest(AgentMcpMemberSchemas.require(targetDiscovery,type,"lookup"),type);
        var scope = new io.saasforge.metadatarelease.core.model.BindingScope(access,
                new io.saasforge.metadata.installation.NativeMetadataOwner(io.saasforge.metadata.MetadataScope.TENANT,21L,17L),"metadata-release:binding:write");
        var resolver = new McpBindingResolver(BindingValue.Kind.MCP_TOOL,connections,candidates,client);
        assertThat(resolver.resolve(scope,requirement(BindingValue.Kind.MCP_TOOL,digest),
                new BindingValue.McpMember(41L,"51",BindingValue.McpMemberType.TOOL,"lookup",digest))).isNotNull();
        verify(connections).findById(selected,41L);
        assertThat(access.securityContext().tenantId()).isEqualTo(11L);
    }

    @Test
    void allMcpKindsBindExactTargetDiscoveryAndRevalidateItsRevision() {
        for (var type : List.of(AgentMcpMemberSchemas.MemberType.TOOL, AgentMcpMemberSchemas.MemberType.RESOURCE, AgentMcpMemberSchemas.MemberType.PROMPT)) {
            String code = switch (type) { case TOOL -> "lookup"; case RESOURCE -> "knowledge://document/" + "a".repeat(300); case PROMPT -> "explain"; default -> throw new AssertionError(); };
            String digest = AgentMcpMemberSchemas.schemaDigest(AgentMcpMemberSchemas.require(discovery, type, code), type);
            BindingValue.McpMemberType bindingType = BindingValue.McpMemberType.valueOf(type.name());
            var value = new BindingValue.McpMember(41L, "51", bindingType, code, digest);
            var resolver = new McpBindingResolver(value.kind(), connections, candidates, client);
            var requirement = requirement(value.kind(), digest);
            var binding = resolver.resolve(BindingScopes.tenant(access), requirement, value);
            assertThat(binding.value()).isEqualTo(value);
            assertThat(binding.toString()).doesNotContain("mcp.example", "secret://private-secret");
            assertThat(resolver.revalidate(BindingScopes.tenant(access), requirement, binding).valid()).isTrue();
        }
    }

    @Test
    void changedConnectionLatestDiscoveryOrSchemaInvalidatesTheBinding() {
        var value = tool(); var resolver = new McpBindingResolver(value.kind(), connections, candidates, client);
        var requirement = requirement(value.kind(), value.schemaDigest());
        var binding = resolver.resolve(BindingScopes.tenant(access), requirement, value);
        when(connections.findLatestDiscovery(scope, 41L)).thenReturn(Optional.of(AgentMcpDiscoverySnapshot.failed(
                52L, scope, 41L, 2, "FAILED", null, PrincipalType.SYS_USER, 31L, Instant.EPOCH, 0)));
        assertThat(resolver.revalidate(BindingScopes.tenant(access), requirement, binding).valid()).isFalse();
        when(connections.findLatestDiscovery(scope, 41L)).thenReturn(Optional.of(discovery));
        when(client.unavailableReason(connection)).thenReturn("MCP_CLIENT_UNAVAILABLE");
        assertThat(resolver.revalidate(BindingScopes.tenant(access), requirement, binding).valid()).isFalse();
    }

    @Test
    void wrongAppAndWrongTenantNativeRowsNeverAuthorizeTheTarget() {
        var value = tool(); var resolver = new McpBindingResolver(value.kind(), connections, candidates, client);
        when(connections.findById(scope, 41L)).thenReturn(Optional.of(AgentMcpConnection.create(41L,
                MetadataOwner.tenant(99L, 11L), "target-tools", "Tools", null, AgentMcpTransport.STREAMABLE_HTTP,
                "https://mcp.example/runtime", JsonNodeFactory.instance.objectNode(),
                PrincipalType.SYS_USER, 31L, Instant.EPOCH)));
        assertThatThrownBy(() -> resolver.resolve(BindingScopes.tenant(access), requirement(value.kind(), value.schemaDigest()), value))
                .hasMessage("RELEASE_TARGET_MCP_UNAVAILABLE");
    }

    @Test
    void boundedNativeCandidatePageKeepsTargetMemberAndSnapshotIdentity() {
        var value = tool(); var resolver = new McpBindingResolver(value.kind(), connections, candidates, client);
        when(candidates.page(scope, AgentMcpMemberSchemas.MemberType.TOOL, 0, 20, "lookup"))
                .thenReturn(List.of(new AgentMcpBindingCandidateRepository.Candidate(41L, 51L, "lookup")));
        assertThat(resolver.candidates(BindingScopes.tenant(access), requirement(value.kind(), value.schemaDigest()), new CandidateQuery(0, 20, "lookup")).items())
                .singleElement().satisfies(candidate -> assertThat(candidate.value()).isEqualTo(value));
    }

    private BindingValue.McpMember tool() {
        return new BindingValue.McpMember(41L, "51", BindingValue.McpMemberType.TOOL, "lookup",
                AgentMcpMemberSchemas.schemaDigest(discovery.toolsPayload().get(0), AgentMcpMemberSchemas.MemberType.TOOL));
    }
    private static EnvironmentRequirement requirement(BindingValue.Kind kind, String digest) {
        String contract = "{\"schemaVersion\":1,\"memberSchemaDigest\":\"" + digest + "\"}";
        return new EnvironmentRequirement("mcp-member", kind.name(), contract, new PortableArtifactJson().digest(contract));
    }
    private static ReleaseAccess access() {
        var context = new SecurityContext(new TenantContext(11L, "operations", "INTERNAL", "Operations", 1L),
                new AppContext(21L, "saasforge", "SaaSForge", 1L), new SecurityActor(PrincipalType.SYS_USER, 31L, "operator", "INTERNAL"),
                Set.of(), Set.of("agent:mcp:read"), List.of(), "trace");
        return new ReleaseAccess(21L, "saasforge", 11L, new ReleaseActor(PrincipalType.SYS_USER, 31L, null), context);
    }
}
