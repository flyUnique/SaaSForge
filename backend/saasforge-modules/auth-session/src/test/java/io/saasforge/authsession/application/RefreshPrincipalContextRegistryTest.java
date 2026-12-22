package io.saasforge.authsession.application;

import io.saasforge.authsession.port.RefreshPrincipalContextResolver;
import io.saasforge.security.AppContext;
import io.saasforge.security.PrincipalType;
import io.saasforge.security.SecurityActor;
import io.saasforge.security.SecurityContext;
import io.saasforge.security.TenantContext;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class RefreshPrincipalContextRegistryTest {

    @Test
    void delegatesCustomerRebuildingToAnInjectedAdapterAndPreservesEachApp() {
        RefreshPrincipalContextRegistry registry = new RefreshPrincipalContextRegistry(List.of(resolver(false)));
        for (long appId : List.of(11L, 22L)) {
            AppContext app = new AppContext(appId, "app-" + appId, "App", 0L);
            SecurityContext context = registry.resolve(new RefreshSessionPrincipal(101L, appId, PrincipalType.CUSTOMER, 901L, "platform-admin-web", io.saasforge.authsession.domain.SessionAuthenticationOrigin.nativeAuthentication()), app);
            assertThat(context.appId()).isEqualTo(appId);
            assertThat(context.tenantId()).isEqualTo(101L);
            assertThat(context.actor().actorId()).isEqualTo(901L);
        }
    }

    @Test
    void failsClosedWithoutCustomerAdapterAndOnIdentityOrAppMismatch() {
        AppContext app = new AppContext(11L, "app-11", "App", 0L);
        RefreshSessionPrincipal principal = new RefreshSessionPrincipal(101L, 11L, PrincipalType.CUSTOMER, 901L, "platform-admin-web", io.saasforge.authsession.domain.SessionAuthenticationOrigin.nativeAuthentication());
        assertThatThrownBy(() -> new RefreshPrincipalContextRegistry(List.of()).resolve(principal, app))
                .isInstanceOf(RefreshSessionException.class);
        assertThatThrownBy(() -> new RefreshPrincipalContextRegistry(List.of(resolver(true))).resolve(principal, app))
                .isInstanceOf(RefreshSessionException.class);
        assertThatThrownBy(() -> new RefreshPrincipalContextRegistry(List.of(resolver(false)))
                .resolve(principal, new AppContext(22L, "app-22", "App", 0L)))
                .isInstanceOf(RefreshSessionException.class);
    }

    @Test
    void rejectsDuplicateAdaptersAndUnregisteredSessionSubjects() {
        assertThatThrownBy(() -> new RefreshPrincipalContextRegistry(List.of(resolver(false), resolver(false))))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new RefreshSessionPrincipal(101L, 11L, PrincipalType.ANONYMOUS, 901L, "platform-admin-web", io.saasforge.authsession.domain.SessionAuthenticationOrigin.nativeAuthentication()))
                .isInstanceOf(IllegalArgumentException.class);
    }

    private static RefreshPrincipalContextResolver resolver(boolean wrongIdentity) {
        return new RefreshPrincipalContextResolver() {
            @Override
            public PrincipalType principalType() {
                return PrincipalType.CUSTOMER;
            }

            @Override
            public SecurityContext resolve(RefreshSessionPrincipal principal, AppContext app) {
                return new SecurityContext(new TenantContext(principal.tenantId(), "tenant", "TENANT", "Tenant", 0L),
                        app, new SecurityActor(PrincipalType.CUSTOMER, wrongIdentity ? 902L : principal.principalId(), "Customer", null),
                        Set.of(), Set.of(), List.of(), "trace-1");
            }
        };
    }
}
