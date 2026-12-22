package io.saasforge.app.credential.security;

import io.saasforge.authsession.application.RefreshSessionService;
import io.saasforge.authsession.domain.RefreshSession;
import io.saasforge.iam.application.IamAuthenticationService;
import io.saasforge.security.AppContext;
import io.saasforge.security.AppContextResolver;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityActor;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class CurrentCredentialUserTest {
    @Test
    void rechecksCurrentPermissionsAndRejectsASessionFromAnotherApp() {
        var sessions = mock(RefreshSessionService.class);
        var iam = mock(IamAuthenticationService.class);
        var apps = mock(AppContextResolver.class);
        var user = context(Set.of("credential:material:use"));
        var session = mock(RefreshSession.class);
        when(session.appId()).thenReturn(10L);
        when(session.tenantId()).thenReturn(20L);
        when(session.principalId()).thenReturn(8L);
        when(session.principalType()).thenReturn(PrincipalType.SYS_USER);
        when(sessions.requireActiveSession(9L)).thenReturn(session);
        when(apps.requireAppContext(10L)).thenReturn(user.appContext());
        when(iam.createSecurityContext(8L, 20L, user.appContext())).thenReturn(context(Set.of()));
        var authority = new CurrentCredentialUser(sessions, iam, apps);
        assertThatThrownBy(() -> authority.require(user, "credential:material:use"))
                .hasMessageContaining("CREDENTIAL_PERMISSION_DENIED");
        when(session.appId()).thenReturn(11L);
        assertThatThrownBy(() -> authority.require(user, "credential:material:use"))
                .hasMessageContaining("CREDENTIAL_SESSION_MISMATCH");
    }

    @Test void restoringAnOAuthInitiatorUsesTheStoredScopeAndTheActualSession() {
        var sessions=mock(RefreshSessionService.class); var iam=mock(IamAuthenticationService.class); var apps=mock(AppContextResolver.class);
        var user=context(Set.of("credential:oauth:authorize")); var session=mock(RefreshSession.class);
        when(session.appId()).thenReturn(10L); when(session.tenantId()).thenReturn(21L);
        when(session.principalType()).thenReturn(PrincipalType.SYS_USER); when(session.principalId()).thenReturn(8L);
        when(sessions.requireActiveSession(9L)).thenReturn(session);
        var authority=new CurrentCredentialUser(sessions,iam,apps);
        assertThatThrownBy(()->authority.restore(new io.saasforge.credential.core.model.CredentialScope(10L,20L),8L,9L,"credential:oauth:authorize"))
                .hasMessageContaining("CREDENTIAL_SESSION_MISMATCH");
        when(session.tenantId()).thenReturn(20L); when(apps.requireAppContext(10L)).thenReturn(user.appContext());
        when(iam.createSecurityContext(8L,20L,user.appContext())).thenReturn(context(Set.of()));
        assertThatThrownBy(()->authority.restore(new io.saasforge.credential.core.model.CredentialScope(10L,20L),8L,9L,"credential:oauth:authorize"))
                .hasMessageContaining("CREDENTIAL_PERMISSION_DENIED");
    }

    private SecurityContext context(Set<String> permissions) {
        return new SecurityContext(new TenantContext(20L, "tenant", "ORGANIZATION", "Tenant", 20L),
                new AppContext(10L, "app", "Application", 0L), new SecurityActor(PrincipalType.SYS_USER, 8L, "User", "INTERNAL"),
                Set.of(), permissions, List.of(), "trace").withSessionId(9L);
    }
}
