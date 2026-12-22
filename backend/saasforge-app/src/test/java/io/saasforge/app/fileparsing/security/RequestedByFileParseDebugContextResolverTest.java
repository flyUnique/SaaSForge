package io.saasforge.app.fileparsing.security;

import io.saasforge.fileparsing.core.debug.FileParseDebugRecords.Scope;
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
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class RequestedByFileParseDebugContextResolverTest {
    @Test void resolvesActualDebugRequesterAndPropagatesRevokedMembershipWithoutCreatingLogin() {
        var apps = mock(AppContextResolver.class);
        var iam = mock(IamAuthenticationService.class);
        var app = new AppContext(22L,"app","App",0L);
        var current = new SecurityContext(new TenantContext(10L,"tenant","GENERIC","Tenant",0L),app,
                new SecurityActor(PrincipalType.SYS_USER,501L,"User","INTERNAL"),Set.of(),Set.of("current-permission"),List.of(),"trace");
        when(apps.requireAppContext(22L)).thenReturn(app);
        when(iam.createSecurityContext(501L,10L,app)).thenReturn(current);
        var resolver = new RequestedByFileParseDebugContextResolver(apps,iam);
        assertThat(resolver.resolve(new Scope(10L,22L),501L)).isSameAs(current);
        assertThat(current.sessionId()).isNull();
        when(iam.createSecurityContext(501L,10L,app)).thenThrow(new SecurityException("membership revoked"));
        assertThatThrownBy(() -> resolver.resolve(new Scope(10L,22L),501L)).hasMessage("membership revoked");
    }
}
