package io.saasforge.app.metadatarelease;

import io.saasforge.metadata.MetadataScope;

import io.saasforge.agent.port.metadata.AgentReleaseResourcePort;
import io.saasforge.app.metadatarelease.adapter.binding.ModelProfileBindingResolver;
import io.saasforge.metadata.installation.MetadataOwnerAuthorizationPort;
import io.saasforge.metadata.installation.NativeMetadataOwner;
import org.junit.jupiter.api.Test;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class AgentReleaseTargetResourceAdapterTest {
    private final java.util.concurrent.atomic.AtomicReference<String> revision = new java.util.concurrent.atomic.AtomicReference<>("a".repeat(64));
    private final ModelProfileBindingResolver models = mock(ModelProfileBindingResolver.class, invocation ->
            invocation.getMethod().getName().equals("currentAgentRevision") ? revision.get() : org.mockito.Answers.RETURNS_DEFAULTS.answer(invocation));
    private final MetadataOwnerAuthorizationPort authority = mock(MetadataOwnerAuthorizationPort.class);

    static io.saasforge.security.SecurityContext context(long app) {
        return new io.saasforge.security.SecurityContext(
                new io.saasforge.security.TenantContext(1L, "admin", "ADMIN", "Admin", 1L),
                new io.saasforge.security.AppContext(app, "platform", "App", 1L),
                new io.saasforge.security.SecurityActor(io.saasforge.security.PrincipalType.SYS_USER, 1L, "Admin", "INTERNAL"),
                java.util.Set.of(), java.util.Set.of("agent:definition:manage", "ai:use-case:read"), java.util.List.of(), "test").withSessionId(77L);
    }
    private AgentReleaseResourcePort adapter() throws Exception {
        return new io.saasforge.app.metadatarelease.adapter.AgentReleaseTargetResourceAdapter(models, authority);
    }
    @Test
    void nativeModelDeploymentDriftChangesSealedEvidenceForBothApps() throws Exception {
        var adapter = adapter();
        var content = AgentReleaseOwnedApplicationPostgresTest.content();
        for (long appId : new long[] {1L, 2L}) {
            var original = context(appId);
            var owner = new NativeMetadataOwner(MetadataScope.APP, appId, null);
            when(authority.requireAllowed(original, owner, "agent:definition:manage"))
                    .thenReturn(new MetadataOwnerAuthorizationPort.Authorization(owner, null, false));
            revision.set("a".repeat(64));
            var prepared = adapter.inspect(original, owner, content);
            assertThat(adapter.lock(original, owner, content)).isEqualTo(prepared);
            revision.set("b".repeat(64));
            assertThat(adapter.lock(original, owner, content)).isNotEqualTo(prepared);
            revision.set(null);
            assertThatThrownBy(() -> adapter.lock(original, owner, content))
                    .hasMessage("AGENT_RELEASE_TARGET_RESOURCE_INVALID");
        }
    }
    @Test
    void foreignAppIsRejectedBeforeReadingDeploymentFacts() throws Exception {
        var adapter = adapter();
        assertThatThrownBy(() -> adapter.inspect(context(1L),
                new NativeMetadataOwner(MetadataScope.APP, 2L, null), AgentReleaseOwnedApplicationPostgresTest.content()))
                .isInstanceOf(IllegalArgumentException.class);
        verifyNoInteractions(models, authority);
    }
}
