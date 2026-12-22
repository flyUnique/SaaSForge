package io.saasforge.app.metadatarelease;

import io.saasforge.metadata.MetadataScope;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.agent.application.skill.AgentSkillInstallationService;
import io.saasforge.agent.core.mcp.AgentMcpConnection;
import io.saasforge.agent.core.mcp.AgentMcpTransport;
import io.saasforge.metadata.MetadataOwner;
import io.saasforge.agent.core.skill.AgentSkillContent;
import io.saasforge.app.metadatarelease.adapter.AgentSkillPortableContent;
import io.saasforge.metadata.installation.NativeMetadataOwner;
import io.saasforge.metadatarelease.core.model.BindingValue;
import io.saasforge.security.PrincipalType;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AgentSkillPortableContentTest {
    private final ObjectMapper json = new tools.jackson.databind.json.JsonMapper();
    @Test void fullNativeBodyCanBePreparedWhileDependencyIdentitiesRemainPortable() {
        var source = new AgentSkillInstallationService.Definition("guide", "Guide", "description", AgentSkillOwnedApplicationPostgresTest.content(), List.of(), List.of());
        var initial = AgentSkillPortableContent.from(source, Map.of(), Map.of());
        var ref = new io.saasforge.metadatarelease.core.model.ArtifactRef(new io.saasforge.metadatarelease.core.model.ArtifactKey("AGENT_SKILL_RELEASE", "APP", "source", null, "dependency"), "origin", "2", "a".repeat(64));
        var portable = new AgentSkillPortableContent(initial.code(), initial.name(), initial.description(), initial.body(), initial.resources(), initial.applicability(), List.of(ref), List.of());
        var owner = new NativeMetadataOwner(MetadataScope.APP, 2L, null);
        assertThat(portable.toContent(Map.of(), Map.of(), owner)).isEqualTo(source.content());
        assertThatThrownBy(() -> portable.toDefinition(Map.of(), Map.of(), Map.of(), Map.of(), owner)).isInstanceOf(IllegalArgumentException.class);
        assertThat(portable.dependencies()).containsExactly(ref);
    }
    @Test void fullSkillContentWithNoEnvironmentReferencesRoundTripsExactly() {
        var source = new AgentSkillInstallationService.Definition("guide", "Guide", "description", AgentSkillOwnedApplicationPostgresTest.content(), List.of(), List.of());
        var portable = AgentSkillPortableContent.from(source, Map.of(), Map.of());
        assertThat(AgentSkillPortableContent.decode(AgentSkillPortableContent.encode(portable))).isEqualTo(portable);
        assertThat(portable.toDefinition(Map.of(), Map.of(), Map.of(), Map.of(), new NativeMetadataOwner(MetadataScope.APP, 2L, null))).isEqualTo(source);
    }
    @Test void mcpReferencesAndApplicabilityPermissionsAreReconstructedFromQualifiedTargetBindings() throws Exception {
        var source = new AgentSkillInstallationService.Definition("guide", "Guide", "description", new AgentSkillContent("Full guidance", json.readTree("""
                [{"type":"MCP_RESOURCE_TEMPLATE","connectionCode":"source_mcp","uriTemplate":"source://guide/{topic}","arguments":{"topic":"rules"},"required":false},
                 {"type":"MCP_PROMPT","connectionCode":"source_mcp","name":"source_prompt","arguments":{"topic":"rules"},"required":true}]
                """), json.readTree("{\"principalTypes\":[\"SYS_USER\"],\"requiredPermissions\":[\"source:read\"]}")), List.of(), List.of());
        var portable = AgentSkillPortableContent.from(source, Map.of(), Map.of());
        assertThat(AgentSkillPortableContent.encode(portable)).doesNotContain("source_mcp", "source://", "source_prompt", "source:read");
        var owner = new NativeMetadataOwner(MetadataScope.TENANT, 2L, 12L);
        var connection = AgentMcpConnection.create(9007199254740993L, io.saasforge.agent.core.scope.AgentMetadataOwners.fromCoordinates(2L, 12L), "target_mcp", "Target", null,
                AgentMcpTransport.STREAMABLE_HTTP, "https://target.example.com/mcp", json.createObjectNode(), PrincipalType.SYS_USER, 1L, Instant.EPOCH);
        var bindings = Map.<String, BindingValue>of("agent.skill.mcp.0", new BindingValue.McpMember(connection.id(), "9007199254740995", BindingValue.McpMemberType.RESOURCE_TEMPLATE, "target://library/{topic}", "a".repeat(64)),
                "agent.skill.mcp.1", new BindingValue.McpMember(connection.id(), "9007199254740995", BindingValue.McpMemberType.PROMPT, "target_prompt", "b".repeat(64)),
                "agent.skill.permission.0", new BindingValue.PermissionReference(BindingValue.Kind.PERMISSION, new NativeMetadataOwner(MetadataScope.GLOBAL, null, null), "target:read"));
        var target = portable.toDefinition(bindings, Map.of(connection.id(), connection), Map.of(), Map.of(), owner);
        assertThat(target.content().resourceRefs().get(0).get("uriTemplate").asText()).isEqualTo("target://library/{topic}");
        assertThat(target.content().resourceRefs().get(0).get("required").booleanValue()).isFalse();
        assertThat(target.content().resourceRefs().get(1).get("name").asText()).isEqualTo("target_prompt");
        assertThat(target.content().applicability().get("requiredPermissions").get(0).asText()).isEqualTo("target:read");
        assertThat(target.content().body()).isEqualTo(source.content().body());
        assertThatThrownBy(() -> portable.toDefinition(bindings, Map.of(connection.id(), connection), Map.of(), Map.of(), new NativeMetadataOwner(MetadataScope.APP, 2L, null)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> portable.toDefinition(bindings, Map.of(connection.id(), connection), Map.of(), Map.of(), new NativeMetadataOwner(MetadataScope.TENANT, 1L, 12L)))
                .isInstanceOf(IllegalArgumentException.class);
    }
    @Test void missingCurrentContentAndWrongBindingTypesAreRejected() {
        assertThatThrownBy(() -> AgentSkillPortableContent.decode("{\"code\":\"guide\",\"name\":\"Guide\"}"))
                .isInstanceOf(RuntimeException.class);
    }
}
