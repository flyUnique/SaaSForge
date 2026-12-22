package io.saasforge.agent.adapter.agentscope;

import io.saasforge.agent.core.scope.AgentMetadataLookup;


import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import tools.jackson.databind.ObjectMapper;
import io.saasforge.agent.adapter.agentscope.skill.ReleasedAgentSkillRepository;
import io.saasforge.agent.core.definition.AgentRelease;
import io.saasforge.agent.core.definition.AgentReleaseSkillBinding;
import io.saasforge.agent.core.definition.AgentReleaseStatus;
import io.saasforge.metadata.MetadataOwner;
import io.saasforge.agent.core.skill.AgentSkillContent;
import io.saasforge.agent.core.skill.AgentSkillRef;
import io.saasforge.agent.core.skill.AgentSkillRelease;
import io.saasforge.agent.port.metadata.AgentSkillReleaseRepository;
import io.saasforge.security.PrincipalType;

import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

class AgentScopeSkillRepositoryTest {
    private static final String HASH = "ab".repeat(32);
    private final AgentSkillReleaseRepository skills = mock(AgentSkillReleaseRepository.class);

    @Test
    void sameNamedSkillsStayBoundToTheirExactAppAndRelease() {
        var first = skill(11L, 101L, "App one instructions");
        var second = skill(22L, 201L, "App two instructions");
        var a = repository(11L, first);
        var b = repository(22L, second);
        assertThat(a.getAllSkillNames()).containsExactly("common");
        assertThat(a.getSkill("common").getSkillContent()).isEqualTo("App one instructions");
        assertThat(b.getSkill("common").getSkillContent()).isEqualTo("App two instructions");
        assertThat(a.getSkill("common").getResources()).isEmpty();
        assertThat(a.skillExists("unbound")).isFalse();
        assertThatThrownBy(() -> a.getSkill("unbound")).hasMessage("AGENT_SKILL_NOT_BOUND");
    }

    @Test
    void tenantOverrideDoesNotReplaceAnAlreadyFrozenSharedSkill() {
        var shared = skill(11L, 101L, "Frozen shared instructions");
        var repo = repository(11L, shared);
        var tenantOverride = skill(11L, 201L, "New same-name override");
        when(skills.findVisibleByDefinitionCodeAndReleaseNo(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(MetadataOwner.tenant(11L, 42L)), "common", 1))
                .thenReturn(Optional.of(tenantOverride));
        assertThat(repo.getSkill("common").getSkillContent())
                .isEqualTo("Frozen shared instructions");
        assertThat(repo.sourceDependencies(Instant.now().plusSeconds(60))).hasSize(1);
    }

    @Test
    void wrongScopeOrReferenceStillFailsClosedWithExactIdLookup() {
        var bound = skill(11L, 101L, "Frozen instructions");
        var repo = repository(11L, bound);
        when(skills.findVisibleById(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(MetadataOwner.tenant(11L, 42L)), 101L))
                .thenReturn(Optional.of(skill(22L, 101L, "Other App")));
        assertThatThrownBy(repo::getAllSkills).hasMessage("AGENT_SKILL_BINDING_UNAVAILABLE");
        when(skills.findVisibleById(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(MetadataOwner.tenant(11L, 42L)), 101L))
                .thenReturn(Optional.of(bound));
        when(skills.findVisibleByDefinitionCodeAndReleaseNo(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(bound.scope()), "common", 1))
                .thenReturn(Optional.empty());
        assertThatThrownBy(repo::getAllSkills).hasMessage("AGENT_SKILL_BINDING_UNAVAILABLE");
    }

    @Test
    void unresolvedResourceReferencesCannotSilentlyBecomeAnEmptyNativeSkill() throws Exception {
        var refs =
                new tools.jackson.databind.json.JsonMapper()
                        .readTree(
                                "[{\"type\":\"MCP_RESOURCE\",\"connectionCode\":\"registry\",\"uri\":\"data://company\"}]");
        var skill = skill(11L, 101L, "Uses an external resource", refs);
        var repo = repository(11L, skill);
        assertThat(repo.getAllSkills()).hasSize(1);
        assertThat(repo.sourceDependencies(Instant.now().plusSeconds(60))).hasSize(1);
        assertThatThrownBy(() -> repo.getSkill("common").getSkillContent())
                .hasMessage("AGENT_SKILL_CONTEXT_UNAVAILABLE");
        var calls = new java.util.concurrent.atomic.AtomicInteger();
        repo.withContext(() -> null, release -> {
            calls.incrementAndGet();
            return release.content().body() + " loaded resource";
        });
        assertThat(repo.getAllSkills()).hasSize(1);
        assertThat(calls).hasValue(0);
        assertThat(repo.getSkill("common").getSkillContent()).endsWith("loaded resource");
        assertThat(calls).hasValue(1);
    }

