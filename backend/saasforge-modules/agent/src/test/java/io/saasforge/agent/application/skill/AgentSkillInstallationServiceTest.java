package io.saasforge.agent.application.skill;

import io.saasforge.metadata.MetadataScope;

import io.saasforge.agent.application.definition.AgentReleaseDependencyValidator;
import io.saasforge.agent.core.skill.AgentSkillContent;
import io.saasforge.agent.port.metadata.AgentCapabilityRepository;
import io.saasforge.agent.port.metadata.AgentSkillDefinitionRepository;
import io.saasforge.agent.port.metadata.AgentSkillReleaseRepository;
import io.saasforge.agent.port.metadata.AgentSkillResourcePort;
import io.saasforge.metadata.installation.MetadataOwnerAuthorizationPort;
import io.saasforge.metadata.installation.NativeInstallationJournal;
import io.saasforge.metadata.installation.NativeInstallationReference;
import io.saasforge.metadata.installation.NativeMetadataOwner;
import io.saasforge.security.AppContext;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityActor;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AgentSkillInstallationServiceTest {
    private static final io.saasforge.metadata.installation.NativeExecutionFence TEST_EXECUTION_FENCE = org.mockito.Mockito.mock(io.saasforge.metadata.installation.NativeExecutionFence.class, org.mockito.Mockito.CALLS_REAL_METHODS);
    static java.util.stream.Stream<NativeMetadataOwner> owners() {
        return java.util.stream.Stream.of(new NativeMetadataOwner(MetadataScope.APP, 21L, null), new NativeMetadataOwner(MetadataScope.TENANT, 21L, 12L),
                new NativeMetadataOwner(MetadataScope.APP, 22L, null), new NativeMetadataOwner(MetadataScope.TENANT, 22L, 12L));
    }
    @ParameterizedTest @MethodSource("owners")
    void preparationPreservesFullBodyReferencesApplicabilityAndExplicitOwnerWithoutWrites(NativeMetadataOwner owner) {
        var definitions = mock(AgentSkillDefinitionRepository.class); var releases = mock(AgentSkillReleaseRepository.class);
        var authority = mock(MetadataOwnerAuthorizationPort.class); var resources = mock(AgentSkillResourcePort.class);
        var journal = mock(NativeInstallationJournal.class);
        when(definitions.findExactByCode(any(), anyString())).thenReturn(Optional.empty());
        when(authority.requireAllowed(any(), any(), anyString())).thenAnswer(call ->
                new MetadataOwnerAuthorizationPort.Authorization(call.getArgument(1), owner.tenantId() == null ? null : "target", true));
        when(resources.inspect(any(), any(), any(), org.mockito.ArgumentMatchers.any(io.saasforge.metadata.installation.NativeExecutionFence.class))).thenReturn(new AgentSkillResourcePort.Evidence("b".repeat(64)));
        var service = new AgentSkillInstallationService(definitions, releases,
                new AgentReleaseDependencyValidator(mock(AgentCapabilityRepository.class), releases, List.of()), resources, authority, journal, Clock.fixed(Instant.EPOCH, ZoneOffset.UTC), mock(io.saasforge.agent.port.metadata.AgentPublicationSelectionPort.class));
        var mapper = new tools.jackson.databind.json.JsonMapper();
        var refs = mapper.createArrayNode().add(mapper.createObjectNode().put("type", "MCP_RESOURCE").put("connectionCode", "target-connection")
                .put("uri", "resource://manual").put("required", true));
        var content = new AgentSkillContent("Full skill instruction", refs, mapper.createObjectNode());
        var definition = new AgentSkillInstallationService.Definition("portable_skill", "Portable Skill", "description", content, List.of(), List.of());
        var original = new SecurityContext(new TenantContext(11L, "operations", "PLATFORM", "Operations", 1L),
                new AppContext(owner.appId(), "app" + owner.appId(), "App", 1L), new SecurityActor(PrincipalType.SYS_USER, 1L, "operator", "PLATFORM"),
                Set.of("SUPER_ADMIN"), Set.of("agent:skill:read", "agent:skill:manage", "agent:skill:publish"), List.of(), "skill-installation").withSessionId(77L);
        var missingDependency = new AgentSkillInstallationService.Definition(definition.code(), definition.name(), definition.description(), content,
                List.of(new io.saasforge.agent.core.skill.AgentSkillDependency(999L, new io.saasforge.agent.core.skill.AgentSkillRef("missing", 1))), List.of());
        assertThatThrownBy(() -> service.prepare(original, owner, new NativeInstallationReference(901L, 1, "c".repeat(64)), missingDependency, TEST_EXECUTION_FENCE))
                .isInstanceOf(RuntimeException.class);
        verify(resources, never()).inspect(any(), any(), any(), org.mockito.ArgumentMatchers.any(io.saasforge.metadata.installation.NativeExecutionFence.class));
        var bodyEvidence = service.inspectResources(original, owner, content, TEST_EXECUTION_FENCE);
        assertThat(bodyEvidence.revisionDigest()).isEqualTo("b".repeat(64));
        org.mockito.Mockito.clearInvocations(resources);
        var prepared = service.prepare(original, owner, new NativeInstallationReference(900L, 1, "a".repeat(64)), definition, TEST_EXECUTION_FENCE);
        assertThat(prepared.definition()).isEqualTo(definition);
        assertThat(prepared.owner()).isEqualTo(owner);
        assertThat(prepared.operationTenantId()).isEqualTo(11L);
        assertThat(prepared.baselineDigest()).matches("[0-9a-f]{64}");
        assertThat(prepared.dependenciesDigest()).matches("[0-9a-f]{64}");
        verify(definitions, never()).insert(any()); verify(releases, never()).insert(any()); verify(journal, never()).append(any(), any());
        org.mockito.Mockito.clearInvocations(resources);
        when(resources.lock(any(), any(), any())).thenReturn(prepared.resources());
        org.springframework.transaction.support.TransactionSynchronizationManager.setActualTransactionActive(true);
        try {
            assertThatThrownBy(() -> service.inspectResources(original, owner, content, TEST_EXECUTION_FENCE))
                    .isInstanceOf(RuntimeException.class);
            assertThat(service.lockResources(original, owner, content)).isEqualTo(prepared.resources());
            var resumed = service.resume(original, owner, prepared.reference(), definition, prepared.resources());
            assertThat(resumed).isEqualTo(prepared);
            var head = service.lockHead(original, owner, definition.code());
            assertThat(head).isEqualTo(service.inspect(original, owner, definition.code()));
            assertThat(head.root()).isNull();
            verify(journal).lock(new NativeInstallationJournal.Key("AGENT_SKILL_RELEASE", owner, definition.code()));

            assertThatThrownBy(() -> service.resume(original, owner, prepared.reference(), definition,
                    new AgentSkillResourcePort.Evidence("c".repeat(64)))).isInstanceOf(RuntimeException.class);
        } finally { org.springframework.transaction.support.TransactionSynchronizationManager.setActualTransactionActive(false); }
        verify(resources, never()).inspect(any(), any(), any(), org.mockito.ArgumentMatchers.any(io.saasforge.metadata.installation.NativeExecutionFence.class));
        assertThatThrownBy(() -> service.prepare(original, new NativeMetadataOwner(owner.scope(), owner.appId() + 1, owner.tenantId()),
                new NativeInstallationReference(901L, 1, "a".repeat(64)), definition, TEST_EXECUTION_FENCE)).isInstanceOf(RuntimeException.class);
    }
}
