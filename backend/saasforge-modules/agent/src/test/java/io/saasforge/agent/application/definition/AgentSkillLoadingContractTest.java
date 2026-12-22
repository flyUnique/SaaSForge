package io.saasforge.agent.application.definition;

import io.saasforge.agent.core.scope.AgentMetadataLookup;


import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.agent.adapter.agentscope.skill.ReleasedAgentSkillRepository;
import io.saasforge.agent.core.definition.AgentRelease;
import io.saasforge.agent.core.definition.AgentReleaseSkillBinding;
import io.saasforge.metadata.MetadataOwner;
import io.saasforge.agent.core.skill.AgentSkillContent;
import io.saasforge.agent.core.skill.AgentSkillDependency;
import io.saasforge.agent.core.skill.AgentSkillRef;
import io.saasforge.agent.core.skill.AgentSkillRelease;
import io.saasforge.agent.port.metadata.AgentCapabilityRepository;
import io.saasforge.agent.port.metadata.AgentSkillReleaseRepository;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;

import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

class AgentSkillLoadingContractTest {
    private static final MetadataOwner SCOPE = MetadataOwner.tenant(11L, 42L);
    private final Map<Long, AgentSkillRelease> rows = new LinkedHashMap<>();
    private final AgentSkillReleaseRepository skills = mock(AgentSkillReleaseRepository.class);
    private final AgentRelease agent = mock(AgentRelease.class);
    private final AgentReleaseDependencyValidator validator = new AgentReleaseDependencyValidator(
            mock(AgentCapabilityRepository.class), skills, List.of());

    AgentSkillLoadingContractTest() {
        when(agent.id()).thenReturn(77L);
        when(agent.content()).thenReturn(mock(io.saasforge.agent.core.definition.AgentReleaseContent.class));
        when(agent.scope()).thenReturn(SCOPE);
        when(agent.capabilityBindings()).thenReturn(List.of());
        when(skills.findVisibleById(eq(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(SCOPE)), anyLong()))
                .thenAnswer(call -> Optional.ofNullable(rows.get(call.getArgument(1))));
        when(skills.findVisibleByDefinitionCodeAndReleaseNo(any(io.saasforge.agent.core.scope.AgentMetadataLookup.class), anyString(), eq(1)))
                .thenAnswer(call -> Optional.ofNullable(rows.get(
                        Long.parseLong(call.<String>getArgument(1).substring(5)))));
    }

    @Test
    void publicationAndLoadingAcceptOneThousandUniqueSkillsAndRepeatedBindings() {
        var dependencies = new ArrayList<Long>();
        for (long id = 2; id <= 1000; id++) {
            skill(id, List.of());
            dependencies.add(id);
        }
        skill(1L, dependencies);
        bind(1L, 1000L); // Revisited after reaching the capacity, not a new skill.
        publish();
        assertThat(validateContent()).hasSize(1000);
        assertThat(repository().getAllSkills()).hasSize(1000);
    }

    @Test
    void publicationAndLoadingRejectOneThousandAndOneIncludingActiveAncestors() {
        var dependencies = new ArrayList<Long>();
        for (long id = 2; id <= 1001; id++) {
            skill(id, List.of());
            dependencies.add(id);
        }
        skill(1L, dependencies);
        bind(1L);
        rejectBoth("AGENT_SKILL_DEPENDENCY_LIMIT");
    }

    @Test
    void publicationAndLoadingAgreeAtDepthBoundary() {
        chain(1, 64);
        bind(1L);
        publish();
        assertThat(repository().getAllSkills()).hasSize(64);
        skill(65L, List.of(1L));
        bind(65L);
        rejectBoth("AGENT_SKILL_DEPENDENCY_LIMIT");
    }

    @Test
    void sharedSubtreeCannotHideAnOverlongPathWhenPreviouslyVisited() {
        chain(1, 40);
        chain(41, 70);
        skill(70L, List.of(1L));
        bind(1L, 41L);
        rejectBoth("AGENT_SKILL_DEPENDENCY_LIMIT");
    }

    @Test
    void cyclesFailInPublicationAndLoading() {
        skill(1L, List.of(2L));
        skill(2L, List.of(1L));
        bind(1L);
        rejectBoth("AGENT_SKILL_DEPENDENCY_CYCLE");
    }

    private void rejectBoth(String code) {
        assertThatThrownBy(this::publish).hasMessageContaining(code);
        assertThatThrownBy(this::validateContent).hasMessageContaining(code);
        assertThatThrownBy(() -> repository().getAllSkills()).hasMessageContaining(code);
    }

    private void publish() {
        validator.validate(mock(SecurityContext.class), SCOPE, agent, (context, code, required) -> {});
    }

    private List<AgentSkillRelease> validateContent() {
        return validator.validateContent(mock(SecurityContext.class), SCOPE, agent.content(),
                agent.capabilityBindings(), agent.skillBindings(), (context, code, required) -> {}).skills();
    }

    private ReleasedAgentSkillRepository repository() {
        return new ReleasedAgentSkillRepository(SCOPE, agent, skills);
    }

    private void chain(long first, long last) {
        for (long id = last; id >= first; id--) skill(id, id == last ? List.of() : List.of(id + 1));
    }

    private void bind(Long... ids) {
        when(agent.skillBindings()).thenReturn(java.util.Arrays.stream(ids)
                .map(id -> new AgentReleaseSkillBinding(id, ref(id), rows.get(id).contentHash())).toList());
    }

    private AgentSkillRef ref(long id) {
        return new AgentSkillRef("skill" + id, 1);
    }

    private void skill(long id, List<Long> dependencies) {
        var json = new tools.jackson.databind.json.JsonMapper();
        var now = Instant.parse("2026-09-29T00:00:00Z");
        var release = AgentSkillRelease.stage(id, SCOPE, id + 10000, 1,
                new AgentSkillContent("Instructions " + id, json.createArrayNode(), json.createObjectNode()),
                dependencies.stream().map(child -> new AgentSkillDependency(child, ref(child))).toList(),
                List.of(), "fixture-" + id, "a".repeat(64), PrincipalType.SYS_USER, 501L, now)
                .activate(PrincipalType.SYS_USER, 501L, now);
        rows.put(id, release);
    }
}