    @Test
    void conditionalSkillMetadataCannotBeSilentlyIgnoredByNativeSelection() throws Exception {
        var skill =
                skill(
                        11L,
                        101L,
                        "Conditional instructions",
                        new tools.jackson.databind.json.JsonMapper().createArrayNode(),
                        new tools.jackson.databind.json.JsonMapper().readTree("{\"audiences\":[\"other-audience\"]}"));
        var repo = repository(11L, skill);
        assertThatThrownBy(repo::getAllSkills).hasMessage("AGENT_SKILL_APPLICABILITY_INVALID");
    }

    @Test
    void conditionUsesCurrentTrustedPermissionAndHidesIncompleteDependencyClosure() throws Exception {
        var context = mock(io.saasforge.security.SecurityContext.class,
                org.mockito.Answers.RETURNS_DEEP_STUBS);
        when(context.actor().actorType()).thenReturn(PrincipalType.SYS_USER);
        when(context.authMethod()).thenReturn(io.saasforge.security.AuthenticationMethod.BEARER);
        when(context.tenantContext().tenantType()).thenReturn("ADMIN");
        var condition = new tools.jackson.databind.json.JsonMapper().readTree("{\"requiredPermissions\":[\"records:read\"]}");
        var child = skill(11L, 201L, "Restricted instructions",
                new tools.jackson.databind.json.JsonMapper().createArrayNode(), condition);
        var now = Instant.now();
        var root = AgentSkillRelease.stage(101L, child.scope(), 102L, 1,
                new AgentSkillContent("Root instructions", new tools.jackson.databind.json.JsonMapper().createArrayNode(),
                        new tools.jackson.databind.json.JsonMapper().createObjectNode()),
                List.of(new io.saasforge.agent.core.skill.AgentSkillDependency(
                        child.id(), new AgentSkillRef("restricted", 1))),
                List.of(), "conditional-root", HASH, PrincipalType.SYS_USER, 9001L, now)
                .activate(PrincipalType.SYS_USER, 9001L, now);
        var repo = repository(11L, root).withContext(() -> context, row -> row.content().body());
        when(skills.findVisibleById(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(MetadataOwner.tenant(11L, 42L)), child.id()))
                .thenReturn(Optional.of(child));
        when(skills.findVisibleByDefinitionCodeAndReleaseNo(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(child.scope()), "restricted", 1))
                .thenReturn(Optional.of(child));
        assertThat(repo.getAllSkillNames()).isEmpty();
        assertThat(repo.sourceDependencies(now.plusSeconds(60))).isEmpty();
        when(context.hasPermission("records:read")).thenReturn(true);
        assertThat(repo.getAllSkillNames()).containsExactly("common", "restricted");
        assertThat(repo.sourceDependencies(now.plusSeconds(60))).hasSize(2);
        var retained = repo.getSkill("restricted");
        when(context.hasPermission("records:read")).thenReturn(false);
        assertThat(repo.getAllSkillNames()).isEmpty();
        assertThatThrownBy(retained::getSkillContent).hasMessage("AGENT_SKILL_BINDING_UNAVAILABLE");
    }

    @Test
    void currentRetirementAndBindingHashMismatchFailClosed() {
        var frozen = skill(11L, 101L, "Immutable body");
        var repo = repository(11L, frozen);
        when(skills.findVisibleById(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(MetadataOwner.tenant(11L, 42L)), 101L))
                .thenReturn(
                        Optional.of(frozen.retire(PrincipalType.SYS_USER, 9001L, Instant.now())));
        assertThatThrownBy(repo::getAllSkills).hasMessage("AGENT_SKILL_BINDING_UNAVAILABLE");
        when(skills.findVisibleById(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(MetadataOwner.tenant(11L, 42L)), 101L))
                .thenReturn(Optional.of(skill(11L, 101L, "Changed body")));
        assertThatThrownBy(() -> repo.getSkill("common"))
                .hasMessage("AGENT_SKILL_BINDING_UNAVAILABLE");
    }

    @Test
    void repositoryCannotWriteOrPromoteSkills() {
        var repo = repository(11L, skill(11L, 101L, "Use only declared tools."));
        assertThat(repo.isWriteable()).isFalse();
        repo.setWriteable(false);
        assertThatThrownBy(() -> repo.setWriteable(true)).hasMessage("AGENT_SKILL_READ_ONLY");
        assertThatThrownBy(() -> repo.save(List.of(repo.getSkill("common")), true))
                .hasMessage("AGENT_SKILL_READ_ONLY");
        assertThatThrownBy(() -> repo.delete("common")).hasMessage("AGENT_SKILL_READ_ONLY");
    }

    @org.junit.jupiter.api.io.TempDir java.nio.file.Path workspace;

