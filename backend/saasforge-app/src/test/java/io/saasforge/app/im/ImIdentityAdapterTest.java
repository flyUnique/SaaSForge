package io.saasforge.app.im;

import io.saasforge.agent.application.security.AgentIdentityUnavailableException;
import io.saasforge.agent.core.run.AgentRunIdentitySnapshot;
import io.saasforge.agent.port.runtime.AgentCurrentSecurityContextResolver;
import io.saasforge.app.im.security.ImIdentityAdapter;
import io.saasforge.app.im.security.ImIdentitySnapshotStore;
import io.saasforge.app.im.channel.ImBindingProofVerifier;
import io.saasforge.authsession.application.RefreshSessionException;
import io.saasforge.authsession.application.RefreshSessionFailure;
import io.saasforge.im.core.ImActor;
import io.saasforge.im.core.ImExecutionIdentity;
import io.saasforge.im.core.ImException;
import io.saasforge.im.core.ImScope;
import io.saasforge.security.AppContext;
import io.saasforge.security.AuthenticationMethod;
import io.saasforge.security.DataScopeType;
import io.saasforge.security.SecurityDataScope;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;
import java.util.List;
import java.util.Set;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ImIdentityAdapterTest {
    private final SecurityContext context = context(101L, 201L, 301L, 401L);
    private final ImIdentitySnapshotStore store = mock(ImIdentitySnapshotStore.class);
    private final AgentCurrentSecurityContextResolver resolver = mock(AgentCurrentSecurityContextResolver.class);
    private final ImIdentityAdapter adapter = new ImIdentityAdapter(store, resolver, mock(ImBindingProofVerifier.class));

    @Test
    void capturesCurrentRealSessionAndRevalidatesPersistedSnapshot() {
        when(resolver.resolve(any())).thenReturn(context);
        when(store.save(any())).thenReturn("501");
        ImExecutionIdentity identity = adapter.capture(context);
        assertThat(identity).isEqualTo(new ImExecutionIdentity("501", new ImScope(101L, 201L), 301L, 401L));
        when(store.load(identity)).thenReturn(new io.saasforge.agent.application.security.AgentRunIdentitySnapshotFactory().snapshot(context));
        assertThat(adapter.validate(identity)).isEqualTo(context);
        when(resolver.resolve(any())).thenReturn(context(101L, 202L, 301L, 401L));
        assertThatThrownBy(() -> adapter.validate(identity)).isInstanceOf(ImException.class);
    }

    @Test
    void explicitRevocationIsDeniedButTransientLookupRemainsRetriable() {
        var identity = new ImExecutionIdentity("501", ImActor.from(context).scope(), 301L, 401L);
        when(store.load(identity)).thenReturn(new io.saasforge.agent.application.security.AgentRunIdentitySnapshotFactory().snapshot(context));
        when(resolver.resolve(any())).thenThrow(new AgentIdentityUnavailableException(
                new RefreshSessionException(RefreshSessionFailure.REVOKED, "revoked")));
        assertThatThrownBy(() -> adapter.validate(identity)).isInstanceOf(ImException.class).hasMessage("IM_IDENTITY_UNAVAILABLE");
        var outage = new DataAccessResourceFailureException("test database unavailable");
        org.mockito.Mockito.doThrow(new AgentIdentityUnavailableException(outage)).when(resolver).resolve(any());
        assertThatThrownBy(() -> adapter.validate(identity)).isSameAs(outage);
    }

    @Test
    void missingSnapshotAndAnotherSessionAreRejected() {
        var identity = new ImExecutionIdentity("501", ImActor.from(context).scope(), 301L, 401L);
        assertThatThrownBy(() -> adapter.validate(identity)).isInstanceOf(ImException.class);
        when(resolver.resolve(any())).thenReturn(context(101L, 201L, 301L, 402L));
        assertThatThrownBy(() -> adapter.capture(context)).isInstanceOf(ImException.class);
    }

    static SecurityContext context(Long tenant, Long app, Long user, Long session) {
        return context(
                tenant,
                app,
                user,
                session,
                List.of(new SecurityDataScope("im", DataScopeType.ALL, null)));
    }

    static SecurityContext contextWithoutImScope(Long tenant, Long app, Long user, Long session) {
        return context(tenant, app, user, session, List.of());
    }

    private static SecurityContext context(
            Long tenant, Long app, Long user, Long session, List<SecurityDataScope> scopes) {
        return new SecurityContext(new TenantContext(tenant, "tenant", "BUSINESS", "Tenant", 0L),
                new AppContext(app, "app", "App", 0L), Set.of(tenant),
                new io.saasforge.security.SecurityActor(PrincipalType.SYS_USER, user, "User", "INTERNAL"), Set.of(), Set.of("im:message:send", "agent:thread:run"),
                scopes, null, Set.of(), Set.of(), "im-test", AuthenticationMethod.BEARER, session);
    }
}
