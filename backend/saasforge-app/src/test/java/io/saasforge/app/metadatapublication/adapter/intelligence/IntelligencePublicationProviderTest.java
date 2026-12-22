package io.saasforge.app.metadatapublication.adapter.intelligence;

import io.saasforge.agent.application.definition.AgentDefinitionCommands;
import io.saasforge.agent.application.definition.AgentDefinitionService;
import io.saasforge.agent.application.skill.AgentSkillCommands;
import io.saasforge.agent.application.skill.AgentSkillService;
import io.saasforge.agent.core.definition.AgentRelease;
import io.saasforge.agent.core.skill.AgentSkillRelease;
import io.saasforge.agent.core.skill.AgentSkillReleaseStatus;
import io.saasforge.agent.port.metadata.AgentSkillReleaseRepository;
import io.saasforge.agent.core.definition.AgentReleaseStatus;
import io.saasforge.metadata.MetadataOwner;
import io.saasforge.agent.port.metadata.AgentReleaseRepository;
import io.saasforge.metadatachange.core.MetadataIdentity;
import io.saasforge.metadatachange.core.MetadataRevision;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.metadatarelease.core.publication.MetadataPublicationModels.Action;
import io.saasforge.sandbox.application.config.SandboxConfigurationService;
import io.saasforge.sandbox.port.SandboxConfigurationRepository;
import io.saasforge.security.AppContext;
import io.saasforge.security.DataScopeType;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityActor;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.SecurityDataScope;
import io.saasforge.security.TenantContext;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

class IntelligencePublicationProviderTest {
    @Test
    void mcpPublicationRequiresBothGrantsAndActiveVersionsCannotBypassLifecycleChecks() {
        var repository = mock(io.saasforge.agent.port.metadata.AgentCapabilityRepository.class);
        var service = mock(io.saasforge.agent.application.capability.AgentCapabilityPublicationService.class);
        var provider = new AgentCapabilityPublicationProvider(repository, service);
        var identity = new MetadataIdentity(MetadataScope.TENANT, 1L, 2L, "AGENT_CAPABILITY", "lookup");
        var snapshot = new io.saasforge.metadatachange.core.MetadataSnapshotCodec()
                .project(1, java.util.Map.of("executionTarget", "MCP"));
        var staged = new MetadataRevision(20L, identity, 1L, null, null, snapshot, null, 30L, null, null,
                Instant.EPOCH, "STAGED", null, "20:hash", null);
        var publisher = context(1L, "agent:capability", "agent:capability:publish");
        assertThat(provider.actions(publisher, staged).getFirst().available()).isFalse();
        var authorized = new SecurityContext(publisher.tenantContext(), publisher.appContext(), publisher.actor(), Set.of(),
                Set.of("agent:capability:publish", "agent:mcp:publish"),
                List.of(new SecurityDataScope("agent:capability", DataScopeType.ALL, null),
                        new SecurityDataScope("agent:mcp", DataScopeType.ALL, null)), "test").withSessionId(52L);
        assertThat(provider.actions(authorized, staged).getFirst().available()).isTrue();
        var active = revision("AGENT_CAPABILITY", "lookup", "ACTIVE", "20:hash", Instant.EPOCH);
        assertThatThrownBy(() -> provider.execute(authorized, active, Action.RETIRE, "test"))
                .extracting("errorCode").isEqualTo("METADATA_PUBLICATION_ACTION_DENIED");
        verifyNoInteractions(repository, service);
    }

