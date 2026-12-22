package io.saasforge.agent.core.mcp;


import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.ObjectNode;
import io.saasforge.metadata.MetadataOwner;
import io.saasforge.security.PrincipalType;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.Arrays;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AgentMcpContractTest {

    private static final MetadataOwner TENANT_SCOPE = MetadataOwner.tenant(22L, 11L);
    private static final Instant NOW = Instant.parse("2026-08-27T13:30:00Z");
    private static final ObjectMapper OBJECT_MAPPER = new tools.jackson.databind.json.JsonMapper();
    private static final String DIGEST = "a".repeat(64);

    @Test
    void digestIncludesEveryDiscoveryCollectionAndFreezesDescriptors() {
        var empty = OBJECT_MAPPER.createArrayNode();
        String emptyDigest = AgentMcpDiscoverySnapshot.schemaDigest(empty, empty, empty, empty);
        assertThat(emptyDigest).isEqualTo("2df90e861dc0542fba0b342ac13d86b2140a3272c94f04f5af1f1271a9dad146");
        var templates = OBJECT_MAPPER.createArrayNode()
                .add(object().put("uriTemplate", "context://guide/{topic}").put("name", "Guide"));
        String templateDigest = AgentMcpDiscoverySnapshot.schemaDigest(empty, empty, empty, templates);
        var snapshot = AgentMcpDiscoverySnapshot.succeeded(9101L, TENANT_SCOPE, 1001L, 1, empty, empty, empty, templates, PrincipalType.SYS_USER, 501L, NOW, 3L);
        templates.removeAll();
        ((ArrayNode) snapshot.resourceTemplatesPayload()).removeAll();

        assertThat(templateDigest).isNotEqualTo(emptyDigest);
        assertThat(snapshot.resourceTemplatesPayload()).hasSize(1);
        assertThat(snapshot.resourcesPayload()).isEmpty();
        assertThat(snapshot.connectionVersionNo()).isEqualTo(3L);
        assertThat(snapshot.schemaDigest()).isEqualTo(templateDigest);
        var emptySnapshot = AgentMcpDiscoverySnapshot.succeeded(9102L, TENANT_SCOPE, 1001L, 1, empty, empty, empty, tools.jackson.databind.node.JsonNodeFactory.instance.arrayNode(), PrincipalType.SYS_USER, 501L, NOW, 0L);
        assertThat(emptySnapshot.resourceTemplatesPayload()).isEmpty();
        assertThat(emptySnapshot.schemaDigest()).isEqualTo(emptyDigest);
    }

    @Test
    void connectionRejectsAppSharedScopeUnsafeEndpointAndInProcessStdio() {
        assertThatThrownBy(() -> connectionBuilder()
                .scope(MetadataOwner.app(22L))
                .build())
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("tenant");

        assertThatThrownBy(() -> connectionBuilder()
                .endpointUri("http://mcp.example.test/sse")
                .build())
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("https");

        assertThatThrownBy(() -> connectionBuilder()
                .endpointUri("https://token@mcp.example.test/sse#fragment")
                .build())
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("userinfo");

        assertThat(Arrays.stream(AgentMcpTransport.values()).map(Enum::name))
                .containsExactly("STREAMABLE_HTTP");
    }

    @Test
    void rejectsUnknownTransportValuesAtTheCurrentProtocolBoundary() {
        assertThatThrownBy(() -> AgentMcpTransport.valueOf("HTTP_SSE"))
                .isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void updatingConnectionPreservesScopeAndCreatorWhileAdvancingVersionWithServerActor() {
        AgentMcpConnection existing = connectionBuilder().build();

        AgentMcpConnection next = existing.updateConfig(
                "GitHub read/write",
                "Updated description",
                AgentMcpTransport.STREAMABLE_HTTP,
                "https://mcp.example.test/v2",
                object().put("allowHosts", "mcp.example.test"),
                AgentMcpConnectionStatus.DISABLED,
                PrincipalType.SYS_USER,
                502L,
                NOW.plusSeconds(60)
        );

        assertThat(next.id()).isEqualTo(existing.id());
        assertThat(next.scope()).isEqualTo(TENANT_SCOPE);
        assertThat(next.code()).isEqualTo("github");
        assertThat(next.createdByType()).isEqualTo(PrincipalType.SYS_USER);
        assertThat(next.createdById()).isEqualTo(501L);
        assertThat(next.createdAt()).isEqualTo(NOW);
        assertThat(next.updatedByType()).isEqualTo(PrincipalType.SYS_USER);
        assertThat(next.updatedById()).isEqualTo(502L);
        assertThat(next.updatedAt()).isEqualTo(NOW.plusSeconds(60));
        assertThat(next.versionNo()).isEqualTo(1L);
    }

    @Test
    void discoverySnapshotDeepCopiesJsonAndTreatsMcpPromptsAsDraftImportsOnly() {
        ArrayNode tools = OBJECT_MAPPER.createArrayNode()
                .add(object().put("name", "issues.list").set("inputSchema", object().put("type", "object")));
        ArrayNode resources = OBJECT_MAPPER.createArrayNode()
                .add(object().put("uriTemplate", "repo://{owner}/{repo}/issues"));
        ArrayNode prompts = OBJECT_MAPPER.createArrayNode()
                .add(object().put("name", "triage_issue").put("body", "untrusted remote prompt"));

        AgentMcpDiscoverySnapshot snapshot = AgentMcpDiscoverySnapshot.succeeded(9001L, TENANT_SCOPE, 1001L, 3, tools, resources, prompts, JsonNodeFactory.instance.arrayNode(), PrincipalType.SYS_USER, 501L, NOW, 0L);

        tools.add(object().put("name", "issues.delete"));
        ((ArrayNode) snapshot.toolsPayload()).add(object().put("name", "mutated-return"));

        assertThat(snapshot.toolsPayload()).hasSize(1);
        assertThat(snapshot.toolsPayload().get(0).get("name").asText()).isEqualTo("issues.list");
        assertThat(snapshot.resourcesPayload()).hasSize(1);
        assertThat(snapshot.promptsPayload()).hasSize(1);
        assertThat(snapshot.schemaDigest()).isEqualTo(AgentMcpDiscoverySnapshot.schemaDigest(
                snapshot.toolsPayload(), snapshot.resourcesPayload(), snapshot.promptsPayload(), snapshot.resourceTemplatesPayload()));
        assertThat(snapshot.discoveryStatus()).isEqualTo(AgentMcpDiscoveryStatus.SUCCEEDED);
        assertThat(snapshot.discoveredByType()).isEqualTo(PrincipalType.SYS_USER);
        assertThat(snapshot.discoveredById()).isEqualTo(501L);
    }

    @Test
    void failedDiscoverySnapshotRequiresSafeFailureCodeAndDoesNotForgeMutableAuditColumns() {
        AgentMcpDiscoverySnapshot snapshot = AgentMcpDiscoverySnapshot.failed(9002L, TENANT_SCOPE, 1001L, 4, "MCP_DISCOVERY_TIMEOUT", "MCP discovery timed out", PrincipalType.SYS_USER, 501L, NOW, 0L);

        assertThat(snapshot.discoveryStatus()).isEqualTo(AgentMcpDiscoveryStatus.FAILED);
        assertThat(snapshot.toolsPayload()).hasSize(0);
        assertThat(snapshot.resourcesPayload()).hasSize(0);
        assertThat(snapshot.promptsPayload()).hasSize(0);
        assertThat(snapshot.failureCode()).isEqualTo("MCP_DISCOVERY_TIMEOUT");
        assertThat(snapshot.failureMessage()).isEqualTo("MCP discovery timed out");
        assertThat(snapshot.discoveredByType()).isEqualTo(PrincipalType.SYS_USER);
        assertThat(snapshot.discoveredAt()).isEqualTo(NOW);

        assertThatThrownBy(() -> AgentMcpDiscoverySnapshot.failed(9003L, TENANT_SCOPE, 1001L, 5, "", "empty code", PrincipalType.SYS_USER, 501L, NOW, 0L))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("failureCode");
    }

    @Test
    void snapshotRejectsMissingConnectionFenceAndMismatchedContentDigest() {
        var empty = OBJECT_MAPPER.createArrayNode();
        String digest = AgentMcpDiscoverySnapshot.schemaDigest(empty, empty, empty, empty);
        assertThatThrownBy(() -> new AgentMcpDiscoverySnapshot(9301L, TENANT_SCOPE, 1001L, 1,
                AgentMcpDiscoveryStatus.SUCCEEDED, empty, empty, empty, digest, null, null,
                PrincipalType.SYS_USER, 501L, NOW, null, empty)).hasMessageContaining("connectionVersionNo");
        assertThatThrownBy(() -> new AgentMcpDiscoverySnapshot(9302L, TENANT_SCOPE, 1001L, 1,
                AgentMcpDiscoveryStatus.SUCCEEDED, empty, empty, empty, "a".repeat(64), null, null,
                PrincipalType.SYS_USER, 501L, NOW, 0L, empty)).hasMessageContaining("schemaDigest");
    }

    private static AgentMcpConnectionBuilder connectionBuilder() {
        return new AgentMcpConnectionBuilder();
    }

    private static ObjectNode object() {
        return OBJECT_MAPPER.createObjectNode();
    }

    private static final class AgentMcpConnectionBuilder {

        private MetadataOwner scope = TENANT_SCOPE;
        private String endpointUri = "https://mcp.example.test/sse";

        private AgentMcpConnectionBuilder scope(MetadataOwner scope) {
            this.scope = scope;
            return this;
        }

        private AgentMcpConnectionBuilder endpointUri(String endpointUri) {
            this.endpointUri = endpointUri;
            return this;
        }

        private AgentMcpConnection build() {
            return AgentMcpConnection.create(
                    1001L,
                    scope,
                    "github",
                    "GitHub",
                    "GitHub MCP",
                    AgentMcpTransport.STREAMABLE_HTTP,
                    endpointUri,
                    object().put("allowHosts", "mcp.example.test"),
                    PrincipalType.SYS_USER,
                    501L,
                    NOW
            );
        }
    }
}
