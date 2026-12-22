package io.saasforge.app.agent.mcp;


import tools.jackson.databind.ObjectMapper;
import io.saasforge.agent.core.mcp.AgentMcpConnection;
import io.saasforge.agent.core.mcp.AgentMcpAuthentication;
import io.saasforge.app.credential.upgrade.AgentMcpLegacyGrants;
import io.saasforge.credential.core.model.CredentialMaterial;
import io.saasforge.agent.core.mcp.AgentMcpTransport;
import io.saasforge.metadata.MetadataOwner;
import io.saasforge.security.PrincipalType;
import org.junit.jupiter.api.Test;
import java.net.InetAddress;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AgentMcpSecurityTest {
    private final ObjectMapper mapper = new tools.jackson.databind.json.JsonMapper();

    @Test
    void legacyOfflineReaderRequiresExactScopeEndpointHeaderAndExplicitMaterialType() {
        var grant = new AgentMcpLegacyGrants.Grant("secret://registry", 22L, 11L,
                "https://mcp.example.com/mcp", "Authorization", "MCP_TOKEN");
        var reader = new AgentMcpLegacyGrants(List.of(grant));
        var mapping = new AgentMcpLegacyGrants.Mapping(grant, AgentMcpAuthentication.Scheme.BEARER);
        assertThat(reader.read(mapping, name -> "Bearer controlled-test-value"))
                .isEqualTo(new CredentialMaterial.BearerToken("controlled-test-value", null));
        for (var other : List.of(
                new AgentMcpLegacyGrants.Grant(grant.reference(), 23L, 11L, grant.endpointUri(), "Authorization", "MCP_TOKEN"),
                new AgentMcpLegacyGrants.Grant(grant.reference(), 22L, 12L, grant.endpointUri(), "Authorization", "MCP_TOKEN"),
                new AgentMcpLegacyGrants.Grant(grant.reference(), 22L, 11L, grant.endpointUri() + "/other", "Authorization", "MCP_TOKEN"),
                new AgentMcpLegacyGrants.Grant(grant.reference(), 22L, 11L, grant.endpointUri(), "X-Key", "MCP_TOKEN"))) {
            assertThatThrownBy(() -> reader.read(new AgentMcpLegacyGrants.Mapping(other, AgentMcpAuthentication.Scheme.BEARER),
                    name -> { throw new AssertionError("no material read"); })).hasMessage("MCP_LEGACY_GRANT_DENIED");
        }
        assertThatThrownBy(() -> reader.read(mapping, name -> "Bearer controlled-test-value\r\n"))
                .hasMessage("MCP_LEGACY_MATERIAL_INVALID");
        assertThatThrownBy(() -> reader.read(mapping, name -> "controlled-test-value"))
                .hasMessage("MCP_LEGACY_MATERIAL_INVALID");
    }

    @Test
    void ambiguousLegacyGrantIsRejectedBeforeReadingAnyEnvironmentValue() {
        var first = new AgentMcpLegacyGrants.Grant("secret://registry", 22L, 11L,
                "https://mcp.example.com/mcp", "Authorization", "FIRST_TEST_TOKEN");
        var second = new AgentMcpLegacyGrants.Grant("secret://registry", 22L, 11L,
                "https://mcp.example.com/mcp", "authorization", "SECOND_TEST_TOKEN");
        assertThatThrownBy(() -> new AgentMcpLegacyGrants(List.of(first, second))).hasMessage("MCP_LEGACY_GRANT_AMBIGUOUS");
    }

    @Test
    void readinessDoesNotAdmitMaterialOrResolveDns() throws Exception {
        var resolver = new io.saasforge.agent.port.mcp.AgentMcpCredentialResolver() {
            @Override public String credentialRevision(AgentMcpConnection connection) { return "none"; }
            @Override public Session admit(AgentMcpConnection connection, io.saasforge.agent.port.mcp.AgentMcpExecution execution,
                    Duration timeout) { throw new AssertionError("readiness must not admit"); }
        };
        var client = new StreamableHttpAgentMcpClient(mapper, request -> { throw new AssertionError("no send"); },
                resolver, new AgentMcpNetworkPolicy(Set.of(), host -> {
                    throw new AssertionError("readiness must not resolve DNS");
                }));
        assertThat(client.unavailableReason(connection(22L, "https://mcp.example.com/mcp", "{}"))).isNull();
    }

    @Test
    void rejectsPrivateAddressesBeforeTransport() throws Exception {
        AtomicInteger sent = new AtomicInteger();
        var client = new StreamableHttpAgentMcpClient(mapper, request -> {
            sent.incrementAndGet();
            throw new AssertionError("must not send");
        }, new UnauthenticatedAgentMcpCredentials(),
                new AgentMcpNetworkPolicy(Set.of(), host -> new InetAddress[] {InetAddress.getLoopbackAddress()}));
        assertThat(client.discover(connection(22L, "https://mcp.example.com/mcp", "{}"), Duration.ofSeconds(1))
                .failureCode()).isEqualTo("MCP_EGRESS_ADDRESS_DENIED");
        assertThat(sent).hasValue(0);
    }

    @Test
    void privateExceptionRequiresBothPlatformOriginAndConnectionAllowlist() throws Exception {
        var policy = new AgentMcpNetworkPolicy(Set.of("https://mcp.example.com:443"),
                host -> new InetAddress[] {InetAddress.getLoopbackAddress()});
        assertThatThrownBy(() -> policy.approve(connection(22L, "https://mcp.example.com/mcp",
                "{\"allowPrivateNetwork\":true}"))).hasMessage("MCP_EGRESS_ADDRESS_DENIED");
        assertThat(policy.approve(connection(22L, "https://mcp.example.com/mcp",
                "{\"allowPrivateNetwork\":true,\"allowedHosts\":[\"mcp.example.com\"]}"))).hasSize(1);
        assertThatThrownBy(() -> policy.approve(connection(22L, "https://other.example.com/mcp",
                "{\"allowPrivateNetwork\":true,\"allowedHosts\":[\"other.example.com\"]}")))
                .hasMessage("MCP_EGRESS_ADDRESS_DENIED");
    }

    @Test
    void transportDnsUsesOnlyApprovedAddressAndOriginalHost() throws Exception {
        InetAddress approved = InetAddress.getByAddress(new byte[] {8, 8, 8, 8});
        var resolver = new PinnedAgentMcpHttpTransport.PinnedDnsResolver("mcp.example.com", List.of(approved));
        assertThat(resolver.resolve("mcp.example.com")).containsExactly(approved);
        assertThatThrownBy(() -> resolver.resolve("other.example.com")).isInstanceOf(java.net.UnknownHostException.class);
        assertThatThrownBy(() -> resolver.resolveCanonicalHostname("other.example.com"))
                .isInstanceOf(java.net.UnknownHostException.class);
    }

    @Test
    void rejectsMixedDnsAndReservedIpv4AndIpv6Ranges() throws Exception {
        for (String denied : List.of("127.0.0.1", "10.0.0.1", "100.64.0.1", "192.0.2.1", "198.51.100.1",
                "203.0.113.1", "::1", "fc00::1", "fe80::1", "::ffff:127.0.0.1", "64:ff9b::7f00:1",
                "2002:7f00:1::1", "2001:db8::1", "2001::1", "3fff::1")) {
            var policy = new AgentMcpNetworkPolicy(Set.of(), host -> new InetAddress[] {
                    InetAddress.getByAddress(new byte[] {8, 8, 8, 8}), InetAddress.getByName(denied)});
            assertThatThrownBy(() -> policy.approve(connection(22L, "https://mcp.example.com/mcp", "{}")))
                    .as(denied).hasMessage("MCP_EGRESS_ADDRESS_DENIED");
        }
    }

    @Test
    void operationDeadlineIncludesDnsResolution() throws Exception {
        var release = new java.util.concurrent.CountDownLatch(1);
        var client = new StreamableHttpAgentMcpClient(mapper, request -> { throw new AssertionError("no send"); },
                new UnauthenticatedAgentMcpCredentials(),
                new AgentMcpNetworkPolicy(Set.of(), host -> {
                    try { release.await(); } catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); }
                    return new InetAddress[] {InetAddress.getLoopbackAddress()};
                }));
        try {
            var connection = connection(22L, "https://mcp.example.com/mcp", "{}");
            org.junit.jupiter.api.Assertions.assertTimeoutPreemptively(Duration.ofSeconds(2), () ->
                    assertThat(client.discover(connection, Duration.ofMillis(30)).failureCode())
                            .isEqualTo("MCP_DEADLINE_EXCEEDED"));
        } finally {
            release.countDown();
        }
    }

    private AgentMcpConnection connection(Long app, String endpoint, String egress) throws Exception {
        return AgentMcpConnection.create(100L, MetadataOwner.tenant(app, 11L), "registry", "Registry", null,
                AgentMcpTransport.STREAMABLE_HTTP, endpoint,
                mapper.readTree(egress), PrincipalType.SYS_USER, 501L, Instant.parse("2026-09-08T00:00:00Z"));
    }
}