    @Test
    void agentPublicationUsesExactOwnerAndNativeCasWithoutSwitchingAlias() {
        var repository = mock(AgentReleaseRepository.class);
        var service = mock(AgentDefinitionService.class);
        var provider = new AgentReleasePublicationProvider(repository, service);
        var revision = revision("AGENT_RELEASE", "10", "STAGED", "20:hash", Instant.EPOCH);
        var row = mock(AgentRelease.class);
        when(row.scope()).thenReturn(io.saasforge.agent.core.scope.AgentMetadataOwners.fromCoordinates(1L, null));
        when(row.definitionId()).thenReturn(10L);
        when(row.id()).thenReturn(20L);
        when(row.contentHash()).thenReturn("hash");
        when(row.status()).thenReturn(AgentReleaseStatus.STAGED);
        when(row.versionNo()).thenReturn(7L);
        when(row.createdAt()).thenReturn(Instant.EPOCH);
        when(repository.findExactHistory(io.saasforge.agent.core.scope.AgentMetadataOwners.fromCoordinates(1L, null), 10L, 20L)).thenReturn(Optional.of(row));
        assertThat(provider.execute(context(1L, "agent:definition", "agent:definition:publish"), revision,
                Action.PUBLISH, "release reviewed")).isEqualTo(20L);
        verify(service).publish(context(1L, "agent:definition", "agent:definition:publish"),
                new AgentDefinitionCommands.PublishRelease(io.saasforge.metadata.MetadataScope.APP, 10L, 20L, 7L));
        verifyNoMoreInteractions(service);
    }

    @Test
    void skillRetirementRequiresReadAndForwardsReasonAndStableRequestIdentityToTheNativeService() {
        var repository = mock(AgentSkillReleaseRepository.class);
        var service = mock(AgentSkillService.class);
        var provider = new AgentSkillPublicationProvider(repository, service);
        var identity = new MetadataIdentity(MetadataScope.TENANT, 1L, 2L, provider.resourceType(), "10");
        var revision = new MetadataRevision(20L, identity, 1L, null, null, null, null,
                30L, null, null, Instant.EPOCH, "ACTIVE", null, "20:hash", null);
        var publishOnly = context(1L, "agent:skill", "agent:skill:publish");
        assertThat(provider.actions(publishOnly, revision)).noneMatch(item -> item.available());
        assertThatThrownBy(() -> provider.execute(publishOnly, revision, Action.RETIRE, "reviewed"))
                .extracting("errorCode").isEqualTo("METADATA_PUBLICATION_ACTION_DENIED");
        verifyNoInteractions(repository, service);
        var caller = context(1L, "agent:skill", "agent:skill:*");
        assertThat(provider.actions(caller, revision(provider.resourceType(), "10", "ACTIVE", "20:hash", Instant.EPOCH)))
                .noneMatch(item -> item.available());

        var owner = MetadataOwner.tenant(1L, 2L);
        var row = mock(AgentSkillRelease.class);
        when(row.scope()).thenReturn(owner);
        when(row.definitionId()).thenReturn(10L);
        when(row.id()).thenReturn(20L);
        when(row.contentHash()).thenReturn("hash");
        when(row.status()).thenReturn(AgentSkillReleaseStatus.ACTIVE);
        when(row.versionNo()).thenReturn(7L);
        when(row.publishedAt()).thenReturn(Instant.EPOCH);
        when(repository.findExactHistory(owner, 10L, 20L)).thenReturn(Optional.of(row));
        for (int attempt = 0; attempt < 2; attempt++) {
            assertThat(provider.execute(caller, revision, Action.RETIRE, "reviewed")).isEqualTo(20L);
        }
        var commands = org.mockito.ArgumentCaptor.forClass(AgentSkillCommands.ReleaseAction.class);
        verify(service, org.mockito.Mockito.times(2)).retire(org.mockito.ArgumentMatchers.eq(caller), commands.capture());
        String key = commands.getValue().idempotencyKey();
        assertThat(key).matches("publication:[a-f0-9]{64}");
        assertThat(commands.getAllValues()).containsOnly(
                new AgentSkillCommands.ReleaseAction(MetadataScope.TENANT, 10L, 20L, 7L, "reviewed", key));
        verifyNoMoreInteractions(service);
    }