    @Test
    void nativeSkillLoadingNeverStagesOnHostOrInstallsHostTools() throws Exception {
        var repo = repository(11L, skill(11L, 101L, "Use the declared capability only."));
        var calls = new java.util.concurrent.atomic.AtomicInteger();
        var model =
                new io.agentscope.core.model.Model() {
                    public String getModelName() {
                        return "skill-fixture";
                    }

                    public reactor.core.publisher.Flux<io.agentscope.core.model.ChatResponse>
                            stream(
                                    List<io.agentscope.core.message.Msg> messages,
                                    List<io.agentscope.core.model.ToolSchema> tools,
                                    io.agentscope.core.model.GenerateOptions options) {
                        assertThat(tools)
                                .extracting(io.agentscope.core.model.ToolSchema::getName)
                                .containsExactly("load_skill_through_path");
                        if (calls.incrementAndGet() == 1)
                            return reactor.core.publisher.Flux.just(
                                    io.agentscope.core.model.ChatResponse.builder()
                                            .content(
                                                    List.of(
                                                            io.agentscope.core.message.ToolUseBlock
                                                                    .builder()
                                                                    .id("load-one")
                                                                    .name("load_skill_through_path")
                                                                    .input(
                                                                            java.util.Map.of(
                                                                                    "skillId",
                                                                                    repo.getSkill(
                                                                                                    "common")
                                                                                            .getSkillId(),
                                                                                    "path",
                                                                                    "SKILL.md"))
                                                                    .content(
                                                                            io.agentscope.core.util
                                                                                    .JsonUtils
                                                                                    .getJsonCodec()
                                                                                    .toJson(
                                                                                            java
                                                                                                    .util
                                                                                                    .Map
                                                                                                    .of(
                                                                                                            "skillId",
                                                                                                            repo.getSkill(
                                                                                                                            "common")
                                                                                                                    .getSkillId(),
                                                                                                            "path",
                                                                                                            "SKILL.md")))
                                                                    .build()))
                                            .build());
                        assertThat(
                                        io.agentscope.core.util.JsonUtils.getJsonCodec()
                                                .toJson(messages))
                                .contains("Use the declared capability only.");
                        return reactor.core.publisher.Flux.just(
                                io.agentscope.core.model.ChatResponse.builder()
                                        .content(
                                                List.of(
                                                        io.agentscope.core.message.TextBlock
                                                                .builder()
                                                                .text("done")
                                                                .build()))
                                        .build());
                    }
                };
        var config =
                new AgentScopeHarnessConfiguration(
                        "skill-fixture",
                        "Use the skill.",
                        model,
                        new io.agentscope.core.tool.Toolkit(),
                        new io.agentscope.core.state.InMemoryAgentStateStore(),
                        new io.agentscope.harness.agent.filesystem.local.LocalFilesystem(workspace),
                        workspace,
                        4);
        try (var harness = new AgentScopeHarnessFactory().create(config, repo)) {
            assertThat(
                            harness.call(
                                            "Do it",
                                            io.agentscope.core.agent.RuntimeContext.builder()
                                                    .userId("user")
                                                    .sessionId("session")
                                                    .build())
                                    .block(java.time.Duration.ofSeconds(10))
                                    .getTextContent())
                    .isEqualTo("done");
        }
        try (var files = java.nio.file.Files.walk(workspace)) {
            assertThat(files.filter(java.nio.file.Files::isRegularFile).toList()).isEmpty();
        }
    }

    private ReleasedAgentSkillRepository repository(Long app, AgentSkillRelease skill) {
        var access = MetadataOwner.tenant(app, 42L);
        var release = mock(AgentRelease.class);
        when(release.scope()).thenReturn(MetadataOwner.app(app));
        when(release.id()).thenReturn(77L);
        when(release.status()).thenReturn(AgentReleaseStatus.ACTIVE);
        when(release.skillBindings())
                .thenReturn(
                        List.of(
                                new AgentReleaseSkillBinding(
                                        skill.id(),
                                        new AgentSkillRef("common", 1),
                                        skill.contentHash())));
        when(skills.findVisibleById(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(access), skill.id())).thenReturn(Optional.of(skill));
        when(skills.findVisibleByDefinitionCodeAndReleaseNo(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(skill.scope()), "common", 1))
                .thenReturn(Optional.of(skill));
        when(skills.findVisibleByDefinitionCodeAndReleaseNo(io.saasforge.agent.core.scope.AgentMetadataLookup.forOwner(access), "common", 1))
                .thenReturn(Optional.of(skill));
        return new ReleasedAgentSkillRepository(access, release, skills);
    }

    private static AgentSkillRelease skill(Long app, Long id, String body) {
        return skill(app, id, body, new tools.jackson.databind.json.JsonMapper().createArrayNode());
    }

    private static AgentSkillRelease skill(
            Long app, Long id, String body, tools.jackson.databind.JsonNode refs) {
        return skill(app, id, body, refs, new tools.jackson.databind.json.JsonMapper().createObjectNode());
    }

    private static AgentSkillRelease skill(
            Long app,
            Long id,
            String body,
            tools.jackson.databind.JsonNode refs,
            tools.jackson.databind.JsonNode applicability) {
        var now = Instant.now();
        return AgentSkillRelease.stage(
                        id,
                        MetadataOwner.app(app),
                        id + 1,
                        1,
                        new AgentSkillContent(body, refs, applicability),
                        List.of(),
                        List.of(),
                        "key-" + id,
                        HASH,
                        PrincipalType.SYS_USER,
                        9001L,
                        now)
                .activate(PrincipalType.SYS_USER, 9001L, now);
    }
}
