package io.saasforge.app.credential.oauth;

import io.saasforge.app.auth.client.AppClientContext;
import io.saasforge.app.auth.client.AppClientResolver;
import io.saasforge.app.credential.security.CurrentCredentialUser;
import io.saasforge.authsession.application.RefreshSessionService;
import io.saasforge.authsession.domain.RefreshClientType;
import io.saasforge.authsession.domain.RefreshSession;
import io.saasforge.credential.core.oauth.model.OAuthBrowserPolicy;
import io.saasforge.security.AppContext;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityActor;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.api.Test;
import java.net.URI;
import java.util.List;
import java.util.Set;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ManagedOAuthInitiatorsTest {
    @Test void usesTheActualSessionClientAndRejectsAnotherAppOrUnregisteredOrigin() {
        var users=mock(CurrentCredentialUser.class); var sessions=mock(RefreshSessionService.class); var clients=mock(AppClientResolver.class);
        var user=new SecurityContext(new TenantContext(20L,"t","ORGANIZATION","Tenant",20L),new AppContext(10L,"app","App",0L),
                new SecurityActor(PrincipalType.SYS_USER,8L,"User","INTERNAL"),Set.of(),Set.of("credential:oauth:authorize"),List.of(),"trace").withSessionId(9L);
        var session=mock(RefreshSession.class); when(session.clientType()).thenReturn(RefreshClientType.ADMIN_WEB); when(session.clientCode()).thenReturn("actual-admin");
        when(sessions.requireActiveSession(9L)).thenReturn(session); when(users.require(user,"credential:oauth:authorize")).thenReturn(user);
        var authority=new ManagedOAuthInitiators(users,sessions,clients,new OAuthBrowserPolicy(URI.create("https://console.example"),false));
        Set<RefreshClientType> web=Set.of(RefreshClientType.ADMIN_WEB,RefreshClientType.BUSINESS_WEB);
        when(clients.resolveRegisteredBrowserOrigin("actual-admin",web,"https://console.example")).thenReturn(new AppClientContext(user.appContext(),"actual-admin",RefreshClientType.ADMIN_WEB));
        assertThat(authority.authorizeStart(user,"https://console.example")).isSameAs(user);
        assertThatThrownBy(()->authority.authorizeStart(user,"https://attacker.example")).hasMessageContaining("OAUTH_BROWSER_ORIGIN_DENIED");
        when(clients.resolveRegisteredBrowserOrigin("actual-admin",web,"https://console.example")).thenReturn(new AppClientContext(new AppContext(11L,"other","Other",0L),"actual-admin",RefreshClientType.ADMIN_WEB));
        assertThatThrownBy(()->authority.authorizeStart(user,"https://console.example")).hasMessageContaining("OAUTH_BROWSER_CLIENT_MISMATCH");
        when(session.clientType()).thenReturn(RefreshClientType.MINIAPP);
        assertThatThrownBy(()->authority.authorizeStart(user,"https://console.example")).hasMessageContaining("OAUTH_BROWSER_CLIENT_REQUIRED");
    }
    @Test void anEmptyClientOriginAllowlistCannotAuthorizeTheConfiguredOAuthOrigin() {
        var users=mock(CurrentCredentialUser.class); var sessions=mock(RefreshSessionService.class);
        var user=new SecurityContext(new TenantContext(20L,"t","ORGANIZATION","Tenant",20L),new AppContext(10L,"app","App",0L),
                new SecurityActor(PrincipalType.SYS_USER,8L,"User","INTERNAL"),Set.of(),Set.of("credential:oauth:authorize"),List.of(),"trace").withSessionId(9L);
        var session=mock(RefreshSession.class); when(session.clientType()).thenReturn(RefreshClientType.ADMIN_WEB); when(session.clientCode()).thenReturn("actual-admin");
        when(sessions.requireActiveSession(9L)).thenReturn(session); when(users.require(user,"credential:oauth:authorize")).thenReturn(user);
        var repository=mock(io.saasforge.iam.port.IamAppClientRepository.class);
        var client=new io.saasforge.iam.core.app.IamAppClient(5L,10L,"app","App","actual-admin","Admin",
                io.saasforge.iam.core.app.IamAppClientType.ADMIN_WEB,io.saasforge.iam.core.app.IamAppClientStatus.ACTIVE,
                io.saasforge.iam.core.app.IamAppClientStatus.ACTIVE,Set.of(),"{}");
        when(repository.findByClientCode("actual-admin")).thenReturn(java.util.Optional.of(client));
        var properties=new io.saasforge.app.auth.client.AuthClientProperties();
        var clients=new AppClientResolver(repository,properties,new io.saasforge.app.auth.client.ClientOriginValidator(),new tools.jackson.databind.json.JsonMapper());
        var authority=new ManagedOAuthInitiators(users,sessions,clients,new OAuthBrowserPolicy(URI.create("https://console.example"),false));
        assertThatThrownBy(()->authority.authorizeStart(user,"https://console.example")).hasMessageContaining("Auth client origin is denied");
        properties.setAdditionalAllowedOrigins("actual-admin=https://console.example");
        assertThat(authority.authorizeStart(user,"https://console.example")).isSameAs(user);
    }

}
