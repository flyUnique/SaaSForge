package io.saasforge.app.metadatachange.adapter.agent;

import io.saasforge.agent.core.policy.AgentPolicy;
import io.saasforge.agent.core.policy.AgentPolicyContent;
import io.saasforge.agent.core.policy.AgentPolicyStatus;
import io.saasforge.agent.core.policy.AgentPolicyTarget;
import io.saasforge.metadata.MetadataOwner;
import io.saasforge.agent.port.metadata.AgentPolicyRepository;
import io.saasforge.app.metadatapublication.adapter.intelligence.AgentPolicyPublicationProvider;
import io.saasforge.metadatachange.core.MetadataIdentity;
import io.saasforge.metadata.MetadataScope;
import io.saasforge.metadatachange.core.MetadataSnapshotCodec;
import io.saasforge.metadatarelease.core.publication.MetadataPublicationModels.Action;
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
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class AgentPolicyMetadataPublicationTest {
    @Test void exactHistoryProjectsPublishedAndRetiredFactsWithoutAnyReactivationAction() {
        var repository = mock(AgentPolicyRepository.class);
        var provider = new AgentPolicyMetadataVersionProvider(repository, new MetadataSnapshotCodec());
        var owner = MetadataOwner.app(1L);
        var target = AgentPolicyTarget.forApp();
        var identity = new MetadataIdentity(MetadataScope.APP, 1L, "AGENT_POLICY", "APP:RUNTIME");
        var row = mock(AgentPolicy.class);
        when(row.id()).thenReturn(20L);
        when(row.scope()).thenReturn(owner);
        when(row.target()).thenReturn(target);
        when(row.policyCode()).thenReturn("RUNTIME");
        when(row.policyVersion()).thenReturn(2);
        when(row.status()).thenReturn(AgentPolicyStatus.RETIRED);
        when(row.contentHash()).thenReturn("a".repeat(64));
        when(row.content()).thenReturn(mock(AgentPolicyContent.class));
        when(row.retiredBy()).thenReturn(30L);
        when(row.retiredAt()).thenReturn(Instant.EPOCH);
        when(repository.findExactHistory(owner, target, "RUNTIME", 20L)).thenReturn(Optional.of(row));
        var revision = provider.get(context(1L, true), identity, 20L);
        assertThat(revision.lifecycle()).isEqualTo("RETIRED");
        assertThat(revision.changedBy()).isEqualTo(30L);
        assertThat(revision.effective()).isFalse();
        var publication = new AgentPolicyPublicationProvider(provider);
        assertThat(publication.actions(context(1L, true), revision)).singleElement().satisfies(action -> {
            assertThat(action.available()).isFalse();
            assertThat(action.reason()).contains("治理编辑器");
        });
        for (var action : Action.values()) {
            assertThatThrownBy(() -> publication.execute(context(1L, true), revision, action, "reviewed"))
                    .isInstanceOf(RuntimeException.class);
        }
    }

    @Test void rejectsCrossAppMixedScopeAndAppPolicyWithoutPlatformRoleBeforeRepositoryAccess() {
        var repository = mock(AgentPolicyRepository.class);
        var provider = new AgentPolicyMetadataVersionProvider(repository, new MetadataSnapshotCodec());
        var app = new MetadataIdentity(MetadataScope.APP, 1L, "AGENT_POLICY", "APP:RUNTIME");
        assertThatThrownBy(() -> provider.list(context(2L, true), app, 1, 20)).isInstanceOf(RuntimeException.class);
        assertThatThrownBy(() -> provider.list(context(1L, false), app, 1, 20)).isInstanceOf(RuntimeException.class);
        var mixed = new MetadataIdentity(MetadataScope.TENANT, 1L, 2L, "AGENT_POLICY", "APP:RUNTIME");
        assertThatThrownBy(() -> provider.list(context(1L, true), mixed, 1, 20)).isInstanceOf(RuntimeException.class);
        verifyNoInteractions(repository);
    }

    static SecurityContext context(Long appId, boolean administrator) {
        return new SecurityContext(new TenantContext(2L, "admin", "ADMIN", "Admin", 0L),
                new AppContext(appId, "app-" + appId, "App", 0L),
                new SecurityActor(PrincipalType.SYS_USER, 30L, "Operator", "INTERNAL"),
                administrator ? Set.of("SUPER_ADMIN") : Set.of(), Set.of("agent:policy:read"),
                List.of(new SecurityDataScope("agent:policy", DataScopeType.ALL, null)), "test");
    }
}