    @Test
    void rejectsCrossAppAndMissingPermissionBeforeTouchingNativeResources() {
        var repository = mock(AgentReleaseRepository.class);
        var service = mock(AgentDefinitionService.class);
        var provider = new AgentReleasePublicationProvider(repository, service);
        var revision = revision("AGENT_RELEASE", "10", "STAGED", "20:hash", Instant.EPOCH);
        assertThatThrownBy(() -> provider.execute(context(2L, "agent:definition", "agent:definition:publish"),
                revision, Action.PUBLISH, "reviewed")).isInstanceOf(RuntimeException.class);
        assertThat(provider.actions(context(1L, "agent:definition", "agent:definition:read"), revision))
                .allMatch(action -> !action.available());
        assertThatThrownBy(() -> provider.execute(context(1L, "agent:definition", "agent:definition:read"),
                revision, Action.PUBLISH, "reviewed")).isInstanceOf(RuntimeException.class);
        verifyNoInteractions(repository, service);
    }

    @Test
    void sandboxStaleLifecycleCannotBeOverwrittenEvenWhenContentDigestIsUnchanged() {
        var repository = mock(SandboxConfigurationRepository.class);
        var service = mock(SandboxConfigurationService.class);
        var provider = new SandboxPublicationProvider("SANDBOX_PROFILE", repository, service);
        var revision = revision("SANDBOX_PROFILE", "profile", "DISABLED", "digest", Instant.EPOCH);
        var row = new SandboxConfigurationRepository.SandboxProfileRow(20L, MetadataScope.APP, 1L,
                "profile", 1, "digest", 60L, false, false, false,
                Instant.EPOCH, Instant.EPOCH, Instant.EPOCH.plusSeconds(1), 4L,
                PrincipalType.SYS_USER, 30L, PrincipalType.SYS_USER, 30L);
        when(repository.findProfileHistory(MetadataScope.APP, 1L, "profile", 20L)).thenReturn(Optional.of(row));
        assertThatThrownBy(() -> provider.execute(context(1L, "sandbox:config", "sandbox:config:manage"),
                revision, Action.ENABLE, "reviewed")).isInstanceOf(RuntimeException.class)
                .hasMessageContaining("changed");
        verifyNoInteractions(service);
    }

    @Test
    void sandboxEnableRetainsNativeContentAndExpectedVersion() {
        var repository = mock(SandboxConfigurationRepository.class);
        var service = mock(SandboxConfigurationService.class);
        var provider = new SandboxPublicationProvider("SANDBOX_PROFILE", repository, service);
        var revision = revision("SANDBOX_PROFILE", "profile", "DISABLED", "digest", Instant.EPOCH);
        var row = new SandboxConfigurationRepository.SandboxProfileRow(20L, MetadataScope.APP, 1L,
                "profile", 1, "digest", 60L, false, true, false,
                Instant.EPOCH, Instant.EPOCH, Instant.EPOCH, 4L,
                PrincipalType.SYS_USER, 30L, PrincipalType.SYS_USER, 30L);
        when(repository.findProfileHistory(MetadataScope.APP, 1L, "profile", 20L)).thenReturn(Optional.of(row));
        provider.execute(context(1L, "sandbox:config", "sandbox:config:manage"), revision, Action.ENABLE, "reviewed");
        verify(service).publishProfile(new SandboxConfigurationService.PublishProfileCommand(1L,
                MetadataScope.APP, "profile", 1, 60L, false, true, true, 4L,
                new SandboxConfigurationService.SandboxConfigActor(PrincipalType.SYS_USER, 30L)));
    }

    static SecurityContext context(Long appId, String resource, String permission) {
        return new SecurityContext(new TenantContext(2L, "admin", "ADMIN", "Admin", 0L),
                new AppContext(appId, "app-" + appId, "App", 0L),
                new SecurityActor(PrincipalType.SYS_USER, 30L, "Operator", "INTERNAL"), Set.of(), Set.of(permission),
                List.of(new SecurityDataScope(resource, DataScopeType.ALL, null)), "test");
    }

    static MetadataRevision revision(String type, String key, String lifecycle, String content, Instant changed) {
        return new MetadataRevision(20L, new MetadataIdentity(MetadataScope.APP, 1L, type, key), 1L,
                null, null, null, null, 30L, null, null, changed, lifecycle, null, content, null);
    }
}
