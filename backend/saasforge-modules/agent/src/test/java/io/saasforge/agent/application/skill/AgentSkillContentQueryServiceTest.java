package io.saasforge.agent.application.skill;

import io.saasforge.agent.core.scope.AgentMetadataLookup;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.metadata.MetadataOwner;
import io.saasforge.agent.core.skill.AgentSkillContent;
import io.saasforge.agent.core.skill.AgentSkillDefinition;
import io.saasforge.agent.core.skill.AgentSkillRelease;
import io.saasforge.agent.port.metadata.AgentSkillDefinitionRepository;
import io.saasforge.agent.port.metadata.AgentSkillReleaseRepository;
import io.saasforge.error.ApplicationException;
import io.saasforge.security.AppContext;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class AgentSkillContentQueryServiceTest {
    private static final Instant NOW = Instant.parse("2026-09-08T00:00:00Z");
    private static final ObjectMapper JSON = new tools.jackson.databind.json.JsonMapper();
    private final AgentSkillDefinitionRepository definitions = mock(AgentSkillDefinitionRepository.class);
    private final AgentSkillReleaseRepository releases = mock(AgentSkillReleaseRepository.class);
    private final AgentSkillContentQueryService service = new AgentSkillContentQueryService(definitions, releases);

    @Test
    void readsExactVersionBodyResourcesAndApplicability() {
        MetadataOwner scope = MetadataOwner.tenant(22L, 11L);
        AgentSkillRelease release = available(scope);
        var preview = service.get(context(22L, true), 100L, 200L);
        assertThat(preview.releaseId()).isEqualTo(200L);
        assertThat(preview.contentHash()).isEqualTo(release.contentHash());
        assertThat(preview.content().body()).isEqualTo("Internal instructions");
        assertThat(preview.content().resourceRefs()).hasSize(1);

        ((tools.jackson.databind.node.ArrayNode) preview.content().resourceRefs()).removeAll();
        assertThat(release.content().resourceRefs()).hasSize(1);
    }

    @Test
    void deniesCrossAppTenantOrDefinitionEvenIfAnAdapterReturnsAMismatchedRow() {
        available(MetadataOwner.tenant(22L, 11L));
        assertThatThrownBy(() -> service.get(context(23L, true), 100L, 200L)).isInstanceOf(ApplicationException.class);

        available(MetadataOwner.tenant(22L, 12L));
        assertThatThrownBy(() -> service.get(context(22L, true), 100L, 200L)).isInstanceOf(ApplicationException.class);
        available(MetadataOwner.tenant(22L, 11L));
        assertThatThrownBy(() -> service.get(context(22L, true), 101L, 200L)).isInstanceOf(ApplicationException.class);
    }

    @Test
    void permitsSameAppSharedContentButRequiresReadPermissionBeforeRepositoryAccess() {
        available(MetadataOwner.app(22L));
        assertThat(service.get(context(22L, true), 100L, 200L).content().body()).isEqualTo("Internal instructions");
        var unseenDefinitions = mock(AgentSkillDefinitionRepository.class);
        var unseenReleases = mock(AgentSkillReleaseRepository.class);
        var denied = new AgentSkillContentQueryService(unseenDefinitions, unseenReleases);
        assertThatThrownBy(() -> denied.get(context(22L, false), 100L, 200L)).isInstanceOf(ApplicationException.class);
        verifyNoInteractions(unseenDefinitions, unseenReleases);
    }

    private AgentSkillRelease available(MetadataOwner scope) {
        var definition = AgentSkillDefinition.create(100L, scope, "guide", "Guide", null,
                PrincipalType.SYS_USER, 501L, NOW);
        var content = new AgentSkillContent("Internal instructions", JSON.createArrayNode().add(
                JSON.createObjectNode().put("type", "MCP_RESOURCE").put("connectionCode", "registry")
                        .put("uri", "resource://guide").put("required", true)), JSON.createObjectNode());
        var release = AgentSkillRelease.stage(200L, scope, 100L, 2, content, List.of(), List.of(),
                "stage-2", "a".repeat(64), PrincipalType.SYS_USER, 501L, NOW);
        when(definitions.findVisibleById(any(io.saasforge.agent.core.scope.AgentMetadataLookup.class), eq(100L))).thenReturn(Optional.of(definition));
        when(releases.findVisibleById(any(io.saasforge.agent.core.scope.AgentMetadataLookup.class), eq(200L))).thenReturn(Optional.of(release));
        return release;
    }

    private static SecurityContext context(Long appId, boolean permission) {
        return new SecurityContext(new TenantContext(11L, "admin", "ADMIN", "Admin", 1L),
                new AppContext(appId, "app-" + appId, "App", 1L), Set.of(11L),
                new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, 501L, "Admin", "INTERNAL"), Set.of(),
                permission ? Set.of("agent:skill:read") : Set.of(), List.of(), null, Set.of(), Set.of(),
                "trace-preview", AuthenticationMethod.BEARER, 9901L);
    }
}
