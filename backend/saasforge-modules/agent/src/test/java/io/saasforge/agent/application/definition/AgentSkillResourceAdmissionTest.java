package io.saasforge.agent.application.definition;

import io.saasforge.agent.core.scope.AgentMetadataLookup;


import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.agent.core.definition.AgentRelease;
import io.saasforge.agent.core.definition.AgentReleaseSkillBinding;
import io.saasforge.metadata.MetadataOwner;
import io.saasforge.agent.core.skill.AgentSkillContent;
import io.saasforge.agent.core.skill.AgentSkillRef;
import io.saasforge.agent.core.skill.AgentSkillRelease;
import io.saasforge.agent.port.metadata.AgentCapabilityRepository;
import io.saasforge.agent.port.metadata.AgentSkillReleaseRepository;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;

import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

class AgentSkillResourceAdmissionTest {
    @Test
    void publicationAdmitsDeclaredResourceReferencesForScopedLazyCapture() throws Exception {
        var scope = MetadataOwner.tenant(11L, 42L);
        var json = new tools.jackson.databind.json.JsonMapper();
        var content =
                new AgentSkillContent(
                        "Use external content",
                        json.readTree(
                                "[{\"type\":\"MCP_RESOURCE\",\"connectionCode\":\"registry\",\"uri\":\"data://company\"}]"),
                        json.createObjectNode());
        var now = Instant.parse("2026-09-27T00:00:00Z");
        var skill =
                AgentSkillRelease.stage(
                                101L,
                                scope,
                                102L,
                                1,
                                content,
                                List.of(),
                                List.of(),
                                "resource-fixture",
                                "a".repeat(64),
                                PrincipalType.SYS_USER,
                                501L,
                                now)
                        .activate(PrincipalType.SYS_USER, 501L, now);
        var skills = mock(AgentSkillReleaseRepository.class);
        when(skills.findVisibleById(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(scope), 101L)).thenReturn(Optional.of(skill));
        when(skills.findVisibleByDefinitionCodeAndReleaseNo(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(scope), "resource-skill", 1)).thenReturn(Optional.of(skill));
        var release = mock(AgentRelease.class);
        when(release.content())
                .thenReturn(mock(io.saasforge.agent.core.definition.AgentReleaseContent.class));
        when(release.capabilityBindings()).thenReturn(List.of());
        when(release.skillBindings())
                .thenReturn(
                        List.of(
                                new AgentReleaseSkillBinding(
                                        101L,
                                        new AgentSkillRef("resource-skill", 1),
                                        skill.contentHash())));
        var validator =
                new AgentReleaseDependencyValidator(
                        mock(AgentCapabilityRepository.class), skills, List.of());
        assertThatCode(
                        () ->
                                validator.validate(
                                        mock(SecurityContext.class),
                                        scope,
                                        release,
                                        (context, code, required) -> {}))
                .doesNotThrowAnyException();
    }
}
